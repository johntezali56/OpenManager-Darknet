/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.databinding.NameDialogBinding
import me.zhanghai.android.files.databinding.NameDialogNameIncludeBinding
import me.zhanghai.android.files.util.hideTextInputLayoutErrorOnTextChange
import me.zhanghai.android.files.util.layoutInflater
import me.zhanghai.android.files.util.setOnEditorConfirmActionListener
import me.zhanghai.android.files.util.showToast

abstract class NameDialogFragment : AppCompatDialogFragment() {
    private lateinit var _binding: Binding
    protected open val binding: Binding
        get() = _binding

    protected open val listener: Listener
        get() = requireParentFragment() as Listener

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        MaterialAlertDialogBuilder(requireContext(), theme)
            .setTitle(titleRes)
            .apply {
                _binding = onInflateBinding(context.layoutInflater)
                if (savedInstanceState == null) {
                    val initialName = initialName
                    if (initialName != null) {
                        binding.nameEdit.setText(initialName)
                        val dotIndex = initialName.lastIndexOf('.')
                        val selectEnd = if (dotIndex > 0) dotIndex else initialName.length
                        binding.nameEdit.setSelection(0, selectEnd)
                    }
                }
                binding.nameEdit.hideTextInputLayoutErrorOnTextChange(binding.nameLayout)
                binding.nameEdit.setOnEditorConfirmActionListener { onOk() }
                setView(binding.root)
            }
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.paste, null)
            .create()
            .apply {
                window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
                // Override the listener here so that we have control over when to close the dialog.
                setOnShowListener {
                    getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { onOk() }
                    getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { pasteFromClipboard() }
                    binding.nameEdit.postDelayed({
                        binding.nameEdit.requestFocus()
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showSoftInput(binding.nameEdit, InputMethodManager.SHOW_IMPLICIT)
                    }, 100)
                }
            }

    @get:StringRes
    protected abstract val titleRes: Int

    protected open val initialName: String? = null

    protected open fun onInflateBinding(inflater: LayoutInflater): Binding =
        Binding.inflate(inflater)

    private fun onOk() {
        val name = name
        if (!isNameValid(name)) {
            return
        }
        onOk(name)
        dismiss()
    }

    protected open val name: String
        get() = binding.nameEdit.text.toString().trim()

    protected open fun isNameValid(name: String): Boolean {
        if (name == initialName) {
            dismiss()
            return false
        }
        return true
    }

    protected abstract fun onOk(name: String)

    protected open class Binding protected constructor(
        val root: View,
        val nameLayout: TextInputLayout,
        val nameEdit: EditText,
        val extensionsScrollView: View? = null,
        val extensionsLayout: ViewGroup? = null
    ) {
        companion object {
            fun inflate(inflater: LayoutInflater): Binding {
                val binding = NameDialogBinding.inflate(inflater)
                val bindingRoot = binding.root
                val nameBinding = NameDialogNameIncludeBinding.bind(bindingRoot)
                return Binding(
                    bindingRoot,
                    nameBinding.nameLayout,
                    nameBinding.nameEdit,
                    nameBinding.extensionsScrollView,
                    nameBinding.extensionsLayout
                )
            }
        }
    }

    private fun pasteFromClipboard() {
        val clip = clipboardManager.primaryClip
        val raw = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0)?.coerceToText(requireContext())?.toString()
        } else {
            null
        }
        val pasted = sanitizePastedName(raw)
        if (pasted.isEmpty()) {
            showToast(R.string.om_clipboard_empty)
            return
        }
        val edit = binding.nameEdit
        val editable = edit.text
        if (editable == null) {
            edit.setText(pasted)
            edit.setSelection(pasted.length)
            return
        }
        val rawStart = edit.selectionStart.coerceAtLeast(0)
        val rawEnd = edit.selectionEnd.coerceAtLeast(0)
        val start = minOf(rawStart, rawEnd).coerceAtMost(editable.length)
        val end = maxOf(rawStart, rawEnd).coerceAtMost(editable.length)
        editable.replace(start, end, pasted)
        val cursor = (start + pasted.length).coerceAtMost(editable.length)
        edit.setSelection(cursor)
    }

    interface Listener

    companion object {
        @JvmStatic
        fun sanitizePastedName(raw: String?): String {
            if (raw.isNullOrEmpty()) return ""
            val sb = StringBuilder(raw.length)
            for (ch in raw) {
                when {
                    ch == '\r' || ch == '\n' || ch == '\t' -> {
                        if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
                    }
                    ch < ' ' || ch == '\u007F' -> Unit
                    else -> sb.append(ch)
                }
            }
            return sb.toString().trim()
        }
    }
}
