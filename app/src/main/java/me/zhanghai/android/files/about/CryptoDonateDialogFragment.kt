/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.about

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import me.zhanghai.android.files.R
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.util.Haptics
import me.zhanghai.android.files.util.showToast

/**
 * Shows the supported cryptocurrency donation wallets (USDT BEP20, BTC, GRAM/TON) with
 * official coin icons and one-tap clipboard copy.
 */
class CryptoDonateDialogFragment : AppCompatDialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val palette = OpenManagerPalette.from(context)
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.dialogBg)
            setPadding(0, dp(16), 0, dp(6))
        }

        // Header with round Crypto badge, bold title, and copy hint subtitle
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(12))
        }
        val badge = FrameLayout(context).apply {
            setBackgroundResource(R.drawable.donate_crypto_button_background)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginEnd = dp(12)
            }
            addView(ImageView(context).apply {
                setImageResource(R.drawable.donate_crypto_icon_24dp)
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            })
        }
        val headerText = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = getString(R.string.about_donate_crypto_title)
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.textPrimary)
            })
            addView(TextView(context).apply {
                text = getString(R.string.about_donate_crypto_subtitle)
                textSize = 12.5f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })
        }
        header.addView(badge)
        header.addView(headerText)
        root.addView(header)

        val walletContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(4))
        }

        val rippleColor = ColorStateList.valueOf((palette.textPrimary and 0x00FFFFFF) or 0x1F000000)

        for (wallet in WALLETS) {
            val shape = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), palette.dividerLineColor)
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = RippleDrawable(rippleColor, shape, null)
                isClickable = true
                isFocusable = true
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }

                // Official coin icon (preserved original colors, no tint)
                addView(ImageView(context).apply {
                    setImageResource(wallet.iconRes)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                        marginEnd = dp(12)
                    }
                })

                // Center column: symbol + network pill, and full monospace address
                val infoCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }

                    val topRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(TextView(context).apply {
                            text = wallet.symbol
                            textSize = 15f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(palette.textPrimary)
                            maxLines = 1
                        })
                        addView(TextView(context).apply {
                            text = wallet.network
                            textSize = 10.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(wallet.accentColor)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(dp(7), dp(2), dp(7), dp(2))
                            background = GradientDrawable().apply {
                                setColor((wallet.accentColor and 0x00FFFFFF) or 0x24000000)
                                cornerRadius = dp(6).toFloat()
                            }
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply {
                                marginStart = dp(8)
                            }
                        })
                    }

                    val addrView = TextView(context).apply {
                        text = wallet.address
                        textSize = 11.5f
                        typeface = Typeface.MONOSPACE
                        setTextColor(palette.textSecondary)
                        setPadding(0, dp(4), 0, 0)
                    }

                    addView(topRow)
                    addView(addrView)
                }
                addView(infoCol)

                addView(ImageView(context).apply {
                    setImageResource(R.drawable.copy_icon_white_24dp)
                    setColorFilter(palette.iconTint)
                    layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
                })

                setOnClickListener { view ->
                    Haptics.tap(view)
                    val clipboard = ContextCompat.getSystemService(context, ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText(wallet.symbol, wallet.address))
                    context.showToast(getString(R.string.about_donate_crypto_copied_format, wallet.symbol))
                }
            }
            walletContainer.addView(card)
        }

        val scroll = ScrollView(context).apply {
            addView(walletContainer)
        }
        root.addView(scroll)

        return MaterialAlertDialogBuilder(context)
            .setView(root)
            .setNegativeButton(R.string.close, null)
            .create()
    }

    internal data class CryptoWallet(
        val symbol: String,
        val network: String,
        val address: String,
        @DrawableRes val iconRes: Int,
        val accentColor: Int
    )

    companion object {
        private const val TAG = "CryptoDonateDialogFragment"

        internal val WALLETS = listOf(
            CryptoWallet(
                symbol = "USDT",
                network = "BEP20 · BNB Smart Chain",
                address = "0xcd22b701f624ee3a3e0edb9327ccfa37846c4459",
                iconRes = R.drawable.donate_crypto_usdt,
                accentColor = 0xFF26A17B.toInt()
            ),
            CryptoWallet(
                symbol = "BTC",
                network = "Bitcoin",
                address = "1F6dDbqwYhFCSwgZGjdiwa2XQJvZ3aauPw",
                iconRes = R.drawable.donate_crypto_btc,
                accentColor = 0xFFF7931A.toInt()
            ),
            CryptoWallet(
                symbol = "GRAM (TON)",
                network = "Open Network",
                address = "UQBUUOeWb7LvRN5V_Wxvk2tvDqckMDnj5DXjn7e-pHsYaM2q",
                iconRes = R.drawable.donate_crypto_ton,
                accentColor = 0xFF0098EA.toInt()
            )
        )

        fun show(fragmentManager: FragmentManager) {
            CryptoDonateDialogFragment().show(fragmentManager, TAG)
        }
    }
}
