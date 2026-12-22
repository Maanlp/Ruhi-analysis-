package com.example

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

private const val TAG = "AppCheckInit"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

/**
 * Debug-only App Check provider installer.
 * Isolated to src/debug so DebugAppCheckProviderFactory and debug token logic
 * are never compiled into production release APKs.
 */
internal fun installVariantAppCheckProvider(
    firebaseApp: FirebaseApp,
    context: Context,
    intent: Intent?
) {
    val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
    val hasIntentToken = !debugToken.isNullOrEmpty()
    AppCheckDiagnostics.intentTokenProvided = hasIntentToken

    if (hasIntentToken) {
        val persistenceKey = firebaseApp.persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        // Synchronous commit() is required before DebugAppCheckProviderFactory reads it.
        prefs.edit()
            .putString(DEBUG_SECRET_KEY, debugToken)
            .commit()
        Log.d(TAG, "App Check debug secret configured from launch intent.")
    } else {
        Log.w(TAG, "No debug token found in launch Intent extra.")
    }

    FirebaseAppCheck.getInstance(firebaseApp).installAppCheckProviderFactory(
        DebugAppCheckProviderFactory.getInstance()
    )
    AppCheckDiagnostics.providerName = "DebugAppCheckProvider"
    AppCheckDiagnostics.initState = AppCheckInitState.INITIALIZED
    AppCheckDiagnostics.initStatus = if (hasIntentToken) {
        "Initialized (debug provider with launch intent token)"
    } else {
        "Initialized (debug provider without launch intent token — standalone debug builds require a registered debug token or a signed release build)"
    }
    Log.d(TAG, "DebugAppCheckProviderFactory installed.")
}
