package com.captiveguard.vpn

import com.captiveguard.vpn.appguard.PlayStoreAppMetadata
import com.captiveguard.vpn.appguard.PlayStoreRatingParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        assertNull(PlayStoreRatingParser.parseMetadataFromHtml(""))
        assertFalse(PlayStoreRatingParser.isAdult18Plus(null))
        assertFalse(PlayStoreRatingParser.shouldBlockApp(null))
    }

    @Test
    fun parsesMetadataWithCategoryAndDs5Descriptors() {
        val html = """
            <html>
              <head>
                <script type="application/ld+json">
                  {"@context":"https://schema.org","@type":"SoftwareApplication","name":"Tinder","applicationCategory":"DATING","contentRating":"Classificação 18 anos"}
                </script>
              </head>
              <body>
                <script>
                  AF_initDataCallback({key: 'ds:5', hash: '1', data:[[["Classificação 18 anos",[null,null,[512,512],[null,null,"https://example.com/18.png"]],[null,"Conteúdo Sexual, Linguagem Imprópria"],[null,"Usuários Interagem, Compras no Aplicativo"],[null,"Saiba mais"],1,null]]], sideChannel: {}});
                </script>
              </body>
            </html>
        """.trimIndent()

        val metadata = PlayStoreRatingParser.parseMetadataFromHtml(html)
        assertNotNull(metadata)
        assertEquals("Classificação 18 anos", metadata!!.contentRating)
        assertEquals("DATING", metadata.applicationCategory)
        assertEquals("Conteúdo Sexual, Linguagem Imprópria", metadata.contentDescriptors)
        assertTrue(PlayStoreRatingParser.shouldBlockApp(metadata))
    }

    @Test
    fun ignoresDs8SimilarAppsDescriptors() {
        val html = """
            <html>
              <head>
                <script type="application/ld+json">
                  {"@type":"SoftwareApplication","name":"SafeEntertainment","applicationCategory":"ENTERTAINMENT","contentRating":"Classificação 18 anos"}
                </script>
              </head>
              <body>
                <script>
                  AF_initDataCallback({key: 'ds:8', hash: '2', data:[[["Classificação 18 anos",[null,null],[null,"Sexo Explícito, Nudez"],null]]], sideChannel: {}});
                </script>
                <script>
                  AF_initDataCallback({key: 'ds:5', hash: '1', data:[[["Classificação 18 anos",[null,null],null,null,[null,"Saiba mais"],1,null]]], sideChannel: {}});
                </script>
              </body>
            </html>
        """.trimIndent()

        val metadata = PlayStoreRatingParser.parseMetadataFromHtml(html)
        assertNotNull(metadata)
        assertEquals("", metadata!!.contentDescriptors)
        assertFalse(PlayStoreRatingParser.shouldBlockApp(metadata))
    }

    @Test
    fun ignoresClassIndBoilerplateInElement6ForLotteries() {
        val html = """
            <html>
              <head>
                <script type="application/ld+json">
                  {"@type":"SoftwareApplication","name":"Loterias CAIXA","applicationCategory":"FINANCE","contentRating":"Classificação 18 anos"}
                </script>
              </head>
              <body>
                <script>
                  AF_initDataCallback({key: 'ds:5', hash: '1', data:[[["Classificação 18 anos",[null,null,[512,512],[null,null,"https://example.com/18.png"]],null,null,[null,"Saiba mais"],1,[null,"O conteúdo tem alto impacto, podendo incluir sadismo, crueldade e incentivo ou exaltação a drogas e violência, bem como relações sexuais explícitas."]]]], sideChannel: {}});
                </script>
              </body>
            </html>
        """.trimIndent()

        val metadata = PlayStoreRatingParser.parseMetadataFromHtml(html)
        assertNotNull(metadata)
        assertEquals("FINANCE", metadata!!.applicationCategory)
        assertEquals("", metadata.contentDescriptors)
        assertFalse(PlayStoreRatingParser.shouldBlockApp(metadata))
    }

    @Test
    fun shouldBlockAppDifferentiatesEroticFromCommerceFinanceAndNonSexual18Plus() {
        // Exempt categories even with 18+ and sexual descriptors
        assertFalse(
            "Amazon Shopping",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "SHOPPING",
                    contentDescriptors = "Conteúdo Sexual, Drogas Ilícitas, Linguagem Imprópria"
                )
            )
        )
        assertFalse(
            "Mercado Livre",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "SHOPPING",
                    contentDescriptors = "Violência Extrema, Conteúdo Sexual, Drogas Ilícitas"
                )
            )
        )
        assertFalse(
            "Magalu",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "SHOPPING",
                    contentDescriptors = ""
                )
            )
        )
        assertFalse(
            "Loterias CAIXA",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "FINANCE",
                    contentDescriptors = ""
                )
            )
        )
        assertFalse(
            "Banks",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação Livre",
                    applicationCategory = "FINANCE",
                    contentDescriptors = ""
                )
            )
        )

        // Non-sexual 18+ apps and sub-18 apps
        assertFalse(
            "Mortal Kombat (violence only)",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "GAME_ACTION",
                    contentDescriptors = "Violência Extrema, Drogas Lícitas"
                )
            )
        )
        assertFalse(
            "Unlabeled non-sexual 18+ entertainment app",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "ENTERTAINMENT",
                    contentDescriptors = ""
                )
            )
        )
        assertFalse(
            "Netflix 16+",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 16 anos",
                    applicationCategory = "ENTERTAINMENT",
                    contentDescriptors = "Violência, Conteúdo Sexual, Drogas"
                )
            )
        )

        // Blocked dating & sexual/erotic 18+ apps
        assertTrue(
            "Tinder BR",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "DATING",
                    contentDescriptors = "Conteúdo Sexual, Linguagem Imprópria"
                )
            )
        )
        assertFalse(
            "Tinder US (blockMature17Plus=false)",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Mature 17+",
                    applicationCategory = "DATING",
                    contentDescriptors = ""
                ),
                blockMature17Plus = false
            )
        )
        assertTrue(
            "Tinder US (blockMature17Plus=true)",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Mature 17+",
                    applicationCategory = "DATING",
                    contentDescriptors = ""
                ),
                blockMature17Plus = true
            )
        )
        assertTrue(
            "BIGO LIVE (SOCIAL 18+ without sexual descriptor)",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "SOCIAL",
                    contentDescriptors = "Linguagem Imprópria"
                )
            )
        )
        assertFalse(
            "Instagram / Facebook (SOCIAL 16+)",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 16 anos",
                    applicationCategory = "SOCIAL",
                    contentDescriptors = "Violência Extrema, Conteúdo Sexual, Temas Sensíveis, Linguagem Imprópria"
                )
            )
        )
        assertTrue(
            "Grindr",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "SOCIAL",
                    contentDescriptors = "Nudez, Conteúdo Sexual, Linguagem Imprópria"
                )
            )
        )
        assertTrue(
            "Reddit",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "SOCIAL",
                    contentDescriptors = "Violência Extrema, Sexo Explícito, Drogas"
                )
            )
        )
        assertTrue(
            "Telegram",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "COMMUNICATION",
                    contentDescriptors = "Sexo Explícito, Linguagem Imprópria"
                )
            )
        )
        assertTrue(
            "X / Twitter",
            PlayStoreRatingParser.shouldBlockApp(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "NEWS_AND_MAGAZINES",
                    contentDescriptors = "Violência Extrema, Sexo Explícito, Drogas, Linguagem Imprópria"
                )
            )
        )
    }

    @Test
    fun needsSecondaryInternationalCheckTargetsSub18SexualNonExemptApps() {
        val fogoLive = PlayStoreAppMetadata(
            contentRating = "Classificação 14 anos",
            applicationCategory = "SOCIAL",
            contentDescriptors = "Conteúdo Sexual, Linguagem Imprópria"
        )
        val funParty = PlayStoreAppMetadata(
            contentRating = "Classificação 14 anos",
            applicationCategory = "ENTERTAINMENT",
            contentDescriptors = "Conteúdo Sexual, Linguagem Imprópria"
        )
        assertTrue(PlayStoreRatingParser.needsSecondaryInternationalCheck(fogoLive, country = "BR"))
        assertTrue(PlayStoreRatingParser.needsSecondaryInternationalCheck(funParty, country = "BR"))
        assertFalse(PlayStoreRatingParser.needsSecondaryInternationalCheck(fogoLive, country = "GB"))
        assertFalse(
            PlayStoreRatingParser.needsSecondaryInternationalCheck(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 14 anos",
                    applicationCategory = "SHOPPING",
                    contentDescriptors = "Conteúdo Sexual"
                ),
                country = "BR"
            )
        )
        assertFalse(
            PlayStoreRatingParser.needsSecondaryInternationalCheck(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 18 anos",
                    applicationCategory = "SOCIAL",
                    contentDescriptors = "Conteúdo Sexual"
                ),
                country = "BR"
            )
        )
        assertFalse(
            PlayStoreRatingParser.needsSecondaryInternationalCheck(
                PlayStoreAppMetadata(
                    contentRating = "Classificação 14 anos",
                    applicationCategory = "SOCIAL",
                    contentDescriptors = "Linguagem Imprópria"
                ),
                country = "BR"
            )
        )
    }
}
