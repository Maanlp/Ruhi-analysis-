package com.example

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val PENDING_SITE_KEY_PLACEHOLDER = "recaptcha-site-key-pending-publish"

/**
 * Release-only App Check provider installer using reCAPTCHA Enterprise.
 * Does not depend on any debug token, launch intent, or AI Studio preview environment.
 */
internal fun installVariantAppCheckProvider(
    firebaseApp: FirebaseApp,
    context: Context,
    @Suppress("UNUSED_PARAMETER") intent: Intent?
) {
    AppCheckDiagnostics.intentTokenProvided = false
    val resId = context.resources.getIdentifier(
        RECAPTCHA_SITE_KEY_RES,
        "string",
        context.packageName
    )
    if (resId == 0) {
        AppCheckDiagnostics.providerName = "Not configured"
        AppCheckDiagnostics.initState = AppCheckInitState.NOT_CONFIGURED
        AppCheckDiagnostics.initStatus =
            "recaptcha_site_key string resource is missing from this release APK (include app/src/main/res/values/firebase_applet_config.xml)."
        Log.e(TAG, "recaptcha_site_key string resource not found in release build.")
        return
    }

    val siteKey = context.getString(resId).trim()
    if (siteKey.isEmpty() || siteKey == PENDING_SITE_KEY_PLACEHOLDER) {
        AppCheckDiagnostics.providerName = "Not configured"
        AppCheckDiagnostics.initState = AppCheckInitState.NOT_CONFIGURED
        AppCheckDiagnostics.initStatus = "recaptcha_site_key is blank or pending publish."
        Log.e(TAG, "recaptcha_site_key resource string is blank or placeholder.")
        return
    }

    FirebaseAppCheck.getInstance(firebaseApp).installAppCheckProviderFactory(
        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
    )
    AppCheckDiagnostics.providerName = "RecaptchaEnterpriseProvider"
    AppCheckDiagnostics.initState = AppCheckInitState.INITIALIZED
    AppCheckDiagnostics.initStatus =
        "Initialized (reCAPTCHA Enterprise Android site key configured; run verification to confirm server attestation)"
    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed for release build.")
}
