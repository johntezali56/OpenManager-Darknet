/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.component.EditorTextActionWindow
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import me.zhanghai.android.files.R

/**
 * The editor's floating menu with MT Manager's extra buttons (Valknut_77 request): Delete, Share,
 * Translate, Toggle comment and Open link, after sora's Select all, Copy, Paste, Long select and
 * Cut. Which buttons show, sora's too, is chosen in the editor's preferences (Selection menu,
 * [showCustomizeDialog]); the menu itself no longer has a Customize button (owner request).
 */
class OmTextActionWindow(
    private val codeEditor: CodeEditor,
    private val host: Host
) : EditorTextActionWindow(codeEditor) {

    interface Host {
        fun enabledActions(): Set<String>
        fun hiddenBaseActions(): Set<String>
        fun canToggleComment(): Boolean
        fun toggleComment()
        fun share(text: String)
        fun translate(text: String)
        fun openLink(url: String)
        fun runPluginAction(
            plugin: me.zhanghai.android.files.extensions.OmPluginManifest,
            action: me.zhanghai.android.files.extensions.OmPluginAction,
            text: String
        ) {}
    }

    class Action(val key: String, @DrawableRes val icon: Int, @StringRes val label: Int)

    /** One of sora's own buttons, found by its id in sora's layout. */
    class BaseAction(val key: String, @IdRes val viewId: Int, @StringRes val label: Int)

    // Filled in init: sora's constructor calls applyColorScheme() before this class is set up.
    private var buttons: MutableMap<String, ImageButton>? = null
    private var pluginButtons: MutableList<Pair<ImageButton, Pair<me.zhanghai.android.files.extensions.OmPluginManifest, me.zhanghai.android.files.extensions.OmPluginAction>>> = ArrayList()

    init {
        val row = buttonRow()
        if (row != null) {
            val made = LinkedHashMap<String, ImageButton>()
            val size = (45 * codeEditor.dpUnit).toInt()
            val pad = (11 * codeEditor.dpUnit).toInt()
            val ripple = row.getChildAt(0)?.background?.constantState
            for (action in ACTIONS) {
                val button = ImageButton(codeEditor.context).apply {
                    layoutParams = LinearLayout.LayoutParams(size, size)
                    setPadding(pad, pad, pad, pad)
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    setImageResource(action.icon)
                    background = ripple?.newDrawable()
                    contentDescription = context.getString(action.label)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        tooltipText = contentDescription
                    }
                    setOnClickListener { onAction(action.key) }
                }
                row.addView(button)
                made[action.key] = button
            }
            buttons = made
            val pluginActions = runCatching {
                me.zhanghai.android.files.extensions.OmPluginManager.editorSelectionActions()
            }.getOrDefault(emptyList())
            for ((plugin, action) in pluginActions) {
                val iconRes = if (action.icon == "translate") R.drawable.omedit_translate else R.drawable.ic_perf_bolt_24dp
                val pBtn = ImageButton(codeEditor.context).apply {
                    layoutParams = LinearLayout.LayoutParams(size, size)
                    setPadding(pad, pad, pad, pad)
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    setImageResource(iconRes)
                    background = ripple?.newDrawable()
                    contentDescription = action.title
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        tooltipText = action.title
                    }
                    setOnClickListener {
                        host.runPluginAction(plugin, action, selectedText())
                        dismiss()
                    }
                }
                row.addView(pBtn)
                pluginButtons.add(pBtn to (plugin to action))
            }
            tintButtons()
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                (row.parent as? View)?.setOnScrollChangeListener { v, _, _, _, _ ->
                    v.removeCallbacks(logAfterScroll)
                    v.postDelayed(logAfterScroll, 300)
                }
            }
        }
    }

    private fun buttonRow(): LinearLayout? {
        val root = view
        val scroll = (0 until root.childCount).map { root.getChildAt(it) }
            .firstOrNull { it is HorizontalScrollView } as? ViewGroup ?: return null
        return scroll.getChildAt(0) as? LinearLayout
    }

    override fun applyColorScheme() {
        super.applyColorScheme()
        tintButtons()
    }

    private fun tintButtons() {
        // Also called from sora's constructor, before this class's fields exist (codeEditor is
        // still null then): nothing to tint yet.
        val map = buttons ?: return
        val color = editor.colorScheme.getColor(EditorColorScheme.TEXT_ACTION_WINDOW_ICON_COLOR)
        map.values.forEach {
            it.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_ATOP)
        }
        pluginButtons.forEach { (btn, _) ->
            btn.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_ATOP)
        }
    }

    private fun selectedText(): String {
        val cursor = codeEditor.cursor
        if (!cursor.isSelected) return ""
        return codeEditor.text.subSequence(cursor.left, cursor.right).toString()
    }

    override fun displayWindow() {
        val map = buttons
        if (map != null) {
            val enabled = host.enabledActions()
            val selected = codeEditor.cursor.isSelected
            val editable = codeEditor.isEditable
            val text = if (selected) selectedText() else ""
            for ((key, button) in map) {
                val visible = when (key) {
                    DELETE -> selected && editable
                    SHARE, TRANSLATE -> selected && text.isNotBlank()
                    COMMENT -> editable && host.canToggleComment()
                    LINK -> selected && linkIn(text) != null
                    else -> true
                }
                button.visibility = if (visible && key in enabled) View.VISIBLE else View.GONE
            }
        }
        val showPluginBtns = codeEditor.cursor.isSelected && selectedText().isNotBlank()
        pluginButtons.forEach { (btn, _) ->
            btn.visibility = if (showPluginBtns) View.VISIBLE else View.GONE
        }
        // Each time from the first button (it kept the last scroll position).
        (buttonRow()?.parent as? HorizontalScrollView)?.scrollTo(0, 0)
        super.displayWindow()
    }

    override fun show() {
        val root = view
        // sora set its buttons for the selection just before; the ones turned off go now.
        val hidden = host.hiddenBaseActions()
        if (hidden.isNotEmpty()) {
            for (base in BASE_ACTIONS) {
                if (base.key in hidden) root.findViewById<View>(base.viewId)?.visibility = View.GONE
            }
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1_000_000, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(100_000, View.MeasureSpec.AT_MOST)
            )
        }
        // sora caps the bar at 230 dp (five buttons); with ours it scrolls past about seven.
        if (root.measuredWidth > 0) {
            setSize(minOf(root.measuredWidth, (MAX_WIDTH_DP * codeEditor.dpUnit).toInt()), height)
        }
        super.show()
        // E2E: a popup window is not in uiautomator's dump, so the test taps where this says.
        if (me.zhanghai.android.files.BuildConfig.DEBUG && isShowing) {
            root.post { logButtons() }
        }
    }

    private val logAfterScroll = Runnable { logButtons() }

    private fun logButtons() {
        val row = buttonRow() ?: return
        val where = IntArray(2)
        val parts = (0 until row.childCount).map { row.getChildAt(it) }
            .filter { it.visibility == View.VISIBLE && it.isShown }
            .map { child ->
                child.getLocationOnScreen(where)
                val seen = android.graphics.Rect()
                val whole = child.getGlobalVisibleRect(seen) && seen.width() == child.width
                "${child.contentDescription}@${where[0] + child.width / 2},${where[1] + child.height / 2}," +
                    if (whole) "1" else "0"
            }
        android.util.Log.d("OMEditMenu", "shown " + parts.joinToString(";"))
    }

    private fun onAction(key: String) {
        val text = selectedText()
        when (key) {
            DELETE -> if (codeEditor.cursor.isSelected && codeEditor.isEditable) codeEditor.deleteText()
            SHARE -> host.share(text)
            TRANSLATE -> host.translate(text)
            COMMENT -> host.toggleComment()
            LINK -> linkIn(text)?.let { host.openLink(it) }
        }
        dismiss()
    }

    companion object {
        const val DELETE = "delete"
        const val SHARE = "share"
        const val TRANSLATE = "translate"
        const val COMMENT = "comment"
        const val LINK = "link"

        private const val MAX_WIDTH_DP = 320

        val ACTIONS = listOf(
            Action(DELETE, R.drawable.omedit_delete, R.string.om_editor_action_delete),
            Action(SHARE, R.drawable.omedit_share, R.string.om_editor_action_share),
            Action(TRANSLATE, R.drawable.omedit_translate, R.string.om_editor_action_translate),
            Action(COMMENT, R.drawable.omedit_comment, R.string.om_editor_action_comment),
            Action(LINK, R.drawable.omedit_link, R.string.om_editor_action_open_link)
        )

        /** Extra buttons that the preferences can hide. */
        val CUSTOMIZABLE = ACTIONS
        val DEFAULT_ENABLED: Set<String> = CUSTOMIZABLE.mapTo(LinkedHashSet()) { it.key }

        /** sora's own buttons; shown unless turned off (stored apart, so old settings keep them). */
        val BASE_ACTIONS = listOf(
            BaseAction("select_all", io.github.rosemoe.sora.R.id.panel_btn_select_all, android.R.string.selectAll),
            BaseAction("cut", io.github.rosemoe.sora.R.id.panel_btn_cut, android.R.string.cut),
            BaseAction("copy", io.github.rosemoe.sora.R.id.panel_btn_copy, android.R.string.copy),
            BaseAction("paste", io.github.rosemoe.sora.R.id.panel_btn_paste, android.R.string.paste),
            BaseAction(
                "long_select", io.github.rosemoe.sora.R.id.panel_btn_long_select,
                R.string.om_editor_action_long_select
            )
        )

        /**
         * Which buttons the floating menu shows, like MT's "Edit floating menu": from the
         * editor's preferences.
         */
        fun showCustomizeDialog(context: Context, onSaved: () -> Unit = {}) {
            val enabled = TextEditorSettings.getFloatingActions(context)
            val hidden = TextEditorSettings.getHiddenBaseActions(context)
            val labels = BASE_ACTIONS.map { context.getString(it.label) } +
                CUSTOMIZABLE.map { context.getString(it.label) }
            val checked = BooleanArray(labels.size) { i ->
                if (i < BASE_ACTIONS.size) BASE_ACTIONS[i].key !in hidden
                else CUSTOMIZABLE[i - BASE_ACTIONS.size].key in enabled
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.om_editor_action_customize_title)
                .setMultiChoiceItems(labels.toTypedArray(), checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    TextEditorSettings.setHiddenBaseActions(
                        context,
                        BASE_ACTIONS.filterIndexed { i, _ -> !checked[i] }.mapTo(LinkedHashSet()) { it.key }
                    )
                    TextEditorSettings.setFloatingActions(
                        context,
                        CUSTOMIZABLE.filterIndexed { i, _ -> checked[BASE_ACTIONS.size + i] }
                            .mapTo(LinkedHashSet()) { it.key }
                    )
                    onSaved()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        /** The buttons on, by name, for the preferences ("Copy, Paste, Share…"). */
        fun summary(context: Context): String {
            val enabled = TextEditorSettings.getFloatingActions(context)
            val hidden = TextEditorSettings.getHiddenBaseActions(context)
            return (BASE_ACTIONS.filter { it.key !in hidden }.map { context.getString(it.label) } +
                CUSTOMIZABLE.filter { it.key in enabled }.map { context.getString(it.label) })
                .joinToString(", ")
        }
    }
}

private val LINK_REGEX = Regex(
    "^(?:(?:https?|ftp)://|www\\.)[\\w.-]+(?:\\.[a-zA-Z]{2,})?(?::\\d+)?(?:[/?#]\\S*)?$"
)

/** The URL [text] is (trimmed, with "http://" added to "www."), or null. */
fun linkIn(text: String): String? {
    val t = text.trim().trim('"', '\'', '<', '>', '(', ')')
    if (t.length > 2048 || !LINK_REGEX.matches(t)) return null
    return if (t.startsWith("www.", ignoreCase = true)) "http://$t" else t
}
