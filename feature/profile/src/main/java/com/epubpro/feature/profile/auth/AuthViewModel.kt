package com.epubpro.feature.profile.auth

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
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
 * Trạng thái giao diện của màn hình Xác thực Đăng nhập bằng Email và Mật khẩu (Supabase Auth).
 *
 * @property email Địa chỉ email người dùng đang nhập.
 * @property password Mật khẩu người dùng đang nhập.
 * @property isPasswordVisible Cờ bật/tắt hiển thị ký tự mật khẩu.
 * @property isLoading Cờ đang gửi yêu cầu đăng nhập.
 * @property errorMessage Thông báo lỗi động từ máy chủ/repository nếu có.
 * @property errorMessageRes Mã string resource cho lỗi validation cục bộ hoặc lỗi mặc định.
 * @property isForgotPasswordDialogOpen Trạng thái mở hộp thoại quên mật khẩu.
 * @property forgotPasswordEmail Email nhập trong hộp thoại khôi phục mật khẩu.
 * @property forgotPasswordSuccessMessage Email đã gửi liên kết khôi phục thành công nếu có.
 * @property isForgotPasswordLoading Cờ đang gửi yêu cầu khôi phục mật khẩu.
 */
data class AuthUiState(
    val email: String = "",
    val password: String = "",
    val isPasswordVisible: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    @StringRes val errorMessageRes: Int? = null,
    val isForgotPasswordDialogOpen: Boolean = false,
    val forgotPasswordEmail: String = "",
    val forgotPasswordSuccessMessage: String? = null,
    val isForgotPasswordLoading: Boolean = false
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
 * ViewModel phụ trách quản lý logic xác thực người dùng bằng Email và Mật khẩu qua Supabase Auth.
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
     * Mở hộp thoại Khôi phục mật khẩu.
     */
    fun openForgotPasswordDialog() {
        _uiState.update {
            it.copy(
                isForgotPasswordDialogOpen = true,
                forgotPasswordEmail = it.email,
                forgotPasswordSuccessMessage = null
            )
        }
    }

    /**
     * Đóng hộp thoại Khôi phục mật khẩu.
     */
    fun closeForgotPasswordDialog() {
        _uiState.update {
            it.copy(
                isForgotPasswordDialogOpen = false,
                forgotPasswordSuccessMessage = null
            )
        }
    }

    /**
     * Cập nhật email trong hộp thoại Khôi phục mật khẩu.
     *
     * @param email Chuỗi email cần nhận liên kết đặt lại.
     */
    fun onForgotPasswordEmailChanged(email: String) {
        _uiState.update { it.copy(forgotPasswordEmail = email) }
    }

    /**
     * Gửi yêu cầu đặt lại mật khẩu tới email người dùng đã nhập.
     */
    fun submitForgotPassword() {
        val targetEmail = _uiState.value.forgotPasswordEmail.trim()
        if (targetEmail.isBlank()) {
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isForgotPasswordLoading = true) }
            val result = authRepository.sendPasswordResetEmail(targetEmail)
            _uiState.update { it.copy(isForgotPasswordLoading = false) }

            result.onSuccess {
                _uiState.update {
                    it.copy(forgotPasswordSuccessMessage = targetEmail)
                }
            }.onFailure { error ->
                val msg = error.message?.takeIf { it.isNotBlank() }
                _uiState.update {
                    it.copy(
                        errorMessage = msg,
                        errorMessageRes = if (msg == null) R.string.auth_error_forgot_password_failed else null
                    )
                }
            }
        }
    }

    /**
     * Xử lý thực hiện Đăng nhập tài khoản bằng Email và Mật khẩu trực tiếp qua Supabase Auth.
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
                val msg = error.message?.takeIf { it.isNotBlank() }
                _uiState.update {
                    it.copy(
                        errorMessage = msg,
                        errorMessageRes = if (msg == null) R.string.auth_error_login_failed else null
                    )
                }
            }
        }
    }
}
