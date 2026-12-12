package com.epubpro.feature.profile.auth

import com.epubpro.core.designsystem.R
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

    @Test
    fun testLoginFailureShowsErrorMessage() = runTest {
        whenever(mockAuthRepository.login(any(), any()))
            .thenReturn(Result.failure(IllegalArgumentException("Email hoặc mật khẩu không chính xác.")))

        viewModel.onEmailChanged("wrong@example.com")
        viewModel.onPasswordChanged("wrongpass")
        viewModel.login()

        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("Email hoặc mật khẩu không chính xác.", state.errorMessage)
        assertNull(state.errorMessageRes)
    }
}
