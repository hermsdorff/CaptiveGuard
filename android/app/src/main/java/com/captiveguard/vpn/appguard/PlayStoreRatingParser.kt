package com.captiveguard.vpn.appguard

import org.json.JSONArray
import org.json.JSONObject

data class PlayStoreAppMetadata(
    val contentRating: String,
    val applicationCategory: String = "",
    val contentDescriptors: String = ""
)

/**
 * Pure-Kotlin parser for Google Play Store HTML pages.
 *
 * Strategy:
 * 1. Primary: `<script type="application/ld+json">` block containing `SoftwareApplication.contentRating`
 *    and `applicationCategory`. This is authoritative for the app itself and avoids false positives
 *    from "Similar apps" sections.
 * 2. Fallback for `contentRating`: first `<span itemprop="contentRating">...</span>` element.
 * 3. Content descriptors: extracted ONLY from `AF_initDataCallback({key: 'ds:5', ...})` element `[2]`
 *    of the matching rating tuple (never from `ds:8` "Similar apps" or element `[6]` statutory boilerplate).
 */
object PlayStoreRatingParser {

    private val JSON_LD_REGEX = Regex(
        """<script[^>]*type=["']application/ld\+json["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val ITEMPROP_REGEX = Regex(
        """<span[^>]*itemprop=["']contentRating["'][^>]*>(?:<[^>]+>)*([^<]+)""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val DS5_BLOCK_REGEX = Regex(
        """AF_initDataCallback\s*\(\s*\{\s*key\s*:\s*['"]ds:5['"].*?</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private const val MAX_RATING_TUPLE_SCAN_CHARS = 4096

    val ALWAYS_BLOCK_18_PLUS_CATEGORIES: Set<String> = setOf(
        "DATING",
        "SOCIAL"
    )

    val EXEMPT_CATEGORIES: Set<String> = setOf(
        "SHOPPING",
        "FINANCE",
        "BUSINESS",
        "FOOD_AND_DRINK",
        "MAPS_AND_NAVIGATION",
        "TRAVEL_AND_LOCAL",
        "AUTO_AND_VEHICLES",
        "HOUSE_AND_HOME",
        "MEDICAL",
        "WEATHER",
        "PRODUCTIVITY",
        "EDUCATION",
        "TOOLS",
        "HEALTH_AND_FITNESS",
        "PARENTING",
        "LIBRARIES_AND_DEMO",
        "EVENTS",
        "BEAUTY",
        "SPORTS",
        "GAME_CASINO"
    )

    private val ADULT_18_PATTERNS = listOf(
        Regex("""\b18\s*\+"""),
        Regex("""\b18\s+anos\b"""),
        Regex("""\bmenores\s+de\s+18\b"""),
        Regex("""\bmaiores\s+de\s+18\b"""),
        Regex("""\bclassifica[cç][aã]o\s+18\b"""),
        Regex("""\bpegi\s*18\b"""),
        Regex("""\busk\s*:?\s*(ages?\s*)?18\b"""),
        Regex("""\bab\s+18\b"""),
        Regex("""\badults?\s+only\b"""),
        Regex("""\b18\s+and\s+over\b"""),
        Regex("""\b18\s+years?\b""")
    )

    private val SEXUAL_OR_EROTIC_DESCRIPTOR_PATTERNS = listOf(
        Regex("""conte[uú]do\s+sexual"""),
        Regex("""sexo\s+expl[ií]cito"""),
        Regex("""rela[cç][oõ]es\s+sexuais"""),
        Regex("""insinua[cç][aã]o\s+sexual"""),
        Regex("""temas?\s+sexuais?"""),
        Regex("""\bnudez\b"""),
        Regex("""\ber[oó]tic[oa]s?\b"""),
        Regex("""\bpornograf"""),
        Regex("""\bsexual\s+content\b"""),
        Regex("""\bstrong\s+sexual\b"""),
        Regex("""\bexplicit\s+sex"""),
        Regex("""\bsexual\s+themes?\b"""),
        Regex("""\bsexual\s+innuendo\b"""),
        Regex("""\bnudity\b"""),
        Regex("""\bsex\b"""),
        Regex("""\bporn"""),
        Regex("""\berotic""")
    )

    private val MATURE_17_PATTERN = Regex("""\bmature\s*17\+?""")

    fun parseMetadataFromHtml(html: String): PlayStoreAppMetadata? {
        if (html.isBlank()) return null

        var contentRating: String? = null
        var applicationCategory = ""

        // 1. Primary: structured JSON-LD metadata
        for (match in JSON_LD_REGEX.findAll(html)) {
            val rawJson = match.groupValues.getOrNull(1)?.trim() ?: continue
            val parsed = runCatching {
                val obj = JSONObject(rawJson)
                val type = obj.optString("@type", "")
                if (type.equals("SoftwareApplication", ignoreCase = true) || type.isEmpty()) {
                    val cr = if (!obj.isNull("contentRating")) obj.optString("contentRating", "").trim() else ""
                    val cat = if (!obj.isNull("applicationCategory")) obj.optString("applicationCategory", "").trim() else ""
                    cr to cat
                } else {
                    null
                }
            }.getOrNull() ?: continue

            if (parsed.second.isNotEmpty() && applicationCategory.isEmpty()) {
                applicationCategory = parsed.second
            }
            if (parsed.first.isNotEmpty()) {
                contentRating = parsed.first
                break
            }
        }

        // 2. Fallback: first itemprop="contentRating" span
        if (contentRating.isNullOrBlank()) {
            val itemPropMatch = ITEMPROP_REGEX.find(html)
            val rawText = itemPropMatch?.groupValues?.getOrNull(1)
            if (!rawText.isNullOrBlank()) {
                contentRating = rawText.trim()
            }
        }

        val finalRating = contentRating?.let { decodeBasicEntities(it).trim() }.orEmpty()
        if (finalRating.isEmpty()) return null

        val finalCategory = decodeBasicEntities(applicationCategory).trim()
        val descriptors = parseContentDescriptorsFromDs5(html, finalRating)

        return PlayStoreAppMetadata(
            contentRating = finalRating,
            applicationCategory = finalCategory,
            contentDescriptors = descriptors
        )
    }

    fun parseContentRatingFromHtml(html: String): String? {
        return parseMetadataFromHtml(html)?.contentRating
    }

    fun isAdult18Plus(contentRating: String?, blockMature17Plus: Boolean = false): Boolean {
        if (contentRating.isNullOrBlank()) return false
        val normalized = contentRating
            .lowercase()
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (ADULT_18_PATTERNS.any { it.containsMatchIn(normalized) }) {
            return true
        }
        if (blockMature17Plus && MATURE_17_PATTERN.containsMatchIn(normalized)) {
            return true
        }
        return false
    }

    fun hasSexualOrEroticDescriptor(contentDescriptors: String?): Boolean {
        if (contentDescriptors.isNullOrBlank()) return false
        val normalized = contentDescriptors
            .lowercase()
            .replace(Regex("""\s+"""), " ")
            .trim()
        return SEXUAL_OR_EROTIC_DESCRIPTOR_PATTERNS.any { it.containsMatchIn(normalized) }
    }

    fun shouldBlockApp(
        metadata: PlayStoreAppMetadata?,
        blockMature17Plus: Boolean = false
    ): Boolean {
        if (metadata == null) return false
        if (!isAdult18Plus(metadata.contentRating, blockMature17Plus)) return false

        val category = metadata.applicationCategory.trim().uppercase()
        if (category in EXEMPT_CATEGORIES) return false
        if (category in ALWAYS_BLOCK_18_PLUS_CATEGORIES) return true
        return hasSexualOrEroticDescriptor(metadata.contentDescriptors)
    }

    fun needsSecondaryInternationalCheck(
        metadata: PlayStoreAppMetadata?,
        country: String,
        blockMature17Plus: Boolean = false
    ): Boolean {
        if (metadata == null) return false
        if (country.trim().equals("GB", ignoreCase = true)) return false
        if (isAdult18Plus(metadata.contentRating, blockMature17Plus)) return false
        val category = metadata.applicationCategory.trim().uppercase()
        if (category in EXEMPT_CATEGORIES) return false
        return hasSexualOrEroticDescriptor(metadata.contentDescriptors)
    }

    private fun parseContentDescriptorsFromDs5(html: String, contentRating: String): String {
        val ds5Match = DS5_BLOCK_REGEX.find(html) ?: return ""
        val ds5 = ds5Match.value
        val needle = "[${JSONObject.quote(contentRating)},"
        val startIdx = ds5.indexOf(needle)
        if (startIdx == -1) return ""

        val slice = extractBalancedJsonArray(ds5, startIdx) ?: return ""
        val rawDescriptors = runCatching {
            val arr = JSONArray(slice)
            val descArr = arr.optJSONArray(2)
            if (descArr != null && descArr.length() > 1 && !descArr.isNull(1)) {
                descArr.optString(1, "").trim()
            } else {
                ""
            }
        }.getOrDefault("")

        return if (rawDescriptors.isNotEmpty()) decodeBasicEntities(rawDescriptors).trim() else ""
    }

    private fun extractBalancedJsonArray(input: String, startIdx: Int): String? {
        val limit = minOf(input.length, startIdx + MAX_RATING_TUPLE_SCAN_CHARS)
        var depth = 0
        var inString = false
        var escaped = false

        for (i in startIdx until limit) {
            val ch = input[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '[' -> depth += 1
                    ']' -> {
                        depth -= 1
                        if (depth == 0) {
                            return input.substring(startIdx, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun decodeBasicEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
    }
}
