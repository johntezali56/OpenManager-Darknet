/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.about

import org.junit.Assert.assertEquals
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
        "donate_binance_icon_24dp", "donate_paypal_icon_24dp", "donate_crypto_icon_24dp",
        "donate_heart_icon_white_24dp", "donate_binance_button_background",
        "donate_paypal_button_background", "donate_crypto_button_background"
    )

    private val cryptoPngDrawables = listOf(
        "donate_crypto_usdt.png", "donate_crypto_btc.png", "donate_crypto_ton.png"
    )

    private fun donateCard(): String {
        val layout = File(res, "layout/about_fragment.xml").readText()
        val start = layout.indexOf("android:id=\"@+id/cardDonate\"")
        assertTrue("the donations card is in About", start > 0)
        val end = layout.indexOf("</com.google.android.material.card.MaterialCardView>", start)
        return layout.substring(start, end)
    }

    @Test
    fun theCardHasAllButtonsAndNoMaterial3Attributes() {
        val card = donateCard()
        assertTrue(card.contains("@+id/donateBinanceButton"))
        assertTrue(card.contains("@+id/donatePaypalButton"))
        assertTrue(card.contains("@+id/donateCryptoButton"))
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
        for (png in cryptoPngDrawables) {
            val file = File(res, "drawable-nodpi/$png")
            assertTrue("$png is bundled in drawable-nodpi", file.isFile && file.length() > 0)
        }
    }

    @Test
    fun theLinksAreTheOnesOfYNotesOverHttpsAndBinanceOpensAppFirst() {
        assertTrue(AboutFragment.DONATE_BINANCE_URL.startsWith("https://app.binance.com/"))
        assertTrue(AboutFragment.DONATE_PAYPAL_URL.startsWith("https://www.paypal.me/"))
        assertEquals("com.binance.dev", AboutFragment.BINANCE_PACKAGES.first())
        assertEquals("bnc://app.binance.com/uni-qr/EVqNr5tY", AboutFragment.DONATE_BINANCE_SCHEME_URL)
    }

    @Test
    fun cryptoWalletsMatchExactConfiguredAddresses() {
        val wallets = CryptoDonateDialogFragment.WALLETS
        assertEquals(3, wallets.size)
        assertEquals("USDT", wallets[0].symbol)
        assertTrue(wallets[0].network.contains("BEP20"))
        assertEquals("0xcd22b701f624ee3a3e0edb9327ccfa37846c4459", wallets[0].address)

        assertEquals("BTC", wallets[1].symbol)
        assertEquals("Bitcoin", wallets[1].network)
        assertEquals("1F6dDbqwYhFCSwgZGjdiwa2XQJvZ3aauPw", wallets[1].address)

        assertEquals("GRAM (TON)", wallets[2].symbol)
        assertEquals("Open Network", wallets[2].network)
        assertEquals("UQBUUOeWb7LvRN5V_Wxvk2tvDqckMDnj5DXjn7e-pHsYaM2q", wallets[2].address)

        for (w in wallets) {
            assertEquals(w.address, w.address.trim())
            assertTrue(w.address.isNotEmpty())
        }
    }
}
