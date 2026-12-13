/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.about

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The donations card of About (yNotes style) is also shown with Material 3 off (Ultra RAM): its
 * views and drawables may only use fixed colors and AppCompat attributes, never an M3 color role
 * the plain MaterialComponents theme lacks (an unresolved attribute fails the whole inflation).
 */
class DonationSectionTest {

    private val res: File = File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")

    private val donateDrawables = listOf(
        "donate_binance_icon_24dp", "donate_paypal_icon_24dp", "donate_heart_icon_white_24dp",
        "donate_binance_button_background", "donate_paypal_button_background"
    )

    private fun donateCard(): String {
        val layout = File(res, "layout/about_fragment.xml").readText()
        val start = layout.indexOf("android:id=\"@+id/cardDonate\"")
        assertTrue("the donations card is in About", start > 0)
        val end = layout.indexOf("</com.google.android.material.card.MaterialCardView>", start)
        return layout.substring(start, end)
    }

    @Test
    fun theCardHasBothButtonsAndNoMaterial3Attributes() {
        val card = donateCard()
        assertTrue(card.contains("@+id/donateBinanceButton"))
        assertTrue(card.contains("@+id/donatePaypalButton"))
        // Theme attributes used: only these AppCompat/framework ones, present in every OM theme.
        val allowed = setOf(
            "?android:listPreferredItemPaddingStart", "?android:listPreferredItemPaddingEnd",
            "?textAppearanceListItem"
        )
        val used = Regex("""\?[\w:/]+""").findAll(card).map { it.value }.toSet()
        assertTrue("unexpected theme attributes: ${used - allowed}", (used - allowed).isEmpty())
        for (role in listOf("colorPrimaryContainer", "colorSurfaceContainer", "colorOnSurface", "Material3")) {
            assertFalse(role, card.contains(role))
        }
    }

    @Test
    fun theDrawablesUseFixedColorsOnly() {
        for (name in donateDrawables) {
            val text = File(res, "drawable/$name.xml").readText()
            assertFalse("$name refers to a theme attribute", text.contains("=\"?"))
        }
    }

    @Test
    fun theLinksAreTheOnesOfYNotesOverHttps() {
        assertTrue(AboutFragment.DONATE_BINANCE_URL.startsWith("https://app.binance.com/"))
        assertTrue(AboutFragment.DONATE_PAYPAL_URL.startsWith("https://www.paypal.me/"))
    }
}
