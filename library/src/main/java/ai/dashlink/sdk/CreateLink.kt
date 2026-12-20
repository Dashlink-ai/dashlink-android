package ai.dashlink.sdk

import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Per-link inputs for [Dashlink.createLink] (Phase 2 G4, scope v3.1 §6).
 *
 * Link properties such as the short domain, store URLs, platform behaviours and
 * fallback come from a Dynamic Link Template: [templateId] if given, otherwise the
 * organization's default template. The request cannot choose a domain.
 *
 * @property destinationUrl https destination (web fallback). When omitted, `null` or blank, the
 *   template's `destination_url` is used as the default.
 */
data class CreateLinkOptions(
    val destinationUrl: String? = null,
    val templateId: String? = null,
    val deepLinkValue: String? = null,
    val params: Map<String, String> = emptyMap(),
    val utmSource: String? = null,
    val utmMedium: String? = null,
    val utmCampaign: String? = null,
    val utmTerm: String? = null,
    val utmContent: String? = null,
    val backHalf: String? = null,
    val title: String? = null,
    val dedupeKey: String? = null,
    val expiresInSeconds: Long? = null,
)

/**
 * Result of [Dashlink.createLink].
 *
 * @property url full short URL, e.g. `https://yourbrand.dshl.in/Ab12Cd`.
 * @property backHalf the short code path segment.
 * @property domain the Dynamic Links domain chosen by the template.
 * @property reused `true` when an existing link was returned (24 h dedupe or idempotent replay).
 */
data class CreatedLink(
    val url: String,
    val backHalf: String,
    val domain: String,
    val reused: Boolean,
)

/**
 * [DashlinkException] raised when [Dashlink.createLink] fails.
 *
 * [code] is the stable machine-readable error code: the server's `error.code`
 * (for example `unauthorized`, `scope_missing`, `sdk_create_disabled`,
 * `key_owner_invalid`, `subscription_required`, `quota_exceeded`, `allow_list_empty`,
 * `domain_not_allowed`, `template_not_found`, `rate_limited`, `daily_cap_exceeded`),
 * or [CODE_NETWORK] for offline / timeout / connection failures and
 * [CODE_NOT_CONFIGURED] when no SDK key is configured.
 *
 * @property statusCode HTTP status, or `null` when no HTTP response was received.
 * @property retryAfterSeconds value of the `Retry-After` header in seconds (429 responses), if present.
 */
class DashlinkCreateLinkException(
    val code: String,
    message: String,
    val statusCode: Int? = null,
    val retryAfterSeconds: Long? = null,
    cause: Throwable? = null,
) : DashlinkException(message, cause) {
    companion object {
        const val CODE_NETWORK = "network"
        const val CODE_NOT_CONFIGURED = "not_configured"
        const val CODE_INVALID_RESPONSE = "invalid_response"
    }
}

internal data class CreateLinkHttpResponse(
    val statusCode: Int,
    val body: String,
    val retryAfter: String?,
)

internal object CreateLinkClient {
    const val DEFAULT_API_BASE_URL = "https://api.dashlink.ai"
    const val CREATE_LINK_PATH = "/api/v1/sdk/create_link"

    /** Initial attempt + at most 2 retries (AC-G4-12). */
    const val MAX_ATTEMPTS = 3

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    @Volatile
    var apiBaseUrl: String = DEFAULT_API_BASE_URL

    /** Backoff sleeper; replaced in tests. */
    @Volatile
    internal var sleeper: (Long) -> Unit = { ms -> Thread.sleep(ms) }

    /** UUID generator; replaced in tests. */
    @Volatile
    internal var idempotencyKeyFactory: () -> String = { UUID.randomUUID().toString() }

    fun updateApiBaseUrl(url: String) {
        val trimmed = url.trim().trimEnd('/')
        val parsed = try {
            URI(trimmed)
        } catch (e: Exception) {
            throw DashlinkException("setApiBaseUrl requires an absolute http(s) URL", e)
        }
        val scheme = parsed.scheme?.lowercase()
        if ((scheme != "https" && scheme != "http") || parsed.host.isNullOrBlank()) {
            throw DashlinkException("setApiBaseUrl requires an absolute http(s) URL")
        }
        apiBaseUrl = trimmed
    }

    internal fun resetForTests() {
        apiBaseUrl = DEFAULT_API_BASE_URL
        sleeper = { ms -> Thread.sleep(ms) }
        idempotencyKeyFactory = { UUID.randomUUID().toString() }
    }

    /** Serialize [options] to the §6 snake_case JSON request body. Null/blank optional fields are omitted. */
    fun serializeRequest(options: CreateLinkOptions): String {
        val json = JSONObject()
        options.destinationUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { json.put("destination_url", it) }
        putIfPresent(json, "template_id", options.templateId)
        putIfPresent(json, "deep_link_value", options.deepLinkValue)
        if (options.params.isNotEmpty()) {
            val params = JSONObject()
            options.params.forEach { (k, v) -> params.put(k, v) }
            json.put("params", params)
        }
        val utm = JSONObject()
        putIfPresent(utm, "source", options.utmSource)
        putIfPresent(utm, "medium", options.utmMedium)
        putIfPresent(utm, "campaign", options.utmCampaign)
        putIfPresent(utm, "term", options.utmTerm)
        putIfPresent(utm, "content", options.utmContent)
        if (utm.length() > 0) json.put("utm", utm)
        putIfPresent(json, "back_half", options.backHalf)
        putIfPresent(json, "title", options.title)
        putIfPresent(json, "dedupe_key", options.dedupeKey)
        options.expiresInSeconds?.let { json.put("expires_in_seconds", it) }
        return json.toString()
    }

    private fun putIfPresent(json: JSONObject, key: String, value: String?) {
        val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
        json.put(key, v)
    }

    /**
     * Perform one create call with one SDK-generated `Idempotency-Key`, reused on the
     * <= 2 retries of transient failures (network errors, HTTP 5xx) with backoff.
     */
    fun create(apiKey: String, options: CreateLinkOptions): CreatedLink {
        val idempotencyKey = idempotencyKeyFactory()
        val body = serializeRequest(options)
        val endpoint = apiBaseUrl + CREATE_LINK_PATH
        DashlinkLogger.debug("createLink start: url=${safeEndpoint(endpoint)}")
        var lastNetworkError: Exception? = null
        var lastServerError: CreateLinkHttpResponse? = null
        for (attempt in 0 until MAX_ATTEMPTS) {
            if (attempt > 0) {
                sleeper(backoffMs(attempt))
            }
            val response = try {
                post(endpoint, apiKey, idempotencyKey, body)
            } catch (e: IOException) {
                lastNetworkError = e
                logAttemptFailure(attempt, "network", DashlinkCreateLinkException.CODE_NETWORK, e.javaClass.simpleName)
                continue
            }
            if (response.statusCode in 200..299) {
                val link = parseCreatedLink(response.body)
                DashlinkLogger.info(
                    "createLink finish: status=${response.statusCode} reused=${link.reused} attempts=${attempt + 1}",
                )
                return link
            }
            if (response.statusCode >= 500 && attempt < MAX_ATTEMPTS - 1) {
                lastServerError = response
                logAttemptFailure(attempt, response.statusCode.toString(), parseErrorCode(response.body), null)
                continue
            }
            val error = mapError(response)
            DashlinkLogger.error(
                "createLink finish: status=${response.statusCode} code=${error.code}" +
                    (error.retryAfterSeconds?.let { " retry_after_s=$it" } ?: "") +
                    " attempts=${attempt + 1}",
            )
            throw error
        }
        DashlinkLogger.error(
            "createLink finish: status=network code=${DashlinkCreateLinkException.CODE_NETWORK} " +
                "error=${lastNetworkError?.javaClass?.simpleName ?: "HttpServerError"} attempts=$MAX_ATTEMPTS",
        )
        val netError = lastNetworkError
        if (netError != null || lastServerError == null) {
            throw DashlinkCreateLinkException(
                code = DashlinkCreateLinkException.CODE_NETWORK,
                message = "createLink failed: network error (${netError?.javaClass?.simpleName ?: "unknown"})",
                cause = netError,
            )
        }
        throw mapError(lastServerError)
    }

    private fun logAttemptFailure(attempt: Int, status: String, code: String?, errorType: String?) {
        val suffix = if (attempt < MAX_ATTEMPTS - 1) "retry: attempt=${attempt + 1}" else "finish:"
        DashlinkLogger.info(
            "createLink $suffix status=$status" +
                (code?.let { " code=$it" } ?: "") +
                (errorType?.let { " error=$it" } ?: ""),
        )
    }

    /** AC-G4-12 backoff: 1 s before the first retry, 3 s before the second. */
    private fun backoffMs(attempt: Int): Long = if (attempt <= 1) 1_000L else 3_000L

    private fun safeEndpoint(endpoint: String): String =
        try {
            DashlinkLogger.sanitizeUrl(URI(endpoint))
        } catch (_: Exception) {
            "<invalid>"
        }

    private fun post(endpoint: String, apiKey: String, idempotencyKey: String, body: String): CreateLinkHttpResponse {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "DashlinkAndroid/${Dashlink.SDK_VERSION}")
            setRequestProperty("X-API-Key", apiKey)
            setRequestProperty("Idempotency-Key", idempotencyKey)
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).readText()
            }.orEmpty()
            return CreateLinkHttpResponse(code, text, conn.getHeaderField("Retry-After"))
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseCreatedLink(body: String): CreatedLink {
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw DashlinkCreateLinkException(
                DashlinkCreateLinkException.CODE_INVALID_RESPONSE,
                "createLink returned an unreadable response",
                cause = e,
            )
        }
        // Some gateways wrap payloads as {"message": {...}}; accept both.
        val payload = json.optJSONObject("message") ?: json
        val url = payload.optString("url", "")
        if (url.isBlank()) {
            throw DashlinkCreateLinkException(
                DashlinkCreateLinkException.CODE_INVALID_RESPONSE,
                "createLink response is missing url",
            )
        }
        val backHalf = payload.optString("back_half", "").ifBlank { url.substringAfterLast('/') }
        val domain = payload.optString("domain", "").ifBlank {
            try {
                URI(url).host.orEmpty()
            } catch (_: Exception) {
                ""
            }
        }
        return CreatedLink(
            url = url,
            backHalf = backHalf,
            domain = domain,
            reused = payload.optBoolean("reused", false),
        )
    }

    internal fun parseErrorCode(body: String): String? =
        try {
            val json = JSONObject(body)
            val err = json.opt("error")
            when (err) {
                is JSONObject -> err.optString("code", "").takeIf { it.isNotBlank() }
                is String -> err.takeIf { it.isNotBlank() }
                else -> null
            }
        } catch (_: Exception) {
            null
        }

    private fun parseErrorMessage(body: String): String? =
        try {
            (JSONObject(body).opt("error") as? JSONObject)?.optString("message", "")?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }

    internal fun parseRetryAfterSeconds(value: String?): Long? {
        val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return v.toLongOrNull()?.takeIf { it >= 0 }
    }

    internal fun defaultCodeForStatus(status: Int): String = when (status) {
        401 -> "unauthorized"
        402 -> "quota_exceeded"
        403 -> "forbidden"
        422 -> "invalid_destination"
        429 -> "rate_limited"
        in 500..599 -> "internal_error"
        else -> "http_$status"
    }

    internal fun mapError(response: CreateLinkHttpResponse): DashlinkCreateLinkException {
        val code = parseErrorCode(response.body) ?: defaultCodeForStatus(response.statusCode)
        val serverMessage = parseErrorMessage(response.body)
        val retryAfter = parseRetryAfterSeconds(response.retryAfter)
        val message = buildString {
            append("createLink failed: HTTP ${response.statusCode} $code")
            if (serverMessage != null) append(" - $serverMessage")
            if (retryAfter != null) append(" (retry after ${retryAfter}s)")
        }
        return DashlinkCreateLinkException(
            code = code,
            message = message,
            statusCode = response.statusCode,
            retryAfterSeconds = retryAfter,
        )
    }
}
