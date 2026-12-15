/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.arsc

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import kotlinx.parcelize.WriteWith
import me.zhanghai.android.files.R
import me.zhanghai.android.files.filelist.ResChunkSanitizer
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.ParcelableParceler
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.show
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Entry dialog shown when opening a `.arsc` resource table, offering MT-style
 * [ArscTranslationActivity] ("Modo traducción ARSC") alongside [ArscEditorActivity].
 */
class ArscActionDialogFragment : AppCompatDialogFragment() {

    private val args by args<Args>()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val path = args.path
        val palette = OpenManagerPalette.from(context)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val subtitleView = TextView(context).apply {
            text = getString(R.string.loading)
            textSize = 12.5f
            setTextColor(palette.textSecondary)
            setPadding(dp(20), dp(4), dp(20), dp(10))
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.dialogBg)
            setPadding(0, dp(16), 0, dp(8))
        }

        // Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(4))
        }
        val iconView = ImageView(context).apply {
            setImageResource(R.drawable.file_arsc_icon)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginEnd = dp(12)
            }
        }
        val titleView = TextView(context).apply {
            text = path.fileName.toString()
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(iconView)
        header.addView(titleView)
        root.addView(header)
        root.addView(subtitleView)

        val dialog = MaterialAlertDialogBuilder(context)
            .setView(root)
            .setNegativeButton(R.string.close, null)
            .create()

        fun buildActionCard(
            @DrawableRes iconRes: Int,
            tintColor: Int,
            titleText: String,
            descText: String,
            highlight: Boolean,
            onClick: () -> Unit
        ): LinearLayout {
            val outValue = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            val strokeColor = if (highlight) palette.accentColor else palette.dividerLineColor
            val bg = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(if (highlight) 2 else 1), strokeColor)
            }
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = bg
                isClickable = true
                isFocusable = true
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(dp(16), dp(4), dp(16), dp(6))
                }
                val iv = ImageView(context).apply {
                    setImageResource(iconRes)
                    setColorFilter(tintColor)
                    layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                        marginEnd = dp(14)
                    }
                }
                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(TextView(context).apply {
                        text = titleText
                        textSize = 15f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(palette.textPrimary)
                    })
                    addView(TextView(context).apply {
                        text = descText
                        textSize = 12f
                        setTextColor(palette.textSecondary)
                        setPadding(0, dp(2), 0, 0)
                    })
                }
                addView(iv)
                addView(textCol)
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }
        }

        root.addView(
            buildActionCard(
                iconRes = R.drawable.omedit_translate,
                tintColor = palette.accentColor,
                titleText = getString(R.string.om_arsc_trans_mode),
                descText = getString(R.string.om_arsc_action_translate_desc),
                highlight = true
            ) {
                startActivity(
                    Intent(context, ArscTranslationActivity::class.java).apply {
                        extraPath = path
                    }
                )
            }
        )

        root.addView(
            buildActionCard(
                iconRes = R.drawable.ic_open_as_arsc,
                tintColor = Color.parseColor("#FF9800"),
                titleText = getString(R.string.open_as_arsc_editor),
                descText = getString(R.string.om_arsc_action_editor_desc),
                highlight = false
            ) {
                startActivity(
                    Intent(context, ArscEditorActivity::class.java).apply {
                        extraPath = path
                    }
                )
            }
        )

        val appContext = context.applicationContext
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = path.newInputStream().use { input ->
                        val bos = ByteArrayOutputStream()
                        input.copyTo(bos)
                        bos.toByteArray()
                    }
                    val clean = ResChunkSanitizer.sanitize(raw)
                    if (clean.size >= 12 &&
                        clean[0] == 0x02.toByte() &&
                        clean[1] == 0x00.toByte()
                    ) {
                        val session = ArscTranslationEngine.loadSession(clean)
                        val localeCount = session.locales.size
                        val baseCount = session.locales.firstOrNull { it.isDefault }?.stringCount
                            ?: session.locales.maxOfOrNull { it.stringCount } ?: 0
                        appContext.getString(R.string.om_arsc_action_summary_format, baseCount, localeCount)
                    } else {
                        val pkgCount = if (clean.size >= 12) {
                            ByteBuffer.wrap(clean).order(ByteOrder.LITTLE_ENDIAN).getInt(8)
                        } else 0
                        appContext.getString(R.string.om_arsc_action_summary_fallback, pkgCount)
                    }
                }.getOrNull()
            }
            if (isUiAlive && summary != null) {
                subtitleView.text = summary
            } else if (isUiAlive) {
                subtitleView.text = path.toString()
            }
        }

        return dialog
    }

    @Parcelize
    class Args(val path: @WriteWith<ParcelableParceler> Path) : ParcelableArgs

    companion object {
        fun show(path: Path, fragmentManager: FragmentManager) {
            ArscActionDialogFragment().putArgs(Args(path)).show(fragmentManager)
        }
    }
}
