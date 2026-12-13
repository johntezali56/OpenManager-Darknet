/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.app.Dialog
import android.content.res.ColorStateList
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import me.zhanghai.android.files.R
import me.zhanghai.android.files.util.show

/**
 * The "+" dialog: only a name, and the name says what is made, like MT Manager. No extension makes
 * a folder, "name.ext" a file, ".jks"/".bks" opens the keystore generator and ".zip" an empty zip.
 * The icon in the field shows what will be made and switches folder/file when tapped; that pick
 * wins over the name. Inside a ZIP/APK/JAR/AAR the folder or file is added to the archive.
 */
class CreateItemDialogFragment : CreateFileDialogFragment() {
    private val itemListener: Listener
        get() = super.listener as Listener

    @StringRes
    override val titleRes: Int = R.string.om_create_item_title

    override val extensions = listOf(
        ".txt", ".json", ".xml", ".java", ".kt", ".smali", ".sh", ".md", ".html",
        ".py", ".log", ".zip", ".jks", ".bks"
    )

    /** The user's own pick with the icon (true: folder), or null while the name decides. */
    private var forcedDirectory: Boolean? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (savedInstanceState != null && savedInstanceState.containsKey(STATE_FORCED)) {
            forcedDirectory = savedInstanceState.getBoolean(STATE_FORCED)
        }
        val dialog = super.onCreateDialog(savedInstanceState)
        binding.nameLayout.apply {
            hint = getString(R.string.om_create_item_hint)
            // Tapping the icon switches folder/file; from then on the name no longer decides.
            setStartIconOnClickListener {
                forcedDirectory = !showsDirectory()
                updateKind()
            }
        }
        binding.nameEdit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (forcedDirectory == null) updateKind()
            }
        })
        updateKind()
        return dialog
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        forcedDirectory?.let { outState.putBoolean(STATE_FORCED, it) }
    }

    private fun showsDirectory(): Boolean =
        isDirectory(binding.nameEdit.text?.toString().orEmpty(), forcedDirectory)

    private fun updateKind() {
        val directory = showsDirectory()
        binding.nameLayout.apply {
            if (directory) {
                setStartIconDrawable(R.drawable.directory_icon_white_24dp)
                setStartIconTintList(ColorStateList.valueOf(0xFFFFCA28.toInt()))
            } else {
                setStartIconDrawable(R.drawable.file_icon_white_24dp)
                setStartIconTintList(ColorStateList.valueOf(0xFF42A5F5.toInt()))
            }
            val mode = getString(
                if (directory) R.string.om_create_item_mode_folder else R.string.om_create_item_mode_file
            )
            startIconContentDescription = mode
            helperText = if (forcedDirectory == null) {
                mode + "\n" + getString(R.string.om_create_item_helper)
            } else {
                mode
            }
        }
    }

    override fun onOk(name: String) {
        itemListener.createItem(name, forcedDirectory)
    }

    enum class Kind { DIRECTORY, FILE, EMPTY_ZIP, JKS, BKS }

    companion object {
        private const val STATE_FORCED = "om_create_item_forced_directory"

        /** No extension: a folder; any extension (".nomedia" too): a file; [forced] wins. */
        fun isDirectory(name: String, forced: Boolean? = null): Boolean =
            forced ?: (name.lastIndexOf('.') < 0)

        /**
         * What the name makes. [forcedDirectory] is the user's pick with the icon: true makes a
         * folder whatever the name ("v1.2"), false a plain file even without an extension
         * ("Makefile") or with one that would open a generator (".jks").
         */
        fun kindOf(name: String, forcedDirectory: Boolean? = null): Kind {
            if (forcedDirectory == true) return Kind.DIRECTORY
            val dot = name.lastIndexOf('.')
            if (dot < 0) return Kind.FILE.takeIf { forcedDirectory == false } ?: Kind.DIRECTORY
            if (forcedDirectory == false) {
                return if (name.substring(dot + 1).equals("zip", true)) Kind.EMPTY_ZIP else Kind.FILE
            }
            return when (name.substring(dot + 1).lowercase()) {
                "jks", "keystore" -> Kind.JKS
                "bks" -> Kind.BKS
                "zip" -> Kind.EMPTY_ZIP
                else -> Kind.FILE
            }
        }

        /** A zip with no entries: only its end of central directory record. */
        val EMPTY_ZIP = ByteArray(22).also {
            it[0] = 0x50
            it[1] = 0x4b
            it[2] = 0x05
            it[3] = 0x06
        }

        fun show(fragment: Fragment) {
            CreateItemDialogFragment().show(fragment)
        }
    }

    interface Listener : CreateFileDialogFragment.Listener {
        fun createItem(name: String, directory: Boolean?)
    }
}
