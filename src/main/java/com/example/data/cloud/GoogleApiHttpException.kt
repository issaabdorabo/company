package com.example.data.cloud

import org.json.JSONObject

/** HTTP error returned by a Google API request. */
class GoogleApiHttpException(
    val statusCode: Int,
    override val message: String
) : Exception(message)

/** Extracts Google's human-readable error message, falling back to the supplied text. */
internal fun parseGoogleApiError(
    statusCode: Int,
    body: String,
    fallback: String
): String {
    val detail = runCatching {
        val root = JSONObject(body)
        root.optJSONObject("error")?.optString("message")
            ?.takeIf { it.isNotBlank() }
            ?: root.optString("message").takeIf { it.isNotBlank() }
    }.getOrNull()
    val normalizedDetail = detail.orEmpty().lowercase()
    val driveApiDisabled = statusCode == 403 &&
        normalizedDetail.contains("drive.googleapis.com") &&
        (normalizedDetail.contains("has not been used") ||
            normalizedDetail.contains("disabled") ||
            normalizedDetail.contains("service_disabled"))
    val userMessage = if (driveApiDisabled) {
        "خدمة Google Drive API غير مفعّلة في مشروع التطبيق (mkhzny-c1402، رقم 507835633145). " +
            "فعّلها من Google Cloud Console عبر: " +
            "https://console.cloud.google.com/apis/library/drive.googleapis.com?project=mkhzny-c1402 " +
            "ثم انتظر بضع دقائق وأعد المحاولة."
    } else {
        detail ?: fallback
    }
    return buildString {
        append(userMessage)
        if (statusCode > 0) {
            append(" (HTTP ")
            append(statusCode)
            append(')')
        }
    }
}
