package com.example.ai

import com.example.BuildConfig
import com.example.sanitizeDiagnosticMessage
import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.ContentBlockedException
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.InvalidLocationException
import com.google.firebase.ai.type.PermissionMissingException
import com.google.firebase.ai.type.PromptBlockedException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ServiceConnectionHandshakeFailedException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.ai.type.UnsupportedUserLocationException
import kotlinx.coroutines.TimeoutCancellationException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class AiFailureCategory(val label: String) {
    MISSING_CONFIG("Missing Firebase Config"),
    APP_CHECK("App Check Attestation"),
    MODEL_UNAVAILABLE("Model Availability"),
    PERMISSIONS("Permissions / API Restriction"),
    BILLING("Billing Required"),
    QUOTA("Quota / Rate Limit"),
    NETWORK("Network / Timeout"),
    CONTENT_POLICY("Safety / Output Limit"),
    OTHER("AI Service Error")
}

data class ClassifiedAiError(
    val category: AiFailureCategory,
    val userMessage: String,
    val sanitizedDetail: String,
    val isTransient: Boolean
)

/**
 * Classifies Firebase AI Logic and App Check failures accurately by examining both
 * the typed SDK exception and the actual sanitized error message.
 * Never assumes every HTTP 403 is an App Check failure.
 */
object AiErrorClassifier {

    private val APP_CHECK_INDICATORS = listOf(
        "app check", "appcheck", "app attestation", "attestation failed",
        "firebase_app_check", "x-firebase-appcheck", "unverified request",
        "missing or invalid app check"
    )

    private val BILLING_INDICATORS = listOf(
        "billing", "blaze", "payment required", "cloud billing"
    )

    private val MODEL_UNAVAILABLE_INDICATORS = listOf(
        "model not found", "not supported for generatecontent",
        "unsupported model", "is not found", "deprecated", "404"
    )

    private val PERMISSION_INDICATORS = listOf(
        "permission_denied", "permission denied", "insufficient permission",
        "caller does not have permission", "api_key_android_app_blocked",
        "api_key_service_blocked", "api_key_http_referrer_blocked",
        "forbidden", "unauthorized", "401"
    )

    private val QUOTA_INDICATORS = listOf(
        "quota", "rate limit", "too many requests", "resource_exhausted",
        "resource exhausted", "429"
    )

    private val TRANSIENT_SERVER_INDICATORS = listOf(
        "unavailable", "overloaded", "high demand", "deadline exceeded",
        "internal", "500", "502", "503", "504"
    )

    private val NETWORK_INDICATORS = listOf(
        "unable to resolve host", "no address associated", "failed to connect",
        "connection reset", "network is unreachable", "sockettimeout", "timed out"
    )

    fun classify(throwable: Throwable): ClassifiedAiError {
        val raw = buildString {
            append(throwable.localizedMessage.orEmpty())
            val causeMsg = throwable.cause?.localizedMessage.orEmpty()
            if (causeMsg.isNotBlank() && causeMsg !in this) {
                if (isNotEmpty()) append(" | ")
                append(causeMsg)
            }
        }
        val safe = sanitizeDiagnosticMessage(raw)
        val lower = safe.lowercase()

        // 1. Missing Firebase config / initialization
        if ("google-services.json" in lower || "default firebaseapp is not initialized" in lower) {
            return ClassifiedAiError(
                category = AiFailureCategory.MISSING_CONFIG,
                userMessage = "Firebase config (app/google-services.json) is missing from this APK. Add GOOGLE_SERVICES_JSON in GitHub Actions Secrets or export from AI Studio.",
                sanitizedDetail = safe,
                isTransient = false
            )
        }

        // 2. Typed SDK exceptions first
        when (throwable) {
            is ServiceDisabledException -> return ClassifiedAiError(
                category = AiFailureCategory.PERMISSIONS,
                userMessage = "Firebase AI Logic API is disabled for this project. Enable Vertex AI / Gemini Developer API in Firebase Console.",
                sanitizedDetail = safe,
                isTransient = false
            )

            is APINotConfiguredException, is InvalidAPIKeyException -> return ClassifiedAiError(
                category = AiFailureCategory.PERMISSIONS,
                userMessage = "Firebase API configuration or key restriction rejected this request. Check package name & SHA-256 restrictions in Google Cloud Console.",
                sanitizedDetail = safe,
                isTransient = false
            )

            is PermissionMissingException -> {
                return if (APP_CHECK_INDICATORS.any { it in lower }) {
                    appCheckError(safe)
                } else {
                    ClassifiedAiError(
                        category = AiFailureCategory.PERMISSIONS,
                        userMessage = "Firebase request denied due to missing permissions or API restrictions: ${safe.ifBlank { "Check IAM / API key restrictions." }}",
                        sanitizedDetail = safe,
                        isTransient = false
                    )
                }
            }

            is QuotaExceededException -> return ClassifiedAiError(
                category = AiFailureCategory.QUOTA,
                userMessage = "AI quota or rate limit reached (HTTP 429). Wait a moment or switch to the Economy preset.",
                sanitizedDetail = safe,
                isTransient = true
            )

            is RequestTimeoutException, is TimeoutCancellationException, is SocketTimeoutException -> return ClassifiedAiError(
                category = AiFailureCategory.NETWORK,
                userMessage = "Request timed out while waiting for Gemini. Local analysis results were kept — tap Retry AI Inspection.",
                sanitizedDetail = safe,
                isTransient = true
            )

            is UnknownHostException, is ConnectException, is ServiceConnectionHandshakeFailedException -> return ClassifiedAiError(
                category = AiFailureCategory.NETWORK,
                userMessage = "Cannot reach Firebase AI servers. Check your internet connection and retry.",
                sanitizedDetail = safe,
                isTransient = true
            )

            is UnsupportedUserLocationException, is InvalidLocationException -> return ClassifiedAiError(
                category = AiFailureCategory.PERMISSIONS,
                userMessage = "Gemini API is not available in the current region/location setting.",
                sanitizedDetail = safe,
                isTransient = false
            )

            is PromptBlockedException, is ContentBlockedException -> return ClassifiedAiError(
                category = AiFailureCategory.CONTENT_POLICY,
                userMessage = "The model blocked this content under safety policies. Try selecting a different video clip or trimming frames.",
                sanitizedDetail = safe,
                isTransient = false
            )

            is ResponseStoppedException -> return ClassifiedAiError(
                category = AiFailureCategory.CONTENT_POLICY,
                userMessage = "Response ended early before finishing JSON output. Try the Economy preset or fewer frames.",
                sanitizedDetail = safe,
                isTransient = false
            )

            is IOException -> return ClassifiedAiError(
                category = AiFailureCategory.NETWORK,
                userMessage = "Network I/O error during AI analysis. Check connectivity and tap Retry AI Inspection.",
                sanitizedDetail = safe,
                isTransient = true
            )
        }

        // 3. Message-level classification (never treat bare HTTP 403 as App Check without evidence)
        return when {
            APP_CHECK_INDICATORS.any { it in lower } -> appCheckError(safe)

            BILLING_INDICATORS.any { it in lower } -> ClassifiedAiError(
                category = AiFailureCategory.BILLING,
                userMessage = "Billing is required or inactive for this Firebase/Cloud request. Check billing status in Google Cloud Console.",
                sanitizedDetail = safe,
                isTransient = false
            )

            QUOTA_INDICATORS.any { it in lower } -> ClassifiedAiError(
                category = AiFailureCategory.QUOTA,
                userMessage = "AI quota or rate limit reached (HTTP 429). Wait a moment or try the Economy preset.",
                sanitizedDetail = safe,
                isTransient = true
            )

            "403" in lower -> ClassifiedAiError(
                category = AiFailureCategory.PERMISSIONS,
                userMessage = "Access denied (HTTP 403) — not explicitly flagged as App Check. Check Firebase API permissions, key restrictions, billing, and App Check status in Settings.",
                sanitizedDetail = safe,
                isTransient = false
            )

            PERMISSION_INDICATORS.any { it in lower } -> ClassifiedAiError(
                category = AiFailureCategory.PERMISSIONS,
                userMessage = "Authorization error: ${safe.ifBlank { "Check Firebase API permissions and restrictions." }}",
                sanitizedDetail = safe,
                isTransient = false
            )

            MODEL_UNAVAILABLE_INDICATORS.any { it in lower } -> ClassifiedAiError(
                category = AiFailureCategory.MODEL_UNAVAILABLE,
                userMessage = "Configured Gemini model is unavailable for this project right now. Try switching presets or verify model access.",
                sanitizedDetail = safe,
                isTransient = false
            )

            NETWORK_INDICATORS.any { it in lower } -> ClassifiedAiError(
                category = AiFailureCategory.NETWORK,
                userMessage = "Network error while contacting Gemini. Local results were kept — check connection and retry.",
                sanitizedDetail = safe,
                isTransient = true
            )

            throwable is ServerException && TRANSIENT_SERVER_INDICATORS.any { it in lower } -> ClassifiedAiError(
                category = AiFailureCategory.NETWORK,
                userMessage = "Gemini service is temporarily busy (500/502/503/504). Tap Retry AI Inspection in a moment.",
                sanitizedDetail = safe,
                isTransient = true
            )

            else -> ClassifiedAiError(
                category = AiFailureCategory.OTHER,
                userMessage = safe.ifBlank { "Cloud AI analysis failed. Local results were kept — tap Retry AI Inspection." },
                sanitizedDetail = safe,
                isTransient = false
            )
        }
    }

    private fun appCheckError(safeDetail: String): ClassifiedAiError {
        val hint = if (BuildConfig.DEBUG) {
            "App Check attestation rejected. Standalone debug APKs on a phone cannot receive AI Studio's launch token — install a signed release APK (reCAPTCHA Enterprise) or register the debug token in Firebase Console."
        } else {
            "App Check attestation rejected. Open Settings → App Check & Runtime Diagnostics, verify SHA-256, package name (com.aistudio.ruhinoir.xkqvmw), and reCAPTCHA Enterprise Android key match in Firebase Console."
        }
        return ClassifiedAiError(
            category = AiFailureCategory.APP_CHECK,
            userMessage = hint,
            sanitizedDetail = safeDetail,
            isTransient = false
        )
    }
}
