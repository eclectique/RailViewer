package com.railviewer.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class Credentials(val site: String, val email: String, val key: String) {
    override fun toString() = "Credentials(redacted)"
}
data class RailItem(val json: JSONObject) {
    val id: Int get() = json.optInt("id")
    val title: String get() = json.text("title").ifBlank { json.text("name") }
    val status: Int get() = json.optInt("status_id")
}
data class RailPage(val items: List<RailItem>, val nextOffset: Int? = null)
data class RailStatus(val id: Int, val label: String)
fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)
fun JSONArray.items(): List<RailItem> = (0 until length()).map { RailItem(getJSONObject(it)) }

object ApiRules {
    fun credentials(site: String, email: String, key: String): Credentials {
        val cleanEmail = email.trim()
        val cleanKey = key.trim()
        require(cleanEmail.isNotEmpty() && ':' !in cleanEmail && cleanKey.isNotEmpty()) { "Enter your email address and API key." }
        fun hidden(value: String) = value.any { it.isWhitespace() || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        require(!hidden(cleanEmail)) { "The email contains a space or an invisible character. Please re-enter it." }
        require(!hidden(cleanKey)) { "The API key contains a space, line break or invisible character. Please paste the complete key again." }
        return Credentials(normalizeSite(site), cleanEmail, cleanKey)
    }
    fun normalizeSite(input: String): String {
        val text = input.trim().let { if ("://" in it) it else "https://$it" }
        val uri = try { URI(text) } catch (_: Exception) { throw IllegalArgumentException("Enter a valid TestRail site address.") }
        val host = uri.host?.lowercase().orEmpty()
        require(uri.scheme.equals("https", true) && uri.userInfo == null && uri.port in listOf(-1, 443)) {
            "Use your HTTPS TestRail address, without a username or port."
        }
        require(host.endsWith(".testrail.com") || host.endsWith(".testrail.io")) {
            "Enter your workspace address, such as company.testrail.com."
        }
        require(uri.rawPath.orEmpty() in listOf("", "/", "/index.php")) {
            "Enter the site address only, such as company.testrail.com."
        }
        return "https://$host"
    }

    fun validateEndpoint(endpoint: String) {
        val path = endpoint.substringBefore('&')
        require(Regex("get_(projects|statuses|case_fields|result_fields|case_types|priorities|users|(?:sections|run|runs|plans|plan|suites|cases|case|tests|results|users)/[1-9][0-9]*)").matches(path)) { "Unsupported read operation." }
        val filters = endpoint.split('&').drop(1)
        require(filters.map { it.substringBefore('=') }.distinct().size == filters.size)
        filters.forEach { filter ->
            val allowed = when {
                path.startsWith("get_cases/") -> Regex("(?:suite_id=[1-9][0-9]*|(?:updated_after|created_after)=[0-9]{1,10})")
                path.startsWith("get_sections/") -> Regex("suite_id=[1-9][0-9]*")
                else -> Regex("(?!)")
            }
            require(allowed.matches(filter)) { "Unsupported read filter." }
        }
    }

    fun validateWriteEndpoint(endpoint: String) {
        require(Regex("(?:add_result|update_case|update_run)/[1-9][0-9]*").matches(endpoint)) { "Unsupported save operation." }
    }

    fun parsePage(body: String, collection: String): RailPage {
        return when (val value = JSONTokener(body).nextValue()) {
            is JSONArray -> RailPage(value.items())
            is JSONObject -> {
                val items = value.getJSONArray(collection).items()
                val next = value.optJSONObject("_links")?.text("next").orEmpty()
                val offset = value.optInt("offset", 0)
                val nextOffset = if (next.isNotBlank()) {
                    val parsed = Regex("(?:[?&])offset=(\\d+)").find(next)?.groupValues?.get(1)?.toIntOrNull()
                    require(parsed != null && parsed > offset) { "TestRail returned an invalid page link." }
                    parsed
                } else null
                RailPage(items, nextOffset)
            }
            else -> error("Unexpected response from TestRail.")
        }
    }

    fun errorMessage(code: Int, retryAfter: String?): String = when (code) {
        401 -> "Authentication was rejected (HTTP 401). The API key, account or access policy may be involved. Copy connection details below to diagnose it."
        403 -> "Access denied. Ask your administrator to check API access and project permissions."
        404 -> "This item is unavailable. It may have been removed or your access changed."
        429 -> "TestRail is busy. Try again after ${retryAfter?.toIntOrNull()?.coerceIn(1, 86400) ?: 60} seconds."
        in 300..399 -> "The site redirected this request. Check your workspace URL and API access."
        in 500..599 -> "TestRail is temporarily unavailable. Please try again."
        else -> "TestRail could not load this request (HTTP $code)."
    }
}

class RailApiException(val endpoint: String, val status: Int, val category: String, val responseType: String, retryAfter: String?) :
    IllegalStateException(ApiRules.errorMessage(status, retryAfter)) {
    fun safeDetails(site: String, appVersion: String, androidApi: Int): String =
        "Rail Viewer $appVersion\nAndroid API: $androidApi\nWorkspace: ${URI(ApiRules.normalizeSite(site)).host}\n" +
            "Endpoint: ${endpoint.substringBefore('&')}\nHTTP: $status\nCategory: $category\nResponse: $responseType\nClient: OkHttp 4.12.0\n" +
            "Authentication: Basic header set before sending\nCredentials and response body omitted."
}

object ApiFailure {
    fun from(endpoint: String, status: Int, contentType: String?, body: String, retryAfter: String?): RailApiException {
        val type = when {
            contentType?.contains("application/json", true) == true -> "JSON"
            contentType?.contains("text/html", true) == true -> "HTML"
            else -> "Other"
        }
        val error = if (type == "JSON") runCatching { JSONObject(body).text("error") }.getOrDefault("") else ""
        val category = when {
            Regex("API.*(?:disabled|not enabled)", RegexOption.IGNORE_CASE).containsMatchIn(error) -> "API_DISABLED"
            error.contains("session authentication is disabled", true) -> "SESSION_AUTH_DISABLED"
            Regex("IP address|IP restriction|IP allowlist|IP whitelist", RegexOption.IGNORE_CASE).containsMatchIn(error) -> "IP_POLICY_REJECTION"
            status == 401 && error.contains("authentication failed", true) -> "API_AUTH_REJECTED"
            status == 401 && type == "HTML" -> "NON_API_AUTH_RESPONSE"
            else -> "HTTP_$status"
        }
        return RailApiException(endpoint, status, category, type, retryAfter)
    }
}

interface RailSource {
    suspend fun page(endpoint: String, collection: String, offset: Int = 0): RailPage
    suspend fun detail(endpoint: String): JSONObject
    suspend fun write(endpoint: String, payload: JSONObject): JSONObject = error("Saving is unavailable for this source.")
}

class RailApi(
    credentials: Credentials,
    private val client: OkHttpClient = defaultClient
) : RailSource {
    private val credentials = ApiRules.credentials(credentials.site, credentials.email, credentials.key)
    private val site = ApiRules.normalizeSite(credentials.site)
    companion object {
        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
            .cookieJar(CookieJar.NO_COOKIES).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).build()
    }
    // Pages can hold megabytes of steps, so parsing stays off the caller's (main) thread too.
    override suspend fun page(endpoint: String, collection: String, offset: Int): RailPage =
        request(endpoint, offset).let { withContext(Dispatchers.Default) { ApiRules.parsePage(it, collection) } }
    override suspend fun detail(endpoint: String): JSONObject =
        request(endpoint, null).let { withContext(Dispatchers.Default) { JSONObject(it) } }

    override suspend fun write(endpoint: String, payload: JSONObject): JSONObject = JSONObject(request(endpoint, null, payload))

    private suspend fun request(endpoint: String, offset: Int?, payload: JSONObject? = null): String = withContext(Dispatchers.IO) {
        if (payload == null) ApiRules.validateEndpoint(endpoint) else ApiRules.validateWriteEndpoint(endpoint)
        require(offset == null || offset >= 0)
        val suffix = if (offset == null) "" else "&limit=250&offset=$offset"
        val request = Request.Builder().url("$site/index.php?/api/v2/$endpoint$suffix")
            .apply { if (payload == null) get() else post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())) }
            .header("Accept", "application/json").header("Content-Type", "application/json")
            .header("User-Agent", "RailViewer/${BuildConfig.VERSION_NAME}")
            .header("Authorization", okhttp3.Credentials.basic(credentials.email, credentials.key, Charsets.UTF_8)).build()
        client.newCall(request).execute().use { response ->
            if (response.code != 200) {
                val errorBody = runCatching { response.peekBody(8192).string() }.getOrDefault("")
                throw ApiFailure.from(endpoint, response.code, response.header("Content-Type"), errorBody, response.header("Retry-After"))
            }
            // No logging or persistent cache. Error reports contain predefined categories only.
            val bytes = requireNotNull(response.body) { "The server returned an empty response." }.byteStream().use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count == -1) break
                    require(output.size() + count <= 8 * 1024 * 1024) { "This response is too large to display." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val body = String(bytes, Charsets.UTF_8)
            require(body.trimStart().let { it.startsWith("{") || it.startsWith("[") }) {
                "The site did not return API data. Ask your administrator to enable API access."
            }
            body
        }
    }
}
