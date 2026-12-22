package com.example

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

/**
 * Holds non-sensitive runtime status metadata for Developer Diagnostics.
 * Never stores raw API keys, private keys, or authentication/debug tokens.
 */
object AppCheckDiagnostics {
    @Volatile
    var providerName: String = "Not initialized"
        internal set

    @Volatile
    var initStatus: String = "Pending"
        internal set

    @Volatile
    var intentTokenProvided: Boolean = false
        internal set
}

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        // 1. Ensure FirebaseApp is initialized
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        if (FirebaseApp.getApps(context).isEmpty()) {
            AppCheckDiagnostics.providerName = "Unavailable"
            AppCheckDiagnostics.initStatus = "FirebaseApp not initialized (google-services.json missing)"
            Log.e(TAG, "FirebaseApp could not be initialized (app/google-services.json missing from build). Skipping App Check setup.")
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            AppCheckDiagnostics.intentTokenProvided = !debugToken.isNullOrEmpty()

            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit() is required before DebugAppCheckProviderFactory reads it.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret configured successfully.")
            } else {
                Log.w(TAG, "No debug token found in Intent extra.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            AppCheckDiagnostics.providerName = "DebugAppCheckProvider"
            AppCheckDiagnostics.initStatus = if (AppCheckDiagnostics.intentTokenProvided) {
                "Installed (launch intent token supplied)"
            } else {
                "Installed (no launch intent token — standalone debug build may hit HTTP 403)"
            }
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            AppCheckDiagnostics.intentTokenProvided = false
            val resId = context.resources.getIdentifier(
                RECAPTCHA_SITE_KEY_RES,
                "string",
                context.packageName
            )
            if (resId != 0) {
                val siteKey = context.getString(resId)
                if (siteKey.isNotBlank() && siteKey != "recaptcha-site-key-pending-publish") {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    AppCheckDiagnostics.providerName = "RecaptchaEnterpriseProvider"
                    AppCheckDiagnostics.initStatus = "Installed (release reCAPTCHA site key configured)"
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                } else {
                    AppCheckDiagnostics.providerName = "None"
                    AppCheckDiagnostics.initStatus = "recaptcha_site_key is blank or pending publish"
                    Log.e(TAG, "recaptcha_site_key resource string is blank or pending publish.")
                }
            } else {
                AppCheckDiagnostics.providerName = "None"
                AppCheckDiagnostics.initStatus = "recaptcha_site_key string resource not found"
                Log.e(TAG, "recaptcha_site_key string resource not found in package.")
            }
        }
    } catch (e: Exception) {
        AppCheckDiagnostics.providerName = "Error"
        AppCheckDiagnostics.initStatus = e.localizedMessage ?: "Initialization failed"
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

/**
 * Checks whether Firebase App Check currently issues a valid attestation token.
 * Deliberately discards the raw token string and only reports verification status.
 */
fun verifyAppCheckStatus(
    context: Context,
    forceRefresh: Boolean = false,
    onResult: (verified: Boolean, statusLabel: String, detail: String) -> Unit
) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        if (FirebaseApp.getApps(context).isEmpty()) {
            onResult(
                false,
                "Unavailable",
                "FirebaseApp is not initialized. Verify app/google-services.json is included in this build."
            )
            return
        }

        FirebaseAppCheck.getInstance()
            .getAppCheckToken(forceRefresh)
            .addOnSuccessListener { tokenResult ->
                val hasToken = tokenResult.token.isNotBlank()
                if (hasToken) {
                    onResult(
                        true,
                        "Verified",
                        "App Check attestation succeeded via ${AppCheckDiagnostics.providerName}."
                    )
                } else {
                    onResult(
                        false,
                        "Empty token",
                        "Provider returned an empty attestation result."
                    )
                }
            }
            .addOnFailureListener { e ->
                val raw = e.localizedMessage.orEmpty()
                val lower = raw.lowercase()
                val hint = when {
                    "403" in lower || "attestation" in lower || "forbidden" in lower ->
                        "HTTP 403 attestation rejected. On a standalone debug APK, register this app's debug token in Firebase Console -> Security -> App Check, or install an AI Studio / properly signed release build."
                    "too many attempts" in lower || "429" in lower ->
                        "Rate limited (HTTP 429). Wait a few minutes and try again."
                    else -> raw.ifBlank { "Token verification failed." }
                }
                onResult(false, "Rejected / Failed", hint)
            }
    } catch (e: Exception) {
        onResult(false, "Error", e.localizedMessage ?: "Verification check failed.")
    }
}
