package com.epubpro.feature.reader

import android.content.Context
import androidx.annotation.StringRes
import com.epubpro.core.ai.AiErrorReason
import com.epubpro.core.ai.AiServiceException
import com.epubpro.core.designsystem.R

/**
 * Câu báo cho người đọc ứng với từng lý do lỗi AI.
 *
 * @return Resource của câu báo. [AiErrorReason.RULE_VIOLATED] và [AiErrorReason.UNKNOWN] nhận thêm một
 *         tham số là [AiServiceException.detail].
 */
@StringRes
internal fun AiErrorReason.messageRes(): Int = when (this) {
    AiErrorReason.MISSING_API_KEY -> R.string.ai_error_missing_key
    AiErrorReason.NO_TEXT -> R.string.ai_error_no_text
    AiErrorReason.NETWORK -> R.string.ai_error_network
    AiErrorReason.INVALID_RESPONSE -> R.string.ai_error_invalid_response
    AiErrorReason.CONTENT_BLOCKED -> R.string.ai_error_content_blocked
    AiErrorReason.CONTENT_MISMATCH -> R.string.ai_error_content_mismatch
    AiErrorReason.RULE_VIOLATED -> R.string.ai_error_rule_violated_format
    AiErrorReason.INVALID_REQUEST -> R.string.ai_error_invalid_request
    AiErrorReason.INVALID_API_KEY -> R.string.ai_error_invalid_key
    AiErrorReason.MODEL_UNAVAILABLE -> R.string.ai_error_model_unavailable
    AiErrorReason.SERVICE_UNAVAILABLE -> R.string.ai_error_service_unavailable
    AiErrorReason.QUOTA_EXCEEDED -> R.string.ai_error_quota
    AiErrorReason.UNKNOWN -> R.string.ai_error_http_format
}

/**
 * Đổi lỗi bắt được khi gọi AI thành câu hiện trong bảng AI thuần Việt.
 *
 * @param error Lỗi bắt được.
 * @param fallbackRes Câu dùng khi lỗi không phải [AiServiceException], tức app không biết lý do.
 * @return Câu của Gemini nếu có, ngược lại là câu của app theo lý do lỗi.
 */
internal fun Context.aiErrorText(error: Throwable, @StringRes fallbackRes: Int): String {
    val failure = error as? AiServiceException ?: return getString(fallbackRes)
    return failure.serverMessage ?: getString(failure.reason.messageRes(), failure.detail)
}
