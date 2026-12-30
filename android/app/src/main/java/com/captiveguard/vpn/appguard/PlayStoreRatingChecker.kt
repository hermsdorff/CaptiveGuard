package com.captiveguard.vpn.appguard

import com.captiveguard.vpn.data.RatingStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class RatingLookupResult(
    val packageName: String,
    val contentRating: String,
    val isAdult18Plus: Boolean,
    val status: RatingStatus,
    val errorMessage: String = ""
)

interface PlayStoreRatingLookup {
    suspend fun lookup(
        packageName: String,
        language: String,
        country: String,
        blockMature17Plus: Boolean
    ): RatingLookupResult
}

class PlayStoreRatingChecker(
    private val client: OkHttpClient = defaultClient()
) : PlayStoreRatingLookup {

    private val concurrencySemaphore = Semaphore(MAX_CONCURRENT_REQUESTS)
    private val lastRequestTimeMs = AtomicLong(0L)

    override suspend fun lookup(
        packageName: String,
        language: String,
        country: String,
        blockMature17Plus: Boolean
    ): RatingLookupResult = withContext(Dispatchers.IO) {
        concurrencySemaphore.withPermit {
            // Pace requests slightly to minimize Play Store HTTP 429 rate-limiting.
            val now = System.currentTimeMillis()
            val prev = lastRequestTimeMs.get()
            val elapsed = now - prev
            if (elapsed in 0 until MIN_SPACING_MS) {
                delay(MIN_SPACING_MS - elapsed)
            }
            lastRequestTimeMs.set(System.currentTimeMillis())

            val encodedPkg = URLEncoder.encode(packageName, "UTF-8")
            val encodedHl = URLEncoder.encode(language.ifBlank { "pt_BR" }, "UTF-8")
            val encodedGl = URLEncoder.encode(country.ifBlank { "BR" }, "UTF-8")
            val url = "https://play.google.com/store/apps/details?id=$encodedPkg&hl=$encodedHl&gl=$encodedGl"

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "$language,en;q=0.8")
                .get()
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    when {
                        response.code == 404 -> {
                            return@withPermit RatingLookupResult(
                                packageName = packageName,
                                contentRating = "",
                                isAdult18Plus = false,
                                status = RatingStatus.NOT_ON_PLAY_STORE
                            )
                        }
                        !response.isSuccessful -> {
                            return@withPermit RatingLookupResult(
                                packageName = packageName,
                                contentRating = "",
                                isAdult18Plus = false,
                                status = RatingStatus.ERROR,
                                errorMessage = "HTTP ${response.code}"
                            )
                        }
                        else -> {
                            val html = response.body?.string().orEmpty()
                            val rating = PlayStoreRatingParser.parseContentRatingFromHtml(html)
                            if (rating == null) {
                                return@withPermit RatingLookupResult(
                                    packageName = packageName,
                                    contentRating = "",
                                    isAdult18Plus = false,
                                    status = RatingStatus.ERROR,
                                    errorMessage = "Rating metadata not found"
                                )
                            }
                            val adult = PlayStoreRatingParser.isAdult18Plus(rating, blockMature17Plus)
                            return@withPermit RatingLookupResult(
                                packageName = packageName,
                                contentRating = rating,
                                isAdult18Plus = adult,
                                status = if (adult) RatingStatus.ADULT_18_PLUS else RatingStatus.SAFE
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                RatingLookupResult(
                    packageName = packageName,
                    contentRating = "",
                    isAdult18Plus = false,
                    status = RatingStatus.ERROR,
                    errorMessage = e.message ?: e.javaClass.simpleName
                )
            }
        }
    }

    companion object {
        private const val MAX_CONCURRENT_REQUESTS = 2
        private const val MIN_SPACING_MS = 250L
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        fun defaultClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }
    }
}
