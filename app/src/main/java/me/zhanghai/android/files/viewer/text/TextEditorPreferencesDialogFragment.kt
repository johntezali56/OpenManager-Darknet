/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import java8.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.filelist.FileListActivity
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.provider.common.newInputStream
import androidx.appcompat.widget.SwitchCompat
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.TextEditorPreferencesDialogBinding

class TextEditorPreferencesDialogFragment : DialogFragment() {

    interface Listener {
        fun onPreferencesChanged()
    }

    private var _binding: TextEditorPreferencesDialogBinding? = null
    private val binding get() = _binding!!

    // A font file from OpenManager's own file list (root and every storage included).
    private val pickFont = registerForActivityResult(FileListActivity.OpenFileContract()) { path ->
        path?.let(::importFont)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        _binding = TextEditorPreferencesDialogBinding.inflate(LayoutInflater.from(context))

        // 1. Theme
        val currentTheme = TextEditorSettings.getTheme(context)
        binding.textThemeValue.text = currentTheme.displayName
        binding.layoutTheme.setOnClickListener {
            val themes = EditorTheme.choices(context).toTypedArray()
            val themeNames = themes.map { it.displayName }.toTypedArray()
            val selectedIndex = themes.indexOf(TextEditorSettings.getTheme(context))

            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.text_editor_theme_title)
                .setSingleChoiceItems(themeNames, selectedIndex) { d, which ->
                    val chosen = themes[which]
                    TextEditorSettings.setTheme(context, chosen)
                    binding.textThemeValue.text = chosen.displayName
                    notifyChanged()
                    d.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        // 2. Font Size
        val currentFontSize = TextEditorSettings.getFontSize(context)
        binding.textFontSizeValue.text = String.format(java.util.Locale.US, "%.1f sp", currentFontSize)
        binding.layoutFontSize.setOnClickListener {
            val sizes = floatArrayOf(10f, 12f, 14f, 16f, 18f, 20f, 24f)
            val sizeLabels = sizes.map { "${it.toInt()} sp" }.toTypedArray()
            val currentSize = TextEditorSettings.getFontSize(context)
            val nearestIndex = sizes.indices.minByOrNull { kotlin.math.abs(sizes[it] - currentSize) } ?: 2

            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.text_editor_font_size)
                .setSingleChoiceItems(sizeLabels, nearestIndex) { d, which ->
                    val chosenSize = sizes[which]
                    TextEditorSettings.setFontSize(context, chosenSize)
                    binding.textFontSizeValue.text = String.format(java.util.Locale.US, "%.1f sp", chosenSize)
                    notifyChanged()
                    d.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        // Font: the bundled mono, the system's, or a .ttf/.otf of the user's (MT Manager)
        updateFontValue(context)
        binding.layoutFont.setOnClickListener {
            val fonts = TextEditorSettings.FONTS
            val names = fonts.map { fontName(context, it) }.toTypedArray()
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.om_editor_font)
                .setSingleChoiceItems(names, fonts.indexOf(TextEditorSettings.getFont(context))) { d, which ->
                    d.dismiss()
                    if (fonts[which] == TextEditorSettings.FONT_CUSTOM) {
                        pickFont.launch(listOf(MimeType.ANY))
                    } else {
                        TextEditorSettings.setFont(context, fonts[which])
                        updateFontValue(context)
                        notifyChanged()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        // Line spacing
        fun spacingLabel(value: Float) = String.format(java.util.Locale.US, "%.2f×", value)
        binding.textLineSpacingValue.text = spacingLabel(TextEditorSettings.getLineSpacing(context))
        binding.layoutLineSpacing.setOnClickListener {
            val spacings = TextEditorSettings.LINE_SPACINGS
            val current = TextEditorSettings.getLineSpacing(context)
            val nearest = spacings.indices.minByOrNull { kotlin.math.abs(spacings[it] - current) } ?: 1
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.om_editor_line_spacing)
                .setSingleChoiceItems(spacings.map(::spacingLabel).toTypedArray(), nearest) { d, which ->
                    TextEditorSettings.setLineSpacing(context, spacings[which])
                    binding.textLineSpacingValue.text = spacingLabel(spacings[which])
                    notifyChanged()
                    d.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        // Colors over the theme
        binding.textColorsValue.text = EditorColorsDialog.summary(context)
        binding.layoutColors.setOnClickListener {
            EditorColorsDialog.show(context) {
                _binding?.textColorsValue?.text = EditorColorsDialog.summary(context)
                notifyChanged()
            }
        }

        // 3. Line Numbers
        binding.switchLineNumbers.isChecked = TextEditorSettings.isShowLineNumbers(context)
        binding.switchLineNumbers.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setShowLineNumbers(context, isChecked)
            notifyChanged()
        }

        // Spaces and tabs (was in the ⋮ menu)
        binding.switchShowInvisibles.isChecked = TextEditorSettings.isShowInvisibles(context)
        binding.switchShowInvisibles.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setShowInvisibles(context, isChecked)
            notifyChanged()
        }

        // 4. Wrap Arrows
        binding.switchWrapArrows.isChecked = TextEditorSettings.isShowWrapArrows(context)
        binding.switchWrapArrows.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setShowWrapArrows(context, isChecked)
            notifyChanged()
        }

        // 5. Highlight Current Line
        binding.switchHighlightLine.isChecked = TextEditorSettings.isHighlightCurrentLine(context)
        binding.switchHighlightLine.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setHighlightCurrentLine(context, isChecked)
            notifyChanged()
        }

        // 6. Syntax Highlighting
        binding.switchSyntax.isChecked = TextEditorSettings.isSyntaxHighlighting(context)
        binding.switchSyntax.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setSyntaxHighlighting(context, isChecked)
            notifyChanged()
        }

        // 7. Symbol Bar
        binding.switchSymbolBar.isChecked = TextEditorSettings.isShowSymbolBar(context)
        binding.switchSymbolBar.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setShowSymbolBar(context, isChecked)
            notifyChanged()
        }

        // Floating selection menu: which buttons show when text is selected (MT's "Edit floating menu")
        binding.textSelectionMenuValue.text = OmTextActionWindow.summary(context)
        binding.layoutSelectionMenu.setOnClickListener {
            OmTextActionWindow.showCustomizeDialog(context) {
                _binding?.textSelectionMenuValue?.text = OmTextActionWindow.summary(context)
            }
        }

        // 8. Auto Indent
        binding.switchAutoIndent.isChecked = TextEditorSettings.isAutoIndent(context)
        binding.switchAutoIndent.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setAutoIndent(context, isChecked)
            notifyChanged()
        }

        // 9. Auto Close Pairs
        binding.switchAutoPairs.isChecked = TextEditorSettings.isAutoClosePairs(context)
        binding.switchAutoPairs.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setAutoClosePairs(context, isChecked)
            notifyChanged()
        }

        // 9b. Autocomplete (MT-style)
        binding.switchAutoComplete.isChecked = TextEditorSettings.isAutoComplete(context)
        binding.switchAutoComplete.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setAutoComplete(context, isChecked)
            notifyChanged()
        }

        // 10. Pinch to Zoom
        binding.switchPinchZoom.isChecked = TextEditorSettings.isPinchToZoom(context)
        binding.switchPinchZoom.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setPinchToZoom(context, isChecked)
            notifyChanged()
        }

        // 11. Word Wrap
        binding.switchWordWrap.isChecked = TextEditorSettings.isWordWrap(context)
        binding.switchWordWrap.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setWordWrap(context, isChecked)
            notifyChanged()
        }

        // 12. Read Only Default
        binding.switchReadOnly.isChecked = TextEditorSettings.isReadOnlyDefault(context)
        binding.switchReadOnly.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setReadOnlyDefault(context, isChecked)
            notifyChanged()
        }

        // 13. Confirm Exit
        binding.switchConfirmExit.isChecked = TextEditorSettings.isConfirmOnExit(context)
        binding.switchConfirmExit.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setConfirmOnExit(context, isChecked)
            notifyChanged()
        }

        // 14. Backup on save (MT): the old file is kept as name.bak
        binding.switchBackupOnSave.isChecked = TextEditorSettings.isBackupOnSave(context)
        binding.switchBackupOnSave.setOnCheckedChangeListener { _, isChecked ->
            TextEditorSettings.setBackupOnSave(context, isChecked)
        }

        return MaterialAlertDialogBuilder(context)
            .setTitle(R.string.text_editor_preferences)
            .setView(binding.root)
            .setPositiveButton(android.R.string.ok, null)
            .create()
    }

    private fun fontName(context: Context, font: String): String = context.getString(
        when (font) {
            TextEditorSettings.FONT_MT -> R.string.om_editor_font_mt
            TextEditorSettings.FONT_SYSTEM_MONO -> R.string.om_editor_font_system_mono
            TextEditorSettings.FONT_SANS -> R.string.om_editor_font_sans
            TextEditorSettings.FONT_SERIF -> R.string.om_editor_font_serif
            TextEditorSettings.FONT_CUSTOM -> R.string.om_editor_font_custom
            else -> R.string.om_editor_font_mono
        }
    )

    private fun updateFontValue(context: Context) {
        val font = TextEditorSettings.getFont(context)
        _binding?.textFontValue?.text = if (font == TextEditorSettings.FONT_CUSTOM) {
            context.getString(R.string.om_editor_font_custom_name)
        } else {
            fontName(context, font)
        }
    }

    /** Copies [path] into the app's files once it reads as a font. */
    private fun importFont(path: Path) {
        val context = requireContext().applicationContext
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                val target = TextEditorSettings.customFontFile(context)
                val temp = java.io.File(target.parentFile, target.name + ".tmp")
                try {
                    path.newInputStream().use { input ->
                        temp.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                // No font is this big; a wrong pick must not fill the storage.
                                if (total > MAX_FONT_BYTES) return@withContext false
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    val valid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        Typeface.Builder(temp).build() != null
                    } else {
                        runCatching { Typeface.createFromFile(temp) }.isSuccess
                    }
                    valid && temp.renameTo(target)
                } catch (e: Exception) {
                    false
                } finally {
                    temp.delete()
                }
            }
            if (ok) {
                TextEditorSettings.setFont(context, TextEditorSettings.FONT_CUSTOM)
                updateFontValue(context)
                notifyChanged()
            } else {
                Toast.makeText(context, R.string.om_editor_font_invalid, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun notifyChanged() {
        (targetFragment as? Listener)?.onPreferencesChanged()
            ?: (parentFragment as? Listener)?.onPreferencesChanged()
            ?: (activity as? Listener)?.onPreferencesChanged()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val MAX_FONT_BYTES = 32L * 1024 * 1024

        fun show(fragment: androidx.fragment.app.Fragment) {
            val dialog = TextEditorPreferencesDialogFragment()
            dialog.setTargetFragment(fragment, 0)
            dialog.show(fragment.parentFragmentManager, TextEditorPreferencesDialogFragment::class.java.name)
        }
    }
}
