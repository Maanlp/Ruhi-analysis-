package com.example

import com.example.ai.AiErrorClassifier
import com.example.ai.AiFailureCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AiErrorClassifierTest {

    @Test
    fun `classifies missing google-services config`() {
        val res = AiErrorClassifier.classify(IllegalStateException("Default FirebaseApp is not initialized"))
        assertEquals(AiFailureCategory.MISSING_CONFIG, res.category)
        assertFalse(res.isTransient)
    }

    @Test
    fun `distinguishes explicit app check rejection from bare HTTP 403`() {
        val appCheckErr = AiErrorClassifier.classify(
            RuntimeException("HTTP 403: App attestation failed (x-firebase-appcheck invalid)")
        )
        assertEquals(AiFailureCategory.APP_CHECK, appCheckErr.category)
        assertFalse(appCheckErr.isTransient)

        val bare403 = AiErrorClassifier.classify(
            RuntimeException("HTTP 403 Forbidden: caller does not have permission")
        )
        assertEquals(AiFailureCategory.PERMISSIONS, bare403.category)
        assertFalse(bare403.isTransient)
        assertTrue(bare403.userMessage.contains("not explicitly flagged as App Check"))
    }

    @Test
    fun `classifies billing model quota and network errors accurately`() {
        val billing = AiErrorClassifier.classify(RuntimeException("HTTP 403: Cloud billing account must be enabled"))
        assertEquals(AiFailureCategory.BILLING, billing.category)
        assertFalse(billing.isTransient)

        val modelErr = AiErrorClassifier.classify(RuntimeException("models/gemini-2.5-pro is not found (404)"))
        assertEquals(AiFailureCategory.MODEL_UNAVAILABLE, modelErr.category)
        assertFalse(modelErr.isTransient)

        val quotaErr = AiErrorClassifier.classify(RuntimeException("HTTP 429 RESOURCE_EXHAUSTED quota exceeded"))
        assertEquals(AiFailureCategory.QUOTA, quotaErr.category)
        assertTrue(quotaErr.isTransient)

        val timeoutErr = AiErrorClassifier.classify(SocketTimeoutException("Read timed out"))
        assertEquals(AiFailureCategory.NETWORK, timeoutErr.category)
        assertTrue(timeoutErr.isTransient)

        val hostErr = AiErrorClassifier.classify(UnknownHostException("Unable to resolve host"))
        assertEquals(AiFailureCategory.NETWORK, hostErr.category)
        assertTrue(hostErr.isTransient)

        val ioErr = AiErrorClassifier.classify(IOException("Connection reset by peer"))
        assertEquals(AiFailureCategory.NETWORK, ioErr.category)
        assertTrue(ioErr.isTransient)

        val quotaWithModelPath = AiErrorClassifier.classify(
            RuntimeException("POST https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-pro:generateContent failed: HTTP 429 quota exceeded")
        )
        assertEquals(AiFailureCategory.QUOTA, quotaWithModelPath.category)
        assertTrue(quotaWithModelPath.isTransient)

        val permWithModelPath = AiErrorClassifier.classify(
            RuntimeException("POST https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-pro:generateContent failed: HTTP 403 permission_denied")
        )
        assertEquals(AiFailureCategory.PERMISSIONS, permWithModelPath.category)
        assertFalse(permWithModelPath.isTransient)
    }

    @Test
    fun `sanitizeDiagnosticMessage redacts JWT API keys UUIDs and query secrets`() {
        val fakeJwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.SflKxwRJSMeKKF2QT4fwpMeJf36POk6y"
        val fakeApiKey = "AIzaSyFAKEKEYVALUE0000000000000000000"
        val fakeUuid = "550e8400-e29b-41d4-a716-446655440000"
        val raw = "Failed https://example.com?key=secret123&token=abc jwt=$fakeJwt apiKey=$fakeApiKey id=$fakeUuid"

        val safe = sanitizeDiagnosticMessage(raw)
        assertFalse("JWT leaked: $safe", safe.contains(fakeJwt))
        assertFalse("API key leaked: $safe", safe.contains(fakeApiKey))
        assertFalse("UUID leaked: $safe", safe.contains(fakeUuid))
        assertFalse("Query key leaked: $safe", safe.contains("secret123"))
        assertFalse("Query token leaked: $safe", safe.contains("token=abc"))
        assertTrue(safe.contains("[REDACTED_TOKEN]"))
        assertTrue(safe.contains("[REDACTED_KEY]"))
        assertTrue(safe.contains("[REDACTED_ID]"))
        assertTrue(safe.contains("key=[REDACTED]"))
        assertTrue(safe.contains("token=[REDACTED]"))
    }
}
