package com.epubpro.feature.profile.auth

import com.epubpro.core.designsystem.R
import com.epubpro.domain.model.AuthException
import com.epubpro.domain.model.AuthFailureReason
import com.epubpro.domain.model.AuthProvider
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.User
import com.epubpro.domain.repository.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.*

/**
 * Kiểm thử đơn vị cho [AuthViewModel].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var mockAuthRepository: AuthRepository
    private val authStateFlow = MutableStateFlow<AuthState>(AuthState.Unauthenticated)

    private lateinit var viewModel: AuthViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockAuthRepository = mock()
        whenever(mockAuthRepository.authState).thenReturn(authStateFlow)
        whenever(mockAuthRepository.sessionExpiredEvents).thenReturn(emptyFlow())
        viewModel = AuthViewModel(mockAuthRepository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialUiStateIsEmpty() {
        val state = viewModel.uiState.value
        assertEquals("", state.email)
        assertEquals("", state.password)
        assertFalse(state.isLoading)
        assertNull(state.errorMessage)
        assertNull(state.errorMessageRes)
    }

    @Test
    fun testFormInputChanges() {
        viewModel.onEmailChanged("custom@epubpro.app")
        viewModel.onPasswordChanged("654321")
        viewModel.togglePasswordVisibility()

        val state = viewModel.uiState.value
        assertEquals("custom@epubpro.app", state.email)
        assertEquals("654321", state.password)
        assertTrue(state.isPasswordVisible)
    }

    @Test
    fun testLoginValidationSetsStringResources() {
        viewModel.login()
        assertEquals(R.string.auth_error_email_required, viewModel.uiState.value.errorMessageRes)

        viewModel.onEmailChanged("ban@example.com")
        viewModel.login()
        assertEquals(R.string.auth_error_password_required, viewModel.uiState.value.errorMessageRes)
    }

    @Test
    fun testLoginSuccessSendsEffect() = runTest {
        val testUser = User(
            id = "u1",
            email = "ban@example.com",
            displayName = "Ban",
            provider = AuthProvider.EMAIL
        )
        whenever(mockAuthRepository.login("ban@example.com", "secret123")).thenReturn(Result.success(testUser))

        viewModel.onEmailChanged("  ban@example.com  ")
        viewModel.onPasswordChanged("secret123")
        viewModel.login()

        advanceUntilIdle()

        val effect = viewModel.effects.first()
        assertTrue(effect is AuthUiEffect.LoginSuccess)
        assertEquals("Ban", (effect as AuthUiEffect.LoginSuccess).user.displayName)
    }

    /**
     * Server gửi `detail` thì hiển thị nguyên văn thông báo đó.
     */
    @Test
    fun testLoginFailureShowsServerDetail() = runTest {
        whenever(mockAuthRepository.login(any(), any()))
            .thenReturn(
                Result.failure(AuthException(AuthFailureReason.INVALID_CREDENTIALS, "Email hoặc mật khẩu không đúng."))
            )

        viewModel.onEmailChanged("wrong@example.com")
        viewModel.onPasswordChanged("wrongpass")
        viewModel.login()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("Email hoặc mật khẩu không đúng.", state.errorMessage)
        assertNull(state.errorMessageRes)
    }

    /**
     * Không có `detail` thì chọn string resource theo mã lỗi 401/429/503/mạng.
     */
    @Test
    fun testLoginFailureWithoutDetailUsesStringResource() = runTest {
        val cases = mapOf(
            AuthFailureReason.INVALID_CREDENTIALS to R.string.auth_error_invalid_credentials,
            AuthFailureReason.RATE_LIMITED to R.string.auth_error_rate_limited,
            AuthFailureReason.SERVER_NOT_CONFIGURED to R.string.auth_error_server_not_configured,
            AuthFailureReason.NETWORK to R.string.auth_error_network
        )
        viewModel.onEmailChanged("ban@example.com")
        viewModel.onPasswordChanged("pw")
        for ((reason, expectedRes) in cases) {
            whenever(mockAuthRepository.login(any(), any())).thenReturn(Result.failure(AuthException(reason)))
            viewModel.login()
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.errorMessage)
            assertEquals(expectedRes, viewModel.uiState.value.errorMessageRes)
        }

        whenever(mockAuthRepository.login(any(), any())).thenReturn(Result.failure(IllegalStateException("boom")))
        viewModel.login()
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.errorMessage)
        assertEquals(R.string.auth_error_login_failed, viewModel.uiState.value.errorMessageRes)
    }
}
