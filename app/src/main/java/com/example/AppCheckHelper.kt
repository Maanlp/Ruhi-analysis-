package com.example

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck

private const val TAG = "AppCheckInit"

enum class AppCheckInitState(val label: String) {
    PENDING("Pending"),
    INITIALIZED("Initialized"),
    NOT_CONFIGURED("Not Configured"),
    FAILED("Failed")
}

enum class AppCheckVerificationState(val label: String) {
    NOT_VERIFIED("Not Verified"),
    VERIFYING("Verifying..."),
    VERIFIED("Attestation Verified"),
    REJECTED_APP_CHECK("Rejected (App Check)"),
    FAILED("Verification Failed")
}

/**
 * Holds non-sensitive runtime status metadata for Developer Diagnostics.
 * Never stores raw API keys, private keys, site keys, or authentication/debug tokens.
 *
 * Note: firebase-appcheck-debug:20.0.0 exposes no public SDK API to retrieve the active
 * debug registration secret at runtime; debugSecretExportSupported therefore remains false.
 */
object AppCheckDiagnostics {
    @Volatile
    var providerName: String = "Not initialized"
        internal set

    @Volatile
    var initState: AppCheckInitState = AppCheckInitState.PENDING
        internal set

    @Volatile
    var initStatus: String = "Pending initialization"
        internal set

    @Volatile
    var intentTokenProvided: Boolean = false
        internal set

    @Volatile
    var verificationState: AppCheckVerificationState = AppCheckVerificationState.NOT_VERIFIED
        internal set

    @Volatile
    var verificationDetail: String = ""
        internal set

    @Volatile
    var lastVerifiedAtMs: Long? = null
        internal set

    @Volatile
    var lastSanitizedError: String? = null
        internal set

    @Volatile
    private var installedForProcess: Boolean = false

    private val lock = Any()

    fun configureOnce(context: Context, intent: Intent?) {
        synchronized(lock) {
            if (installedForProcess && initState == AppCheckInitState.INITIALIZED) {
                Log.d(TAG, "App Check already initialized in this process; skipping duplicate install.")
                return
            }

            try {
                val appContext = context.applicationContext ?: context
                val existingApps = FirebaseApp.getApps(appContext)
                val firebaseApp = if (existingApps.isEmpty()) {
                    FirebaseApp.initializeApp(appContext)
                } else {
                    FirebaseApp.getInstance()
                }

                if (firebaseApp == null) {
                    providerName = "Unavailable"
                    initState = AppCheckInitState.NOT_CONFIGURED
                    initStatus = "FirebaseApp not initialized (app/google-services.json missing from build)"
                    Log.e(TAG, "FirebaseApp could not be initialized. Skipping App Check setup.")
                    return
                }

                installVariantAppCheckProvider(firebaseApp, appContext, intent)
                installedForProcess = initState == AppCheckInitState.INITIALIZED
            } catch (e: Exception) {
                providerName = "Error"
                initState = AppCheckInitState.FAILED
                val safe = sanitizeDiagnosticMessage(e.localizedMessage ?: "App Check initialization failed")
                initStatus = safe
                lastSanitizedError = safe
                Log.e(TAG, "Failed to initialize Firebase App Check", e)
            }
        }
    }
}

fun configureAppCheck(context: Context, intent: Intent?) {
    AppCheckDiagnostics.configureOnce(context, intent)
}

/**
 * Performs genuine asynchronous App Check attestation against Firebase using the official SDK.
 * Clearly distinguishes initialization success from server attestation success, and immediately
 * discards the raw token string so no credentials or tokens are ever stored or displayed.
 */
fun verifyAppCheckStatus(
    context: Context,
    forceRefresh: Boolean = true,
    onResult: (state: AppCheckVerificationState, detail: String, verifiedAtMs: Long, sanitizedError: String?) -> Unit
) {
    AppCheckDiagnostics.verificationState = AppCheckVerificationState.VERIFYING
    val nowMs = System.currentTimeMillis()
    try {
        val appContext = context.applicationContext ?: context
        val firebaseApp = if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        } else {
            FirebaseApp.getInstance()
        }

        if (firebaseApp == null) {
            val msg = "FirebaseApp is not initialized. Ensure app/google-services.json is bundled in this APK."
            AppCheckDiagnostics.verificationState = AppCheckVerificationState.FAILED
            AppCheckDiagnostics.verificationDetail = msg
            AppCheckDiagnostics.lastVerifiedAtMs = nowMs
            AppCheckDiagnostics.lastSanitizedError = msg
            onResult(AppCheckVerificationState.FAILED, msg, nowMs, msg)
            return
        }

        if (AppCheckDiagnostics.initState != AppCheckInitState.INITIALIZED) {
            val msg = "App Check provider is not initialized: ${AppCheckDiagnostics.initStatus}"
            AppCheckDiagnostics.verificationState = AppCheckVerificationState.FAILED
            AppCheckDiagnostics.verificationDetail = msg
            AppCheckDiagnostics.lastVerifiedAtMs = nowMs
            AppCheckDiagnostics.lastSanitizedError = msg
            onResult(AppCheckVerificationState.FAILED, msg, nowMs, msg)
            return
        }

        FirebaseAppCheck.getInstance(firebaseApp)
            .getAppCheckToken(forceRefresh)
            .addOnSuccessListener { tokenResult ->
                val checkedAt = System.currentTimeMillis()
                val tokenValid = tokenResult.token.isNotBlank()
                if (tokenValid) {
                    val detail = "Server attestation succeeded via ${AppCheckDiagnostics.providerName}."
                    AppCheckDiagnostics.verificationState = AppCheckVerificationState.VERIFIED
                    AppCheckDiagnostics.verificationDetail = detail
                    AppCheckDiagnostics.lastVerifiedAtMs = checkedAt
                    AppCheckDiagnostics.lastSanitizedError = null
                    onResult(AppCheckVerificationState.VERIFIED, detail, checkedAt, null)
                } else {
                    val err = "App Check provider returned an empty attestation result."
                    AppCheckDiagnostics.verificationState = AppCheckVerificationState.FAILED
                    AppCheckDiagnostics.verificationDetail = err
                    AppCheckDiagnostics.lastVerifiedAtMs = checkedAt
                    AppCheckDiagnostics.lastSanitizedError = err
                    onResult(AppCheckVerificationState.FAILED, err, checkedAt, err)
                }
            }
            .addOnFailureListener { e ->
                val checkedAt = System.currentTimeMillis()
                val safeError = sanitizeDiagnosticMessage(e.localizedMessage.orEmpty())
                val lower = safeError.lowercase()

                val (state, detail) = when {
                    "403" in lower && ("attestation" in lower || "app check" in lower || "app attestation" in lower || "forbidden" in lower) -> {
                        val hint = if (BuildConfig.DEBUG) {
                            "App Check attestation rejected (HTTP 403). Debug builds on a standalone phone require a registered debug token or a signed release APK with reCAPTCHA Enterprise."
                        } else {
                            "App Check attestation rejected (HTTP 403). Confirm the Android package name (com.aistudio.ruhinoir.xkqvmw), SHA-256 fingerprint, and reCAPTCHA Enterprise Android key match in Firebase Console / Google Cloud."
                        }
                        AppCheckVerificationState.REJECTED_APP_CHECK to hint
                    }
                    "recaptcha" in lower || "site key" in lower || "invalid_site_key" in lower -> {
                        AppCheckVerificationState.FAILED to "reCAPTCHA Enterprise configuration error. Verify the Android site key and package name match."
                    }
                    "too many attempts" in lower || "429" in lower || "quota" in lower -> {
                        AppCheckVerificationState.FAILED to "Attestation rate limited (HTTP 429). Wait a few minutes and try again."
                    }
                    "network" in lower || "unable to resolve host" in lower || "timeout" in lower || "failed to connect" in lower -> {
                        AppCheckVerificationState.FAILED to "Network error while contacting Firebase App Check. Check internet connectivity."
                    }
                    "403" in lower -> {
                        AppCheckVerificationState.FAILED to "HTTP 403 received from Firebase (check project permissions, API restrictions, or App Check registration)."
                    }
                    else -> {
                        AppCheckVerificationState.FAILED to safeError.ifBlank { "Server attestation failed." }
                    }
                }

                AppCheckDiagnostics.verificationState = state
                AppCheckDiagnostics.verificationDetail = detail
                AppCheckDiagnostics.lastVerifiedAtMs = checkedAt
                AppCheckDiagnostics.lastSanitizedError = safeError.ifBlank { detail }
                onResult(state, detail, checkedAt, safeError.ifBlank { null })
            }
    } catch (e: Exception) {
        val checkedAt = System.currentTimeMillis()
        val safeError = sanitizeDiagnosticMessage(e.localizedMessage ?: "Verification check failed.")
        AppCheckDiagnostics.verificationState = AppCheckVerificationState.FAILED
        AppCheckDiagnostics.verificationDetail = safeError
        AppCheckDiagnostics.lastVerifiedAtMs = checkedAt
        AppCheckDiagnostics.lastSanitizedError = safeError
        onResult(AppCheckVerificationState.FAILED, safeError, checkedAt, safeError)
    }
}

private val JWT_REGEX = Regex("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{4,}")
private val GOOGLE_API_KEY_REGEX = Regex("AIza[0-9A-Za-z_-]{20,}")
private val UUID_REGEX = Regex("\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b")
private val QUERY_SECRET_REGEX = Regex("([?&](?:key|token|secret|auth)=)[^&\\s]+", RegexOption.IGNORE_CASE)

/**
 * Redacts tokens, API keys, secrets, and query parameters before exposing any error string in UI.
 */
fun sanitizeDiagnosticMessage(raw: String): String {
    if (raw.isBlank()) return ""
    return raw
        .replace(JWT_REGEX, "[REDACTED_TOKEN]")
        .replace(GOOGLE_API_KEY_REGEX, "[REDACTED_KEY]")
        .replace(UUID_REGEX, "[REDACTED_ID]")
        .replace(QUERY_SECRET_REGEX, "$1[REDACTED]")
        .trim()
        .take(320)
}
