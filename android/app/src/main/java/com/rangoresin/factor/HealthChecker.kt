package com.rangoresin.factor

import java.net.HttpURLConnection
import java.net.URL

data class HealthResult(
    val ok: Boolean,
    val latencyMs: Long,
    val statusCode: Int = 0,
    val errorMessage: String? = null
)

object HealthChecker {
    private const val CONNECT_TIMEOUT_MS = 4500
    private const val READ_TIMEOUT_MS = 4500

    fun check(baseUrl: String): HealthResult {
        val normalized = ServerConfig.normalizeHttpsUrl(baseUrl)
            ?: return HealthResult(
                ok = false,
                latencyMs = 0L,
                errorMessage = "آدرس سرور نامعتبر است"
            )

        val startedAt = System.currentTimeMillis()
        var connection: HttpURLConnection? = null
        return try {
            val url = URL("$normalized/api/health")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Accept", "application/json")
            }

            val code = connection.responseCode
            val elapsed = System.currentTimeMillis() - startedAt
            val ok = code in 200..299
            HealthResult(
                ok = ok,
                latencyMs = elapsed,
                statusCode = code,
                errorMessage = if (ok) null else "کد پاسخ HTTP $code"
            )
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - startedAt
            HealthResult(
                ok = false,
                latencyMs = elapsed,
                errorMessage = e.localizedMessage ?: "خطا در برقراری ارتباط"
            )
        } finally {
            connection?.disconnect()
        }
    }
}
