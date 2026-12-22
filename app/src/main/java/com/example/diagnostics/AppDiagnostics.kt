package com.example.diagnostics

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.AppCheckDiagnostics
import com.example.AppCheckInitState
import com.example.AppCheckVerificationState
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RuntimeDiagnostics(
    val applicationId: String,
    val buildVariant: String,
    val isDebugBuild: Boolean,
    val sha1Fingerprint: String,
    val sha256Fingerprint: String,
    val hasMultipleSigners: Boolean,
    val firebaseProjectId: String,
    val firebaseAppId: String,
    val appCheckProvider: String,
    val appCheckInitState: AppCheckInitState,
    val appCheckInitStatus: String,
    val appCheckIntentTokenProvided: Boolean,
    val appCheckVerificationState: AppCheckVerificationState,
    val appCheckVerificationDetail: String,
    val lastVerifiedAtMs: Long?,
    val lastSanitizedError: String?
)

/**
 * Reads actual runtime package, signing certificate (via PackageManager & SigningInfo),
 * Firebase configuration identifiers, and App Check status.
 * Never returns dummy fingerprints, API keys, private keys, or authentication tokens.
 */
@Suppress("DEPRECATION")
fun readRuntimeDiagnostics(context: Context): RuntimeDiagnostics {
    val pkgName = context.packageName
    val pm = context.packageManager

    var sha1 = "Unavailable"
    var sha256 = "Unavailable"
    var multipleSigners = false

    runCatching {
        val certBytesList: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                multipleSigners = signingInfo.hasMultipleSigners()
                val sigs = if (multipleSigners) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
                sigs?.map { it.toByteArray() } ?: emptyList()
            } else {
                emptyList()
            }
        } else {
            val info = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
            info.signatures?.map { it.toByteArray() } ?: emptyList()
        }

        val primaryCert = certBytesList.firstOrNull()
        if (primaryCert != null && primaryCert.isNotEmpty()) {
            sha1 = computeDigestHex(primaryCert, "SHA-1")
            sha256 = computeDigestHex(primaryCert, "SHA-256")
        }
    }

    val firebaseApp = runCatching {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        FirebaseApp.getApps(context).firstOrNull()
    }.getOrNull()

    val projectId = firebaseApp?.options?.projectId?.takeIf { it.isNotBlank() } ?: "Not initialized"
    val appId = firebaseApp?.options?.applicationId?.takeIf { it.isNotBlank() } ?: "Not initialized"

    return RuntimeDiagnostics(
        applicationId = pkgName,
        buildVariant = "${BuildConfig.BUILD_TYPE} (debug=${BuildConfig.DEBUG})",
        isDebugBuild = BuildConfig.DEBUG,
        sha1Fingerprint = sha1,
        sha256Fingerprint = sha256,
        hasMultipleSigners = multipleSigners,
        firebaseProjectId = projectId,
        firebaseAppId = appId,
        appCheckProvider = AppCheckDiagnostics.providerName,
        appCheckInitState = AppCheckDiagnostics.initState,
        appCheckInitStatus = AppCheckDiagnostics.initStatus,
        appCheckIntentTokenProvided = AppCheckDiagnostics.intentTokenProvided,
        appCheckVerificationState = AppCheckDiagnostics.verificationState,
        appCheckVerificationDetail = AppCheckDiagnostics.verificationDetail,
        lastVerifiedAtMs = AppCheckDiagnostics.lastVerifiedAtMs,
        lastSanitizedError = AppCheckDiagnostics.lastSanitizedError
    )
}

fun formatDiagnosticTimestamp(timestampMs: Long?): String {
    if (timestampMs == null || timestampMs <= 0L) return "Not verified yet"
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestampMs))
}

private fun computeDigestHex(bytes: ByteArray, algorithm: String): String {
    val digest = MessageDigest.getInstance(algorithm).digest(bytes)
    return digest.joinToString(":") { b -> "%02X".format(b) }
}
