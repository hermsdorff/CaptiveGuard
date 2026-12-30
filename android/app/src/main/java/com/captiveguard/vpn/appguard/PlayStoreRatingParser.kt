package com.captiveguard.vpn.appguard

import org.json.JSONObject

/**
 * Pure-Kotlin parser for Google Play Store HTML pages.
 *
 * Strategy:
 * 1. Primary: `<script type="application/ld+json">` block containing `SoftwareApplication.contentRating`.
 *    This is authoritative for the app itself and avoids false positives from "Similar apps" sections.
 * 2. Fallback: first `<span itemprop="contentRating">...</span>` element.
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

    private val MATURE_17_PATTERN = Regex("""\bmature\s*17\+?""")

    fun parseContentRatingFromHtml(html: String): String? {
        if (html.isBlank()) return null

        // 1. Primary: structured JSON-LD metadata
        for (match in JSON_LD_REGEX.findAll(html)) {
            val rawJson = match.groupValues.getOrNull(1)?.trim() ?: continue
            val rating = runCatching {
                val obj = JSONObject(rawJson)
                val type = obj.optString("@type", "")
                val contentRating = obj.optString("contentRating", "").trim()
                if (contentRating.isNotEmpty() &&
                    (type.equals("SoftwareApplication", ignoreCase = true) || type.isEmpty())
                ) {
                    contentRating
                } else {
                    null
                }
            }.getOrNull()
            if (!rating.isNullOrBlank()) {
                return decodeBasicEntities(rating).trim()
            }
        }

        // 2. Fallback: first itemprop="contentRating" span
        val itemPropMatch = ITEMPROP_REGEX.find(html)
        val rawText = itemPropMatch?.groupValues?.getOrNull(1)
        if (!rawText.isNullOrBlank()) {
            val decoded = decodeBasicEntities(rawText).trim()
            if (decoded.isNotEmpty()) return decoded
        }

        return null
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
