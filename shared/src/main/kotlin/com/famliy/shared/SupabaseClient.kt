package com.famliy.shared

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The server answered, but refused the request. [code] is a stable identifier, not display text. */
class ApiException(val code: String, val status: Int) : IOException("$code ($status)")

data class HttpResponse(val status: Int, val body: String)

fun interface HttpTransport {
    @Throws(IOException::class)
    fun post(url: String, headers: Map<String, String>, body: String): HttpResponse
}

class UrlConnectionTransport(private val timeoutMs: Int = 15_000) : HttpTransport {
    override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.doOutput = true
            headers.forEach(connection::setRequestProperty)
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            return HttpResponse(status, stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Minimal client for the two Supabase endpoints Famliy uses: database functions and
 * password sign-in. All calls block, so call them from a background thread.
 */
class SupabaseClient(
    baseUrl: String,
    private val publishableKey: String,
    private val transport: HttpTransport = UrlConnectionTransport(),
) {
    private val base = baseUrl.trimEnd('/')

    /** False until the build is given a project URL and key; see backend/README.md. */
    val isConfigured: Boolean get() = base.startsWith("https://") && publishableKey.isNotBlank()

    fun rpc(function: String, arguments: JsonObject, accessToken: String? = null): JsonElement =
        post("/rest/v1/rpc/$function", arguments, accessToken)

    fun auth(path: String, body: JsonObject): JsonObject =
        post("/auth/v1/$path", body, null) as? JsonObject ?: throw ApiException("unexpected_response", 200)

    private fun post(path: String, body: JsonObject, accessToken: String?): JsonElement {
        if (!isConfigured) throw ApiException("server_not_configured", 0)
        val headers = buildMap {
            put("Content-Type", "application/json")
            put("Accept", "application/json")
            // A publishable key is not a JWT: it belongs in this header only.
            put("apikey", publishableKey)
            if (accessToken != null) put("Authorization", "Bearer $accessToken")
        }
        val response = transport.post(base + path, headers, body.toString())
        val json = try {
            if (response.body.isBlank()) JsonNull else Json.parseToJsonElement(response.body)
        } catch (_: IllegalArgumentException) {
            // For example a captive portal answering with an HTML page.
            throw ApiException("unexpected_response", response.status)
        }
        if (response.status !in 200..299) throw ApiException(errorCode(json), response.status)
        return json
    }

    private fun errorCode(json: JsonElement): String {
        val fields = json as? JsonObject ?: return "server_error"
        return listOf("error_code", "message", "msg", "error")
            .firstNotNullOfOrNull { (fields[it] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            ?: "server_error"
    }
}
