package com.epubpro.feature.profile.auth

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.domain.model.AuthException
import com.epubpro.domain.model.AuthFailureReason
import com.epubpro.domain.model.User
import com.epubpro.domain.repository.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Trạng thái giao diện của màn hình Xác thực Đăng nhập bằng Email và Mật khẩu (`/api/auth/login` của backend).
 *
 * @property email Địa chỉ email người dùng đang nhập.
 * @property password Mật khẩu người dùng đang nhập.
 * @property isPasswordVisible Cờ bật/tắt hiển thị ký tự mật khẩu.
 * @property isLoading Cờ đang gửi yêu cầu đăng nhập.
 * @property errorMessage Thông báo lỗi động từ máy chủ/repository nếu có.
 * @property errorMessageRes Mã string resource cho lỗi validation cục bộ hoặc lỗi mặc định.
 */
data class AuthUiState(
    val email: String = "",
    val password: String = "",
    val isPasswordVisible: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    @StringRes val errorMessageRes: Int? = null
)

/**
 * Các sự kiện điều hướng hoặc thông báo phản hồi (One-shot UI Effect) từ [AuthViewModel].
 */
sealed class AuthUiEffect {
    /** Đăng nhập thành công */
    data class LoginSuccess(val user: User) : AuthUiEffect()

    /** Hiển thị thông báo Snackbar/Toast */
    data class ShowMessage(val message: String) : AuthUiEffect()
}

/**
 * ViewModel phụ trách quản lý logic xác thực người dùng bằng Email và Mật khẩu qua API auth của backend.
 *
 * @param authRepository Đối tượng Repository cung cấp các phương thức xác thực tài khoản.
 */
@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _effects = Channel<AuthUiEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    /**
     * Cập nhật địa chỉ email người dùng đang nhập vào biểu mẫu.
     *
     * @param email Chuỗi ký tự email mới.
     */
    fun onEmailChanged(email: String) {
        _uiState.update { it.copy(email = email, errorMessage = null, errorMessageRes = null) }
    }

    /**
     * Cập nhật mật khẩu người dùng đang nhập vào biểu mẫu.
     *
     * @param password Chuỗi ký tự mật khẩu mới.
     */
    fun onPasswordChanged(password: String) {
        _uiState.update { it.copy(password = password, errorMessage = null, errorMessageRes = null) }
    }

    /**
     * Chuyển đổi trạng thái ẩn hoặc hiện mật khẩu trên giao diện.
     */
    fun togglePasswordVisibility() {
        _uiState.update { it.copy(isPasswordVisible = !it.isPasswordVisible) }
    }

    /**
     * Xử lý thực hiện Đăng nhập tài khoản bằng Email và Mật khẩu qua `POST /api/auth/login`.
     */
    fun login() {
        val state = _uiState.value
        if (state.isLoading) return

        val email = state.email.trim()
        val password = state.password

        if (email.isBlank()) {
            _uiState.update {
                it.copy(errorMessage = null, errorMessageRes = R.string.auth_error_email_required)
            }
            return
        }
        if (password.isEmpty()) {
            _uiState.update {
                it.copy(errorMessage = null, errorMessageRes = R.string.auth_error_password_required)
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, errorMessageRes = null) }
            val result = authRepository.login(email, password)
            _uiState.update { it.copy(isLoading = false) }

            result.onSuccess { user ->
                _effects.send(AuthUiEffect.LoginSuccess(user))
            }.onFailure { error ->
                // Ưu tiên `detail` tiếng Việt của server; không có thì dùng string resource theo mã lỗi.
                val serverDetail = (error as? AuthException)?.serverDetail
                _uiState.update {
                    it.copy(
                        errorMessage = serverDetail,
                        errorMessageRes = if (serverDetail == null) error.toErrorMessageRes() else null
                    )
                }
            }
        }
    }

    /**
     * Chọn string resource cho lỗi đăng nhập khi server không gửi `detail`.
     *
     * @return Mã string resource tương ứng với [AuthFailureReason], hoặc thông báo chung cho lỗi không phân loại.
     */
    @StringRes
    private fun Throwable.toErrorMessageRes(): Int {
        val reason = (this as? AuthException)?.reason ?: return R.string.auth_error_login_failed
        return when (reason) {
            AuthFailureReason.INVALID_EMAIL -> R.string.auth_error_invalid_email
            AuthFailureReason.INVALID_CREDENTIALS -> R.string.auth_error_invalid_credentials
            AuthFailureReason.RATE_LIMITED -> R.string.auth_error_rate_limited
            AuthFailureReason.SERVER_NOT_CONFIGURED -> R.string.auth_error_server_not_configured
            AuthFailureReason.NETWORK -> R.string.auth_error_network
            AuthFailureReason.UNKNOWN -> R.string.auth_error_login_failed
        }
    }
}
