package com.captiveguard.vpn.cloud

import org.json.JSONObject
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Parses local cloud-sync pairing payloads pasted by an administrator:
 * - URI: `captiveguard://pair?url=https%3A%2F%2F...&token=...&cert=...&email=...`
 * - JSON: `{"url": "...", "token": "...", "cert_sha256": "...", "email": "..."}`
 *   (also accepting `cloud_config_url`, `cloud_api_token`, `cloud_cert_sha256`, `cloud_account_email`).
 */
object CloudPairingParser {
    private const val URI_PREFIX = "captiveguard://pair"

    fun parse(raw: String): Result<CloudEndpointConfig> = runCatching {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "Pairing payload is empty" }

        val config = if (trimmed.startsWith(URI_PREFIX, ignoreCase = true)) {
            parseUri(trimmed)
        } else if (trimmed.startsWith("{")) {
            parseJson(trimmed)
        } else {
            throw IllegalArgumentException("Expected captiveguard://pair?... URI or JSON object")
        }

        validate(config)
    }

    fun validate(config: CloudEndpointConfig): CloudEndpointConfig {
        val url = config.url.trim()
        val token = config.apiToken.trim()
        require(url.startsWith("https://", ignoreCase = true)) {
            "Config server URL must use https://"
        }
        require(token.isNotEmpty()) {
            "Cloud API token cannot be empty"
        }
        return CloudEndpointConfig(
            url = url,
            apiToken = token,
            certSha256 = config.certSha256.trim(),
            accountEmailOverride = config.accountEmailOverride.trim().lowercase()
        )
    }

    private fun parseUri(uri: String): CloudEndpointConfig {
        val qIdx = uri.indexOf('?')
        require(qIdx >= 0 && qIdx + 1 < uri.length) {
            "Pairing URI is missing query parameters"
        }
        val query = uri.substring(qIdx + 1).substringBefore('#')
        val params = mutableMapOf<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val eqIdx = pair.indexOf('=')
            val keyRaw = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            val valRaw = if (eqIdx >= 0) pair.substring(eqIdx + 1) else ""
            val key = decodeQueryComponent(keyRaw).trim().lowercase()
            val value = decodeQueryComponent(valRaw).trim()
            if (key.isNotEmpty()) {
                params[key] = value
            }
        }
        return CloudEndpointConfig(
            url = firstNonBlank(params["url"], params["cloud_config_url"]),
            apiToken = firstNonBlank(params["token"], params["cloud_api_token"], params["api_token"]),
            certSha256 = firstNonBlank(params["cert"], params["cert_sha256"], params["cloud_cert_sha256"]),
            accountEmailOverride = firstNonBlank(params["email"], params["account_email"], params["cloud_account_email"])
        )
    }

    private fun parseJson(rawJson: String): CloudEndpointConfig {
        val obj = JSONObject(rawJson)
        return CloudEndpointConfig(
            url = firstNonBlank(
                obj.optString("url", ""),
                obj.optString("cloud_config_url", "")
            ),
            apiToken = firstNonBlank(
                obj.optString("token", ""),
                obj.optString("cloud_api_token", ""),
                obj.optString("api_token", "")
            ),
            certSha256 = firstNonBlank(
                obj.optString("cert_sha256", ""),
                obj.optString("cert", ""),
                obj.optString("cloud_cert_sha256", "")
            ),
            accountEmailOverride = firstNonBlank(
                obj.optString("email", ""),
                obj.optString("account_email", ""),
                obj.optString("cloud_account_email", "")
            )
        )
    }

    private fun firstNonBlank(vararg values: String?): String {
        return values.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
    }

    private fun decodeQueryComponent(value: String): String {
        return URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    }
}
