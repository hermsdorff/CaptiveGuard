package com.captiveguard.vpn

import com.captiveguard.vpn.appguard.PlayStoreRatingParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayStoreRatingParserTest {

    @Test
    fun parsesJsonLdContentRatingBeforeSimilarApps() {
        val html = """
            <html>
              <head>
                <script type="application/ld+json" nonce="abc">
                  {"@context":"https://schema.org","@type":"SoftwareApplication","name":"SafeApp","contentRating":"Classificação 12 anos"}
                </script>
              </head>
              <body>
                <div>Similar apps: Classificação 18 anos PEGI 18 Rated for 18+</div>
              </body>
            </html>
        """.trimIndent()

        val rating = PlayStoreRatingParser.parseContentRatingFromHtml(html)
        assertEquals("Classificação 12 anos", rating)
        assertFalse(PlayStoreRatingParser.isAdult18Plus(rating))
    }

    @Test
    fun parsesFallbackItempropWhenJsonLdMissing() {
        val html = """
            <div class="g1rdde">
              <span itemprop="contentRating"><span>Classificação 18 anos</span></span>
            </div>
        """.trimIndent()

        val rating = PlayStoreRatingParser.parseContentRatingFromHtml(html)
        assertEquals("Classificação 18 anos", rating)
        assertTrue(PlayStoreRatingParser.isAdult18Plus(rating))
    }

    @Test
    fun identifiesAllCommon18PlusLabelsAcrossRegions() {
        val adultRatings = listOf(
            "Classificação 18 anos",
            "Não recomendado para menores de 18 anos",
            "PEGI 18",
            "Rated for 18+",
            "Adults only 18+",
            "Adults Only",
            "USK: Ages 18+",
            "USK ab 18 Jahren",
            "18+"
        )
        adultRatings.forEach { rating ->
            assertTrue("Expected adult 18+ for '$rating'", PlayStoreRatingParser.isAdult18Plus(rating))
        }
    }

    @Test
    fun rejectsNonAdultRatings() {
        val safeRatings = listOf(
            "Livre",
            "Everyone",
            "Everyone 10+",
            "Teen",
            "Classificação 10 anos",
            "Classificação 12 anos",
            "Classificação 14 anos",
            "Classificação 16 anos",
            "PEGI 3",
            "PEGI 7",
            "PEGI 12",
            "PEGI 16",
            "12+",
            "16+"
        )
        safeRatings.forEach { rating ->
            assertFalse("Expected safe for '$rating'", PlayStoreRatingParser.isAdult18Plus(rating))
        }
    }

    @Test
    fun mature17PlusRespectsToggle() {
        assertFalse(PlayStoreRatingParser.isAdult18Plus("Mature 17+", blockMature17Plus = false))
        assertTrue(PlayStoreRatingParser.isAdult18Plus("Mature 17+", blockMature17Plus = true))
    }

    @Test
    fun emptyHtmlReturnsNull() {
        assertNull(PlayStoreRatingParser.parseContentRatingFromHtml(""))
        assertFalse(PlayStoreRatingParser.isAdult18Plus(null))
    }
}
