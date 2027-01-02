package com.captiveguard.vpn.cloud

import android.net.Network
import com.captiveguard.vpn.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class CloudEndpointConfig(
    val url: String = "",
    val apiToken: String = "",
    val certSha256: String = "",
    val accountEmailOverride: String = ""
) {
    val isConfigured: Boolean
        get() = url.isNotBlank()

    val hasToken: Boolean
        get() = apiToken.isNotBlank()
}

sealed class CloudSyncResult {
    data class Updated(val payload: CloudPolicyPayload, val etag: String?) : CloudSyncResult()
    data object NotModified : CloudSyncResult()
    data class NotFound(val accountEmail: String) : CloudSyncResult()
    data object NotConfigured : CloudSyncResult()
    data object NoAccount : CloudSyncResult()
    data class Failure(val reason: String) : CloudSyncResult()
}

class CloudConfigSyncClient(
    private val settingsRepository: SettingsRepository
) {
    fun isConfigured(): Boolean = settingsRepository.getCloudEndpointConfig().isConfigured

    suspend fun fetch(
        accountEmail: String,
        physicalNetwork: Network?,
        lastEtag: String?,
        preferVpnTunnel: Boolean = false
    ): CloudSyncResult = withContext(Dispatchers.IO) {
        val cfg = settingsRepository.getCloudEndpointConfig()
        if (!cfg.isConfigured) return@withContext CloudSyncResult.NotConfigured

        val cleanEmail = accountEmail.trim().lowercase()
        if (cleanEmail.isEmpty()) return@withContext CloudSyncResult.NoAccount

        val targetUrl = buildRequestUrl(cfg.url, cleanEmail)

        // When WireGuard is UP, route through the default VPN network first so internal
        // wg0-only endpoints (e.g. https://10.10.10.1:8443) work securely with WAN closed.
        // Fall back to physicalNetwork if the VPN attempt fails (e.g. LAN-only endpoint).
        if (preferVpnTunnel) {
            val vpnAttempt = executeFetch(targetUrl, cleanEmail, cfg, null, lastEtag)
            if (vpnAttempt !is CloudSyncResult.Failure || physicalNetwork == null) {
                return@withContext vpnAttempt
            }
            return@withContext executeFetch(targetUrl, cleanEmail, cfg, physicalNetwork, lastEtag)
        }

        executeFetch(targetUrl, cleanEmail, cfg, physicalNetwork, lastEtag)
    }

    private fun executeFetch(
        targetUrl: String,
        cleanEmail: String,
        cfg: CloudEndpointConfig,
        boundNetwork: Network?,
        lastEtag: String?
    ): CloudSyncResult {
        val client = buildClient(boundNetwork, cfg.certSha256)

        val requestBuilder = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .header("X-CaptiveGuard-Account", cleanEmail)
            .get()

        if (cfg.apiToken.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${cfg.apiToken.trim()}")
        }
        if (!lastEtag.isNullOrBlank()) {
            requestBuilder.header("If-None-Match", lastEtag)
        }

        return try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                when (response.code) {
                    304 -> CloudSyncResult.NotModified
                    404 -> CloudSyncResult.NotFound(cleanEmail)
                    200 -> {
                        val body = response.body?.string().orEmpty()
                        val parsed = CloudConfigParser.parse(body)
                        parsed.fold(
                            onSuccess = { payload ->
                                CloudSyncResult.Updated(payload, response.header("ETag"))
                            },
                            onFailure = { err ->
                                CloudSyncResult.Failure("Invalid JSON: ${err.message}")
                            }
                        )
                    }
                    else -> CloudSyncResult.Failure("HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            CloudSyncResult.Failure(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun buildClient(physicalNetwork: Network?, certSha256: String): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)

        if (physicalNetwork != null) {
            builder.socketFactory(physicalNetwork.socketFactory)
            builder.dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return physicalNetwork.getAllByName(hostname).toList()
                }
            })
        }

        val normalizedPin = normalizeFingerprint(certSha256)
        if (normalizedPin.isNotEmpty()) {
            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    val leaf = chain?.firstOrNull()
                        ?: throw CertificateException("Empty certificate chain")
                    val digest = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                    val hex = digest.joinToString("") { "%02x".format(it) }
                    if (!hex.equals(normalizedPin, ignoreCase = true)) {
                        throw CertificateException("OpenWrt TLS cert SHA-256 mismatch")
                    }
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustManager)
            builder.hostnameVerifier { _, _ -> true }
        }

        return builder.build()
    }

    companion object {
        fun normalizeFingerprint(raw: String): String {
            return raw.replace(":", "").replace(" ", "").trim().lowercase()
        }

        fun buildRequestUrl(baseUrl: String, accountEmail: String): String {
            val cleanBase = baseUrl.trim()
            val encodedEmail = URLEncoder.encode(accountEmail.trim().lowercase(), "UTF-8")
            return if (cleanBase.contains("{email}")) {
                cleanBase.replace("{email}", encodedEmail)
            } else {
                val sep = if (cleanBase.contains("?")) "&" else "?"
                "${cleanBase}${sep}email=${encodedEmail}"
            }
        }
    }
}
