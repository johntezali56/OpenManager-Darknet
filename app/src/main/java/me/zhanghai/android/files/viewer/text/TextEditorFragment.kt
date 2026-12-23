/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SubMenu
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.PublishSearchResultEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.event.TextSizeChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.SelectionMovement
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.TextEditorFragmentBinding
import me.zhanghai.android.files.file.formatBinaryFileSize
import me.zhanghai.android.files.provider.root.DeadManProtectionManager
import me.zhanghai.android.files.settings.PerformanceModeManager
import me.zhanghai.android.files.ui.bindToLifecycle
import me.zhanghai.android.files.util.ActionState
import me.zhanghai.android.files.util.DataState
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.addOnBackPressedCallback
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.fadeInUnsafe
import me.zhanghai.android.files.util.fadeOutUnsafe
import me.zhanghai.android.files.util.isReady
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.viewModels
import java.nio.charset.Charset
import java.util.ArrayDeque
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class TextEditorFragment : Fragment(), ConfirmReloadDialogFragment.Listener,
    ConfirmCloseDialogFragment.Listener, TextEditorPreferencesDialogFragment.Listener,
    ConfirmSyncDialogFragment.Listener {
    private val args by args<Args>()
    private lateinit var argsFile: Path

    private lateinit var binding: TextEditorFragmentBinding
    private lateinit var menuBinding: MenuBinding

    private val viewModel by viewModels { { TextEditorViewModel(argsFile) } }

    private lateinit var onBackPressedCallback: OnBackPressedCallback

    private var isSettingText = false

    /** The editor engine: draws only what is on screen, with its own undo, search and zoom. */
    private val editor: OmCodeEditor
        get() = binding.codeEditor

    private var currentLanguage = SyntaxLanguage.PLAIN_TEXT

    /** Reading the text aloud (a TXT book), from the cursor's paragraph. */
    private var readAloud: TextReadAloud? = null

    /** A new document opened from the side bar: saved with "Save as". */
    private val isDraft: Boolean
        get() = args.intent.getBooleanExtra(TextEditorActivity.EXTRA_DRAFT, false)

    // Search and replace options (the matches themselves live in the editor's searcher)
    private var isSearchCaseSensitive = false
    private var isSearchRegex = false
    private var isSearchWholeWord = false
    private var isProgrammaticSearchUpdate = false
    private var suppressSearchPersistence = false
    private var isReplaceRowExpanded = true
    private var userCollapsedReplace = false

    // Display options
    private var isWordWrap = true
    private var showLineNumbers = true
    private var showInvisibles = false
    private var isReadOnly = false
    private var currentFontSizeSp = TextEditorSettings.DEFAULT_FONT_SIZE
    private var currentTheme: EditorTheme = EditorTheme.ONE_DARK

    private var currentCursorLine = 1
    private var currentCursorCol = 1

    // Cursor navigation history (MT Manager: Posición anterior / Siguiente posición)
    private val cursorBackStack = ArrayDeque<Int>()
    private val cursorForwardStack = ArrayDeque<Int>()
    private var lastRecordedCursorOffset: Int = 0

    private val hideZoomIndicatorRunnable = Runnable {
        if (this::binding.isInitialized) {
            if (PerformanceModeManager.isEnabled) {
                binding.zoomIndicator.animate().cancel()
                binding.zoomIndicator.visibility = View.GONE
                binding.zoomIndicator.alpha = 1f
            } else {
                binding.zoomIndicator.animate()
                    .alpha(0f)
                    .setDuration(250)
                    .withEndAction {
                        binding.zoomIndicator.visibility = View.GONE
                        binding.zoomIndicator.alpha = 1f
                    }
                    .start()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialFile = args.intent.extraPath
        if (initialFile == null) {
            finish()
            return
        }
        argsFile = initialFile

        setHasOptionsMenu(true)

        lifecycleScope.launchWhenStarted {
            if (!::argsFile.isInitialized) return@launchWhenStarted
            onBackPressedCallback = object : OnBackPressedCallback(false) {
                override fun handleOnBackPressed() {
                    if (binding.searchPanel.visibility == View.VISIBLE) {
                        closeSearchPanel()
                        return
                    }
                    if (readAloud?.isOpen == true) {
                        readAloud?.close()
                        return
                    }
                    if ((isDraft || TextEditorSettings.isConfirmOnExit(requireContext())) &&
                        viewModel.isTextChanged.value
                    ) {
                        ConfirmCloseDialogFragment.show(this@TextEditorFragment)
                    } else {
                        finish()
                    }
                }
            }
            launch {
                viewModel.isTextChanged.collect {
                    updateBackCallback()
                }
            }
            addOnBackPressedCallback(onBackPressedCallback)

            launch { viewModel.encoding.collect { onEncodingChanged(it) } }
            launch { viewModel.textState.collect { onTextStateChanged(it) } }
            launch { viewModel.isTextChanged.collect { onIsTextChangedChanged(it) } }
            launch { viewModel.writeFileState.collect { onWriteFileStateChanged(it) } }
            launch { viewModel.isCrlf.collect { updateSubtitle() } }
            launch { viewModel.page.collect { updatePartBar(it) } }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        TextEditorFragmentBinding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val argsFile = args.intent.extraPath
        if (argsFile == null) {
            finish()
            return
        }
        this.argsFile = argsFile

        // Auto-detect language or use forced syntax from intent
        val forced = args.intent.getStringExtra("FORCED_SYNTAX")
        currentLanguage = if (!forced.isNullOrEmpty()) {
            when (forced.uppercase()) {
                "XML" -> SyntaxLanguage.XML
                "HTML" -> SyntaxLanguage.HTML
                "PHP" -> SyntaxLanguage.PHP
                "SMALI" -> SyntaxLanguage.SMALI
                "JSON" -> SyntaxLanguage.JSON
                else -> SyntaxLanguage.detectFromFileName(argsFile.fileName.toString())
            }
        } else {
            SyntaxLanguage.detectFromFileName(argsFile.fileName.toString())
        }
        viewModel.syntaxLanguage.value = currentLanguage

        val activity = requireActivity() as AppCompatActivity
        activity.lifecycleScope.launchWhenCreated {
            activity.setSupportActionBar(binding.toolbar)
            activity.supportActionBar?.setDisplayHomeAsUpEnabled(true)
            updateSubtitle()
        }

        setupEditor()

        setupStatusStrip()
        setupSearchPanel()
        setupSymbolBar()
        setupPartBar()

        // Load saved preferences
        val ctx = requireContext()
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            // E2E: open the editor in a given color theme.
            args.intent.getStringExtra("DEMO_EDITOR_THEME")?.let {
                TextEditorSettings.setThemeId(ctx, it)
            }
        }
        currentTheme = TextEditorSettings.getTheme(ctx)
        applyTheme(currentTheme)

        isWordWrap = TextEditorSettings.isWordWrap(ctx)
        setWordWrap(isWordWrap)

        showLineNumbers = TextEditorSettings.isShowLineNumbers(ctx)
        setLineNumbers(showLineNumbers)
        setShowInvisibles(TextEditorSettings.isShowInvisibles(ctx))

        currentFontSizeSp = TextEditorSettings.getFontSize(ctx)
        setFontSize(currentFontSizeSp, showIndicator = false)

        isReadOnly = TextEditorSettings.isReadOnlyDefault(ctx)
        setReadOnly(isReadOnly)

        applyEditingPreferences(ctx)
        binding.symbolBar.visibility = if (TextEditorSettings.isShowSymbolBar(ctx) && !isReadOnly) View.VISIBLE else View.GONE

        setupWindowInsets()

        // Check for Demo Screen intents in Debug builds
        val demoSearch = args.intent.getBooleanExtra("DEMO_OPEN_SEARCH", false)
        val demoPrefs = args.intent.getBooleanExtra("DEMO_OPEN_PREFS", false)
        val demoSyntax = args.intent.getBooleanExtra("DEMO_OPEN_SYNTAX", false)
        if (demoSearch) {
            view.postDelayed({
                suppressSearchPersistence = true
                try {
                    openSearchPanel()
                    setReplaceRowExpanded(true)
                    binding.searchEdit.setText("OpenManager")
                    binding.replaceEdit.setText("OpenManagerPro")
                } finally {
                    suppressSearchPersistence = false
                }
            }, 300)
        } else if (demoPrefs) {
            view.postDelayed({
                TextEditorPreferencesDialogFragment.show(this)
            }, 300)
        } else if (demoSyntax) {
            view.postDelayed({
                showSyntaxLanguageDialog()
            }, 300)
        }
    }

    private fun setupEditor() {
        val ctx = requireContext()
        applyFont(ctx)
        // The cursor and its handle stay on the text while dragged, at the place the cursor will
        // land ("h|ola"), instead of floating under the finger between lines (user report).
        editor.isStickyTextSelection = true
        editor.setHighlightBracketPair(true)
        editor.isCursorAnimationEnabled = !PerformanceModeManager.isEnabled
        editor.isBlockLineEnabled = !PerformanceModeManager.isEnabled
        editor.props.stickyScroll = false
        // Code: no spelling suggestions or autocorrect from the keyboard, asked the standard way.
        // sora's disallowSuggestions went further: it hid the text around the cursor and refused
        // setSelection, which broke Gboard's spacebar (move the cursor) and backspace (delete
        // words) swipes (user report).
        editor.props.disallowSuggestions = false
        editor.inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        editor.setScaleTextSizes(
            spToPx(TextEditorSettings.MIN_FONT_SIZE), spToPx(TextEditorSettings.MAX_FONT_SIZE)
        )
        editor.isScalable = TextEditorSettings.isPinchToZoom(ctx)
        // Android decides about the on-screen keyboard (some phones wrongly report a hardware one).
        editor.setDisableSoftKbdIfHardKbdAvailable(false)
        // MT Manager's floating menu: Delete, Share, Translate, Comment, Open link (chosen in Preferences).
        runCatching {
            editor.replaceComponent(
                io.github.rosemoe.sora.widget.component.EditorTextActionWindow::class.java,
                OmTextActionWindow(editor, floatingMenuHost)
            )
        }.onFailure { android.util.Log.w("OMEditor", "floating menu not replaced", it) }
        // A jump made while a long text was still being laid out lands in the right place.
        editor.onLayoutReady = {
            if (this::binding.isInitialized && revealWhenLaidOut) {
                revealWhenLaidOut = false
                runCatching { editor.ensureSelectionVisible() }
            }
        }

        readAloud = TextReadAloud(
            requireContext(), editor, binding.readAloudBar,
            reveal = { line -> selectAndReveal(line, 0) },
            isAlive = { this::binding.isInitialized && view != null }
        )
        editor.subscribeAlways(ContentChangeEvent::class.java) { event ->
            if (isSettingText || event.action == ContentChangeEvent.ACTION_SET_NEW_TEXT) {
                return@subscribeAlways
            }
            viewModel.textGeneration++
            if (viewModel.textState.value !is DataState.Success) return@subscribeAlways
            if (!viewModel.isTextChanged.value) viewModel.isTextChanged.value = true
            updateUndoRedoMenuItems()
            updateSubtitle()
        }
        editor.subscribeAlways(SelectionChangeEvent::class.java) { _ ->
            val cursor = editor.cursor
            currentCursorLine = cursor.leftLine + 1
            currentCursorCol = cursor.leftColumn + 1
            updateSubtitle()
            checkRecordCursorJump(cursor.left)
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                android.util.Log.d("OMEditor", "cursor=$currentCursorLine:$currentCursorCol")
            }
        }
        editor.subscribeAlways(PublishSearchResultEvent::class.java) { _ -> updateSearchCount() }
        // Pinch to zoom is done by the editor; we keep the size and show it.
        editor.subscribeAlways(TextSizeChangeEvent::class.java) { event ->
            val sp = pxToSp(event.newTextSize)
            if (abs(sp - currentFontSizeSp) < 0.05f) return@subscribeAlways
            currentFontSizeSp = sp
            showZoomIndicator()
            binding.zoomIndicator.removeCallbacks(saveFontSizeRunnable)
            binding.zoomIndicator.postDelayed(saveFontSizeRunnable, 600)
        }
    }

    // Set when the cursor was moved while the editor was still laying out a long text.
    private var revealWhenLaidOut = false

    /** Puts the cursor at [line]:[column] and keeps it in view, also after a pending layout. */
    private fun selectAndReveal(line: Int, column: Int) {
        editor.setSelection(line, column, true)
        // The background layout of a long wrapped text may start just after this call.
        if (editor.isLayingOut || (editor.isWordwrap && editor.text.length > LONG_TEXT_CHARS)) {
            revealWhenLaidOut = true
            binding.zoomIndicator.removeCallbacks(forgetRevealRunnable)
            binding.zoomIndicator.postDelayed(forgetRevealRunnable, 15_000)
        }
    }

    private val forgetRevealRunnable = Runnable { revealWhenLaidOut = false }

    private val saveFontSizeRunnable = Runnable {
        context?.let { TextEditorSettings.setFontSize(it, currentFontSizeSp) }
        if (this::binding.isInitialized) scheduleHideZoomIndicator()
    }

    /** The font and line spacing chosen in Preferences. */
    private fun applyFont(ctx: Context) {
        val selectedFont = TextEditorSettings.getFont(ctx)
        editor.typefaceText = editorTypeface(ctx, selectedFont)
        editor.typefaceLineNumber = editor.typefaceText
        val extraLineAdd = if (selectedFont == TextEditorSettings.FONT_MT) 0f else 2f
        editor.setLineSpacing(extraLineAdd, TextEditorSettings.getLineSpacing(ctx))
    }

    private fun editorTypeface(
        ctx: Context = requireContext(),
        font: String = TextEditorSettings.getFont(ctx)
    ): Typeface {
        return when (font) {
            TextEditorSettings.FONT_MT -> try {
                Typeface.createFromAsset(ctx.assets, "RobotoMT.ttf")
            } catch (e: Exception) {
                Typeface.DEFAULT
            }
            TextEditorSettings.FONT_SYSTEM_MONO -> Typeface.MONOSPACE
            TextEditorSettings.FONT_SANS -> Typeface.SANS_SERIF
            TextEditorSettings.FONT_SERIF -> Typeface.SERIF
            TextEditorSettings.FONT_CUSTOM -> try {
                Typeface.createFromFile(TextEditorSettings.customFontFile(ctx))
            } catch (e: Exception) {
                Typeface.MONOSPACE
            }
            else -> if (!PerformanceModeManager.currentBudget.editorUseCustomFont) {
                Typeface.MONOSPACE
            } else {
                try {
                    Typeface.createFromAsset(ctx.assets, "Mono.ttf")
                } catch (e: Exception) {
                    Typeface.MONOSPACE
                }
            }
        }
    }

    private fun spToPx(sp: Float): Float = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics
    )

    private fun pxToSp(px: Float): Float = px / spToPx(1f)

    private fun applyEditingPreferences(ctx: Context) {
        editor.isHighlightCurrentLine = TextEditorSettings.isHighlightCurrentLine(ctx)
        editor.props.autoIndent = TextEditorSettings.isAutoIndent(ctx)
        editor.props.symbolPairAutoCompletion = TextEditorSettings.isAutoClosePairs(ctx)
        editor.isScalable = TextEditorSettings.isPinchToZoom(ctx)
        editor.isBlockLineEnabled = !PerformanceModeManager.isEnabled
        applyLanguage()
    }

    /**
     * The file has a line longer than [HUGE_LINE_CHARS]: basic display mode. Only those lines are
     * left uncolored (OmCodeLanguage skips them); the rest of the file keeps its colors (a861).
     */
    private var hasHugeLine = false

    private fun longestLine(text: CharSequence?): Int = TextEditorViewModel.longestLineOf(text)

    /** Coloring and indentation for [currentLanguage] in [currentTheme], done by the editor. */
    private fun applyLanguage() {
        val ctx = context ?: return
        if (!this::binding.isInitialized) return
        val length = editor.text.length
        val highlighting = TextEditorSettings.isSyntaxHighlighting(ctx)
        editor.setEditorLanguage(
            OmCodeLanguage(
                currentLanguage,
                currentTheme,
                highlighting,
                TextEditorSettings.isAutoClosePairs(ctx),
                autoComplete = TextEditorSettings.isAutoComplete(ctx) && !PerformanceModeManager.isEnabled
            )
        )
        logColors(ctx, length)
    }

    /** E2E (debug only): whether the document is shown in colors, and why not. */
    private fun logColors(ctx: Context, length: Int) {
        if (!me.zhanghai.android.files.BuildConfig.DEBUG || length == 0) return
        val highlighting = TextEditorSettings.isSyntaxHighlighting(ctx)
        // Past the limit the text is colored a part at a time (ChunkedSpans), still in colors.
        val colored = highlighting && currentLanguage != SyntaxLanguage.PLAIN_TEXT
        val byParts = colored && !FastSyntaxScanner.isWithinHighlightLimit(length, isLive = true)
        android.util.Log.d(
            "OMEditorColors",
            "colored=$colored highlighting=$highlighting language=$currentLanguage length=$length " +
                "limit=${PerformanceModeManager.currentBudget.editorLiveHighlightChars} byParts=$byParts " +
                "hugeLine=$hasHugeLine theme=${currentTheme.id}"
        )
    }

    override fun onResume() {
        super.onResume()
        if (::argsFile.isInitialized) {
            checkAndPromptExternalChange()
            startFileChangeWatcher()
        }
    }

    override fun onPause() {
        super.onPause()
        stopFileChangeWatcher()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Leaving a new document without saving: its scratch file goes away.
        if (isDraft && ::argsFile.isInitialized && activity?.isFinishing == true) {
            TextEditorActivity.deleteDraft(argsFile)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        readAloud?.shutdown()
        readAloud = null
        stopFileChangeWatcher()
        if (this::binding.isInitialized) {
            binding.zoomIndicator.removeCallbacks(hideZoomIndicatorRunnable)
            binding.zoomIndicator.removeCallbacks(saveFontSizeRunnable)
            binding.zoomIndicator.removeCallbacks(forgetRevealRunnable)
            binding.root.viewTreeObserver.removeOnGlobalLayoutListener(imeLayoutListener)
            // Rotation or theme change: the new view continues with this document and its undo
            // history. Leaving the editor: nothing to keep.
            if (viewModel.textState.value is DataState.Success && activity?.isFinishing != true) {
                val cursor = editor.cursor
                viewModel.retainedContent = editor.text
                viewModel.retainedSelection = intArrayOf(cursor.leftLine, cursor.leftColumn)
            } else {
                viewModel.retainedContent = null
            }
            editor.release()
        }
        if (PerformanceModeManager.isEnabled) {
            cursorBackStack.clear()
            cursorForwardStack.clear()
        }
    }

    private var isSyncDialogShowing = false
    private var fileChangeWatcherJob: Job? = null

    private fun checkAndPromptExternalChange() {
        if (!::argsFile.isInitialized) return
        if (isSyncDialogShowing) return
        if (!isResumed) return
        val file = argsFile
        lifecycleScope.launch(Dispatchers.IO) {
            val changed = viewModel.hasExternalChange(file)
            if (changed) {
                withContext(Dispatchers.Main) {
                    if (isResumed && !isSyncDialogShowing && !parentFragmentManager.isStateSaved) {
                        isSyncDialogShowing = true
                        ConfirmSyncDialogFragment.show(
                            hasUnsavedChanges = viewModel.isTextChanged.value,
                            fragment = this@TextEditorFragment
                        )
                    }
                }
            }
        }
    }

    private fun startFileChangeWatcher() {
        fileChangeWatcherJob?.cancel()
        // Remote files (SFTP, SMB...) are only checked when the editor comes back to the front:
        // asking the server every 2.5 s cost network and battery.
        if (!argsFile.isLinuxPath || isDraft) return
        fileChangeWatcherJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                delay(2500L)
                if (!isSyncDialogShowing && isResumed && ::argsFile.isInitialized) {
                    val file = argsFile
                    val changed = withContext(Dispatchers.IO) {
                        viewModel.hasExternalChange(file)
                    }
                    if (changed && isActive && !isSyncDialogShowing && isResumed && !parentFragmentManager.isStateSaved) {
                        isSyncDialogShowing = true
                        ConfirmSyncDialogFragment.show(
                            hasUnsavedChanges = viewModel.isTextChanged.value,
                            fragment = this@TextEditorFragment
                        )
                    }
                }
            }
        }
    }

    private fun stopFileChangeWatcher() {
        fileChangeWatcherJob?.cancel()
        fileChangeWatcherJob = null
    }

    override fun onSyncConfirmed() {
        isSyncDialogShowing = false
        pendingRestore = intArrayOf(editor.cursor.leftLine, editor.cursor.leftColumn)
        reload()
        showToast(getString(R.string.text_editor_sync_success))
    }

    // Position to return to once a reloaded text is in the editor.
    private var pendingRestore: IntArray? = null

    override fun onSyncIgnored() {
        isSyncDialogShowing = false
        if (::argsFile.isInitialized) {
            viewModel.acknowledgeExternalChange(argsFile)
        }
    }

    override fun onPreferencesChanged() {
        val ctx = context ?: return
        currentTheme = TextEditorSettings.getTheme(ctx)
        applyTheme(currentTheme)

        isWordWrap = TextEditorSettings.isWordWrap(ctx)
        setWordWrap(isWordWrap)

        showLineNumbers = TextEditorSettings.isShowLineNumbers(ctx)
        setLineNumbers(showLineNumbers)
        setShowInvisibles(TextEditorSettings.isShowInvisibles(ctx))

        currentFontSizeSp = TextEditorSettings.getFontSize(ctx)
        setFontSize(currentFontSizeSp, showIndicator = false)
        applyFont(ctx)

        applyEditingPreferences(ctx)
        binding.symbolBar.visibility = if (TextEditorSettings.isShowSymbolBar(ctx) && !isReadOnly) View.VISIBLE else View.GONE
        applyBottomBarInsets()
        activity?.invalidateOptionsMenu()
    }

    private fun applyTheme(theme: EditorTheme) {
        currentTheme = theme
        FastSyntaxScanner.currentTheme = theme
        binding.editorContainer.setBackgroundColor(theme.backgroundColor)
        editor.colorScheme = OmEditorColorScheme(theme)
        // Token colors depend on the theme.
        applyLanguage()
        binding.editorStatusStrip.setBackgroundColor(theme.gutterColor)
        recolorChrome(binding.editorStatusStrip, theme)
        applySearchPanelTheme(theme)
        if (view != null) updateSubtitle()
        try {
            requireActivity().window.navigationBarColor = theme.gutterColor
        } catch (ignored: Throwable) {}
        // After the line above: with the symbol bar shown, the navigation bar takes its color.
        applySymbolBarColors()
    }

    private fun currentSearchBarColors(theme: EditorTheme = currentTheme): EditorSearchBarColors {
        val palette = context?.let { me.zhanghai.android.files.theme.custom.OpenManagerPalette.from(it) }
        return EditorSearchBarColors.from(theme, palette)
    }

    private fun roundedSearchDrawable(
        fillColor: Int,
        strokeColor: Int? = null,
        radiusDp: Float = 8f
    ): GradientDrawable {
        val density = resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(fillColor)
            if (strokeColor != null) {
                setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
            }
        }
    }

    private fun applySearchPanelTheme(theme: EditorTheme) {
        if (!this::binding.isInitialized) return
        val colors = currentSearchBarColors(theme)
        binding.searchPanel.setBackgroundColor(colors.panelBg)
        binding.searchPanelDivider.setBackgroundColor(colors.dividerColor)
        binding.searchInputContainer.background =
            roundedSearchDrawable(colors.inputBg, colors.inputBorderColor, 8f)
        binding.replaceInputContainer.background =
            roundedSearchDrawable(colors.inputBg, colors.inputBorderColor, 8f)

        binding.searchEdit.setTextColor(colors.textPrimary)
        binding.searchEdit.setHintTextColor(colors.textSecondary)
        binding.replaceEdit.setTextColor(colors.textPrimary)
        binding.replaceEdit.setHintTextColor(colors.textSecondary)
        binding.searchCountText.setTextColor(colors.textSecondary)

        val iconTint = ColorStateList.valueOf(colors.iconTint)
        for (button in arrayOf(
            binding.replaceToggleBtn,
            binding.searchClearBtn,
            binding.replaceClearBtn,
            binding.searchPrevBtn,
            binding.searchNextBtn,
            binding.searchCloseBtn
        )) {
            button.clearColorFilter()
            ImageViewCompat.setImageTintList(button, iconTint)
        }

        val replaceTextColor = if (EditorTheme.contrast(colors.accentBg, colors.pillInactiveBg) >= 3.0) {
            colors.accentBg
        } else {
            colors.textPrimary
        }
        for (button in arrayOf(binding.replaceBtn, binding.replaceAllBtn)) {
            button.background = roundedSearchDrawable(colors.pillInactiveBg, colors.pillInactiveBorder, 6f)
            button.setTextColor(replaceTextColor)
        }
        updateSearchOptionButtons(colors)
    }

    /**
     * The status strip, symbol bar and search panel are drawn with One Dark colors in XML. Each
     * view remembers its original color and gets the matching color of [theme].
     */
    private fun recolorChrome(root: View, theme: EditorTheme) {
        // The app's theme keeps the strip and the search panel plain, like the app's own bars:
        // the accent for what can be tapped or changed, the secondary text color for the rest.
        val plain = theme.id == EditorTheme.APP_ID
        fun mapped(original: Int): Int = when (original) {
            0xFFDCDFE4.toInt(), 0xFFFFFFFF.toInt() -> theme.textColor
            0xFFE5C07B.toInt() -> if (plain) theme.gutterCurrentLineColor else theme.typeColor
            0xFF98C379.toInt(), 0xFFC678DD.toInt() -> if (plain) theme.commentColor else mappedFixed(original, theme)
            0xFFABB2BF.toInt() -> theme.commentColor
            0xFF5C6370.toInt() -> theme.gutterTextColor
            0xFF61AFEF.toInt() -> theme.gutterCurrentLineColor
            else -> original
        }
        fun walk(v: View) {
            when (v) {
                is android.widget.EditText -> {
                    val original = (v.getTag(R.id.om_editor_original_color) as? IntArray)
                        ?: intArrayOf(v.currentTextColor, v.currentHintTextColor)
                            .also { v.setTag(R.id.om_editor_original_color, it) }
                    v.setTextColor(mapped(original[0]))
                    v.setHintTextColor(mapped(original[1]))
                }
                is android.widget.TextView -> {
                    val original = (v.getTag(R.id.om_editor_original_color) as? IntArray)
                        ?: intArrayOf(v.currentTextColor).also { v.setTag(R.id.om_editor_original_color, it) }
                    v.setTextColor(mapped(original[0]))
                }
                is android.widget.ImageView -> {
                    v.setColorFilter(theme.textColor)
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
    }

    private fun mappedFixed(original: Int, theme: EditorTheme): Int =
        if (original == 0xFF98C379.toInt()) theme.stringColor else theme.keywordColor

    /** Language names are universal except plain text, which is translated. */
    private fun syntaxName(language: SyntaxLanguage): String =
        if (language == SyntaxLanguage.PLAIN_TEXT) getString(R.string.om_syntax_plain_text) else language.displayName

    /** "Untitled" for a new document, else the file name. */
    private fun displayName(): String =
        if (isDraft) getString(R.string.om_text_editor_untitled) else viewModel.file.value.fileName.toString()

    private fun setupStatusStrip() {
        // Tapping the file name shows the open files (MT Manager's list, also in the menu).
        binding.statusFileNameText.setOnClickListener {
            (activity as? TextEditorActivity)?.showOpenFiles()
        }
        // Tapping Cursor Pos jumps to line
        binding.statusCursorPosText.setOnClickListener {
            showGotoLineDialog()
        }
        // Tapping Encoding opens encoding selector
        binding.statusEncodingText.setOnClickListener {
            showEncodingDialog()
        }
        // Tapping Line Ending toggles CRLF / LF
        binding.statusLineEndingText.setOnClickListener {
            viewModel.isCrlf.value = !viewModel.isCrlf.value
            updateSubtitle()
            val newEnding = if (viewModel.isCrlf.value) "CRLF" else "LF"
            showToast(getString(R.string.om_line_ending_toast, newEnding))
        }
        // Tapping Syntax opens syntax selector
        binding.statusSyntaxText.setOnClickListener {
            showSyntaxLanguageDialog()
        }
    }

    private fun updateSubtitle() {
        val activity = requireActivity() as? AppCompatActivity ?: return
        val charsetName = viewModel.encoding.value.displayName()
        val lineEnding = if (viewModel.isCrlf.value) "CRLF" else "LF"
        val syntax = syntaxName(currentLanguage)
        activity.supportActionBar?.subtitle = null

        // Update MT Manager Status Info Strip
        val fileName = displayName()
        val changed = viewModel.isTextChanged.value
        val fileSize = viewModel.fileSize.value
        val page = viewModel.page.value
        val formattedSize = when {
            page != null -> " (" + getString(
                R.string.om_text_editor_part_short,
                page.index + 1,
                page.count,
                formatBinaryFileSize(page.fileSize, short = true)
            ) + ")"
            viewModel.isPartial.value && fileSize > TextEditorViewModel.maxFileSize -> " (" + getString(
                R.string.om_text_editor_partial_status,
                formatBinaryFileSize(TextEditorViewModel.maxFileSize, short = true),
                formatBinaryFileSize(fileSize)
            ) + ")"
            fileSize > 0 -> " (${formatBinaryFileSize(fileSize)})"
            else -> ""
        }
        // ABX: the tag first and the end cut, so a long name never hides it (the name is in the
        // toolbar too); otherwise the middle of a long name is cut.
        val isAbx = viewModel.isAbx.value
        binding.statusFileNameText.ellipsize =
            if (isAbx) android.text.TextUtils.TruncateAt.END else android.text.TextUtils.TruncateAt.MIDDLE
        val abxTag = if (isAbx) "[" + getString(R.string.om_text_editor_abx_tag) + "] " else ""
        binding.statusFileNameText.text = "$abxTag${if (changed) "*" else ""}$fileName$formattedSize"
        val changedColor = if (currentTheme.id == EditorTheme.APP_ID) currentTheme.gutterCurrentLineColor else currentTheme.typeColor
        binding.statusFileNameText.setTextColor(if (changed) changedColor else currentTheme.textColor)

        binding.statusCursorPosText.text = "$currentCursorLine:$currentCursorCol"
        binding.statusEncodingText.text = charsetName
        binding.statusLineEndingText.text = lineEnding
        binding.statusSyntaxText.text = syntax

        // Update selection indicator
        val cursor = editor.cursor
        if (cursor.isSelected) {
            val selLen = abs(cursor.right - cursor.left)
            binding.statusSelectionText.visibility = View.VISIBLE
            binding.statusSelectionText.text = getString(R.string.om_text_editor_selection, selLen)
        } else {
            binding.statusSelectionText.visibility = View.GONE
        }
    }

    /**
     * The symbol bar, styled like the explorer's bottom bar (same color: gray, AMOLED black or
     * light, flat keys with a ripple, real icons of one size) instead of boxed Unicode glyphs.
     */
    private fun setupSymbolBar() {
        val container = binding.symbolContainer
        container.removeAllViews()

        // Moving the cursor
        addIconKey(R.drawable.ic_key_left_24dp, R.string.om_editor_key_left) { editor.moveSelection(SelectionMovement.LEFT) }
        addIconKey(R.drawable.ic_key_right_24dp, R.string.om_editor_key_right) { editor.moveSelection(SelectionMovement.RIGHT) }
        addIconKey(R.drawable.ic_key_up_24dp, R.string.om_editor_key_up) { editor.moveSelection(SelectionMovement.UP) }
        addIconKey(R.drawable.ic_key_down_24dp, R.string.om_editor_key_down) { editor.moveSelection(SelectionMovement.DOWN) }
        // Previous / next position (MT Manager), here instead of the ⋮ menu.
        navBackKey = addIconKey(R.drawable.arrow_back_chevron_white_24dp, R.string.text_editor_nav_back) {
            navigateToPreviousCursorPosition()
        }
        navForwardKey = addIconKey(R.drawable.arrow_forward_chevron_white_24dp, R.string.text_editor_nav_forward) {
            navigateToNextCursorPosition()
        }
        updateNavigationHistoryMenuItems()
        addKeyDivider()
        // Editing
        addIconKey(R.drawable.ic_editor_goto_line_24dp, R.string.om_editor_key_tab) {
            insertIfEditable { editor.insertText(" ".repeat(OmCodeLanguage.INDENT), OmCodeLanguage.INDENT) }
        }
        addIconKey(R.drawable.ic_key_indent_24dp, R.string.om_editor_key_indent) { indentLines(unindent = false) }
        addIconKey(R.drawable.ic_key_outdent_24dp, R.string.om_editor_key_outdent) { indentLines(unindent = true) }
        addIconKey(R.drawable.ic_editor_line_endings_24dp, R.string.om_editor_key_enter) {
            insertIfEditable { editor.commitText("\n", true) }
        }
        addKeyDivider()
        addIconKey(R.drawable.ic_undo_24dp, R.string.text_editor_undo) { if (editor.canUndo()) editor.undo() }
        addIconKey(R.drawable.ic_redo_24dp, R.string.text_editor_redo) { if (editor.canRedo()) editor.redo() }
        addIconKey(R.drawable.search_icon_control_normal_24dp, R.string.text_editor_search) { toggleSearchPanel() }
        addKeyDivider()
        // Brackets, quotes and operators (an opening one wraps the selection)
        for (sym in listOf(
            "{", "}", "(", ")", "[", "]", "<", ">", "\"", "'", "=", ":", ";", "/", "\\", "+", "-",
            "*", "%", "!", "?", "&", "|", "@", "#", "$", "~", "^", ",", ".", "_"
        )) {
            addTextKey(sym) { insertSymbol(sym) }
        }
        addKeyDivider()
        addIconKey(R.drawable.ic_key_paste_24dp, R.string.om_editor_key_paste) { pasteClipboardText() }
        addIconKey(R.drawable.select_all_icon_white_24dp, R.string.om_editor_key_select_all) { editor.selectAll() }
        applySymbolBarColors()
    }

    /** Colors of the explorer's bottom bar, so the editor's bar matches the rest of the app. */
    private fun applySymbolBarColors() {
        if (!this::binding.isInitialized) return
        val palette = me.zhanghai.android.files.theme.custom.OpenManagerPalette.from(requireContext())
        binding.symbolBar.setBackgroundColor(palette.bottomBarBg)
        val tint = android.content.res.ColorStateList.valueOf(palette.iconTint)
        val container = binding.symbolContainer
        for (i in 0 until container.childCount) {
            when (val key = container.getChildAt(i)) {
                is ImageButton -> androidx.core.widget.ImageViewCompat.setImageTintList(key, tint)
                is TextView -> key.setTextColor(palette.iconTint)
                else -> key.setBackgroundColor(palette.dividerLineColor)
            }
        }
        if (binding.symbolBar.visibility == View.VISIBLE) {
            runCatching { requireActivity().window.navigationBarColor = palette.bottomBarBg }
        }
    }

    private fun pasteClipboardText() {
        insertIfEditable { editor.pasteText() }
    }

    private inline fun insertIfEditable(action: () -> Unit) {
        if (isReadOnly || !editor.isEditable) return
        action()
    }

    /**
     * A symbol from the bar. An opening bracket or quote also gets its closing one around the
     * selection or after the cursor, as typing does with auto-close on.
     */
    private fun insertSymbol(symbol: String) {
        insertIfEditable {
            val closing = when (symbol) {
                "{" -> "}"
                "(" -> ")"
                "[" -> "]"
                "\"" -> "\""
                "'" -> "'"
                else -> null
            }
            val cursor = editor.cursor
            if (closing != null && editor.props.symbolPairAutoCompletion) {
                if (cursor.isSelected) {
                    val content = editor.text
                    val leftLine = cursor.leftLine
                    val leftColumn = cursor.leftColumn
                    val rightLine = cursor.rightLine
                    val rightColumn = cursor.rightColumn
                    content.beginBatchEdit()
                    try {
                        content.insert(rightLine, rightColumn, closing)
                        content.insert(leftLine, leftColumn, symbol)
                    } finally {
                        content.endBatchEdit()
                    }
                } else {
                    editor.insertText(symbol + closing, symbol.length)
                }
            } else {
                editor.insertText(symbol, symbol.length)
            }
        }
    }

    /** Adds or removes one indentation level on every line of the selection (or the cursor's). */
    private fun indentLines(unindent: Boolean) {
        insertIfEditable {
            val content = editor.text
            val cursor = editor.cursor
            val first = cursor.leftLine
            val last = if (cursor.isSelected && cursor.rightColumn == 0 && cursor.rightLine > first) {
                cursor.rightLine - 1
            } else {
                cursor.rightLine
            }
            val indent = " ".repeat(OmCodeLanguage.INDENT)
            content.beginBatchEdit()
            try {
                for (line in first..last) {
                    if (unindent) {
                        val text = content.getLine(line)
                        var n = 0
                        while (n < OmCodeLanguage.INDENT && n < text.length && text[n] == ' ') n++
                        if (n == 0 && text.isNotEmpty() && text[0] == '\t') n = 1
                        if (n > 0) content.delete(line, 0, line, n)
                    } else {
                        content.insert(line, 0, indent)
                    }
                }
            } finally {
                content.endBatchEdit()
            }
        }
    }

    private var currentImeBottom: Int = 0
    private var currentNavBottom: Int = 0

    private fun setupWindowInsets() {
        // This fragment places every system bar inset itself (status bar above the toolbar, the
        // navigation bar or keyboard under the symbol bar). The app bar and the scrolling frame
        // also add them on their own, which left an empty band of the status bar's height above
        // the toolbar and one of the navigation bar's height under the symbol bar (user report).
        binding.appBarLayout.fitsSystemWindows = false
        ViewCompat.setOnApplyWindowInsetsListener(binding.editorScrollingFrame) { _, insets -> insets }
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val cutouts = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val statusBarTop = maxOf(statusBars.top, cutouts.top)
            val insetLeft = maxOf(navBars.left, cutouts.left)
            val insetRight = maxOf(navBars.right, cutouts.right)

            binding.appBarLayout.updatePadding(left = insetLeft, top = statusBarTop, right = insetRight)
            binding.editorContentLayout.updatePadding(left = insetLeft, right = insetRight)
            updateInsetsFromWindow(insets)
            insets
        }

        ViewCompat.setWindowInsetsAnimationCallback(
            binding.root,
            object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_STOP) {
                override fun onProgress(
                    insets: WindowInsetsCompat,
                    runningAnimations: List<WindowInsetsAnimationCompat>
                ): WindowInsetsCompat {
                    updateInsetsFromWindow(insets)
                    return insets
                }
            }
        )

        binding.root.viewTreeObserver.addOnGlobalLayoutListener(imeLayoutListener)
    }

    // Registered on the window's observer, which outlives this fragment when it is one of several
    // open documents: removed in onDestroyView, and a pending layout pass finds it detached.
    private val imeLayoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        if (!this::binding.isInitialized || !isAdded || view == null) {
            return@OnGlobalLayoutListener
        }
        val insets = ViewCompat.getRootWindowInsets(binding.root)
        if (insets != null) {
            updateInsetsFromWindow(insets)
        } else {
            val r = Rect()
            binding.root.getWindowVisibleDisplayFrame(r)
            val screenHeight = binding.root.rootView.height
            val heightDiff = screenHeight - r.bottom
            val density = binding.root.resources.displayMetrics.density
            val imeBottom = if (heightDiff > (120 * density).toInt()) heightDiff else 0
            if (currentImeBottom != imeBottom) {
                currentImeBottom = imeBottom
                applyBottomBarInsets()
            }
        }
    }

    private fun updateInsetsFromWindow(insets: WindowInsetsCompat) {
        val imeInsetsBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val navInsetsBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            .coerceAtLeast(insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom)
        val isImeVisible = insets.isVisible(WindowInsetsCompat.Type.ime()) || imeInsetsBottom > navInsetsBottom
        var imeBottom = if (isImeVisible && imeInsetsBottom > 0) imeInsetsBottom else 0

        // Fallback display frame check for OEM ROMs
        if (imeBottom == 0 && this::binding.isInitialized) {
            val r = Rect()
            binding.root.getWindowVisibleDisplayFrame(r)
            val screenHeight = binding.root.rootView.height
            val heightDiff = screenHeight - r.bottom
            val density = resources.displayMetrics.density
            if (heightDiff > (120 * density).toInt()) {
                imeBottom = heightDiff
            }
        }

        if (currentImeBottom != imeBottom || currentNavBottom != navInsetsBottom) {
            currentImeBottom = imeBottom
            currentNavBottom = navInsetsBottom
            applyBottomBarInsets()
        }
    }

    private fun applyBottomBarInsets() {
        if (!this::binding.isInitialized) return
        val imeBottom = currentImeBottom
        val navBottom = currentNavBottom
        val baseSearchBottomPadding = (8 * resources.displayMetrics.density).toInt()

        val lp = binding.editorContentLayout.layoutParams as? ViewGroup.MarginLayoutParams
        if (imeBottom > 0) {
            // Soft keyboard is OPEN: lift the entire content layout so symbol bar sits right on top of keyboard
            if (lp != null && lp.bottomMargin != imeBottom) {
                lp.bottomMargin = imeBottom
                binding.editorContentLayout.layoutParams = lp
            }
            binding.symbolBar.setPadding(0, 0, 0, 0)
            binding.searchPanel.setPadding(
                binding.searchPanel.paddingLeft,
                binding.searchPanel.paddingTop,
                binding.searchPanel.paddingRight,
                baseSearchBottomPadding
            )
            binding.editorContainer.setPadding(0, 0, 0, 0)

            editor.post {
                if (this::binding.isInitialized) runCatching { editor.ensureSelectionVisible() }
            }
        } else {
            // Soft keyboard is CLOSED: content layout rests at bottom, pad above navigation bar
            if (lp != null && lp.bottomMargin != 0) {
                lp.bottomMargin = 0
                binding.editorContentLayout.layoutParams = lp
            }
            if (binding.symbolBar.visibility == View.VISIBLE) {
                binding.symbolBar.setPadding(0, 0, 0, navBottom)
                binding.searchPanel.setPadding(
                    binding.searchPanel.paddingLeft,
                    binding.searchPanel.paddingTop,
                    binding.searchPanel.paddingRight,
                    baseSearchBottomPadding
                )
                binding.editorContainer.setPadding(0, 0, 0, 0)
            } else if (binding.searchPanel.visibility == View.VISIBLE) {
                binding.symbolBar.setPadding(0, 0, 0, 0)
                binding.searchPanel.setPadding(
                    binding.searchPanel.paddingLeft,
                    binding.searchPanel.paddingTop,
                    binding.searchPanel.paddingRight,
                    baseSearchBottomPadding + navBottom
                )
                binding.editorContainer.setPadding(0, 0, 0, 0)
            } else {
                binding.symbolBar.setPadding(0, 0, 0, 0)
                binding.searchPanel.setPadding(
                    binding.searchPanel.paddingLeft,
                    binding.searchPanel.paddingTop,
                    binding.searchPanel.paddingRight,
                    baseSearchBottomPadding
                )
                binding.editorContainer.setPadding(0, 0, 0, navBottom)
            }
        }
    }

    private fun keyBackground(): Int {
        val value = android.util.TypedValue()
        requireContext().theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true)
        return value.resourceId
    }

    private fun addTextKey(text: String, onClick: () -> Unit) {
        val density = resources.displayMetrics.density
        val key = TextView(requireContext()).apply {
            this.text = text
            gravity = Gravity.CENTER
            minWidth = (40 * density).toInt()
            setPadding((6 * density).toInt(), 0, (6 * density).toInt(), 0)
            textSize = 17f
            typeface = editorTypeface()
            setBackgroundResource(keyBackground())
            isClickable = true
            isFocusable = true
            contentDescription = text
            setOnClickListener { onClick() }
        }
        binding.symbolContainer.addView(
            key, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
    }

    private var navBackKey: View? = null
    private var navForwardKey: View? = null

    private fun addIconKey(resId: Int, contentDescriptionRes: Int, onClick: () -> Unit): ImageButton {
        val density = resources.displayMetrics.density
        val key = ImageButton(requireContext()).apply {
            setImageResource(resId)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(contentDescriptionRes)
            setBackgroundResource(keyBackground())
            val pad = (10 * density).toInt()
            setPadding(pad, pad, pad, pad)
            setOnClickListener { onClick() }
            // The name of the key on a long press, like the toolbar's buttons.
            androidx.appcompat.widget.TooltipCompat.setTooltipText(this, contentDescription)
        }
        binding.symbolContainer.addView(
            key, LinearLayout.LayoutParams((44 * density).toInt(), ViewGroup.LayoutParams.MATCH_PARENT)
        )
        return key
    }

    /** A thin separator between groups of keys. */
    private fun addKeyDivider() {
        val density = resources.displayMetrics.density
        val divider = View(requireContext())
        binding.symbolContainer.addView(
            divider,
            LinearLayout.LayoutParams((1 * density).coerceAtLeast(1f).toInt(), (20 * density).toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = (4 * density).toInt()
                marginEnd = (4 * density).toInt()
            }
        )
    }

    private fun setupSearchPanel() {
        context?.let { ctx ->
            isSearchCaseSensitive = TextEditorSettings.isSearchCaseSensitive(ctx)
            isSearchWholeWord = TextEditorSettings.isSearchWholeWord(ctx)
            isSearchRegex = TextEditorSettings.isSearchRegex(ctx)
        }

        binding.replaceToggleBtn.setOnClickListener {
            setReplaceRowExpanded(!isReplaceRowExpanded)
        }

        binding.searchEdit.doAfterTextChanged {
            val query = it?.toString().orEmpty()
            binding.searchClearBtn.isVisible = query.isNotEmpty()
            if (!isProgrammaticSearchUpdate && !suppressSearchPersistence && query.isNotEmpty()) {
                context?.let { ctx -> TextEditorSettings.setLastSearchQuery(ctx, query) }
            }
            performSearch(resetCurrent = true)
        }
        binding.replaceEdit.doAfterTextChanged {
            val replacement = it?.toString().orEmpty()
            binding.replaceClearBtn.isVisible = replacement.isNotEmpty()
            if (!isProgrammaticSearchUpdate && !suppressSearchPersistence) {
                context?.let { ctx -> TextEditorSettings.setLastReplaceText(ctx, replacement) }
            }
        }

        binding.searchEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_SEARCH) {
                nextSearchMatch()
                true
            } else {
                false
            }
        }
        binding.replaceEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                replaceCurrentMatch()
                true
            } else {
                false
            }
        }

        binding.searchClearBtn.setOnClickListener {
            binding.searchEdit.text.clear()
        }
        binding.replaceClearBtn.setOnClickListener {
            binding.replaceEdit.text.clear()
        }

        binding.searchPrevBtn.setOnClickListener {
            prevSearchMatch()
        }
        binding.searchNextBtn.setOnClickListener {
            nextSearchMatch()
        }

        // Case Sensitive Toggle
        binding.searchCaseBtn.setOnClickListener {
            isSearchCaseSensitive = !isSearchCaseSensitive
            context?.let { ctx -> TextEditorSettings.setSearchCaseSensitive(ctx, isSearchCaseSensitive) }
            updateSearchOptionButtons()
            performSearch(resetCurrent = true)
        }

        // Whole Word Toggle
        binding.searchWordBtn.setOnClickListener {
            isSearchWholeWord = !isSearchWholeWord
            context?.let { ctx -> TextEditorSettings.setSearchWholeWord(ctx, isSearchWholeWord) }
            updateSearchOptionButtons()
            performSearch(resetCurrent = true)
        }

        // Regex Toggle
        binding.searchRegexBtn.setOnClickListener {
            isSearchRegex = !isSearchRegex
            context?.let { ctx -> TextEditorSettings.setSearchRegex(ctx, isSearchRegex) }
            updateSearchOptionButtons()
            performSearch(resetCurrent = true)
        }

        applySearchPanelTheme(currentTheme)
        setReplaceRowExpanded(true)

        binding.searchCloseBtn.setOnClickListener {
            closeSearchPanel()
        }

        binding.replaceBtn.setOnClickListener {
            replaceCurrentMatch()
        }
        binding.replaceAllBtn.setOnClickListener {
            replaceAllMatches()
        }
    }

    private fun setReplaceRowExpanded(expanded: Boolean) {
        userCollapsedReplace = !expanded
        updateReplaceRowVisibility()
    }

    private fun updateReplaceRowVisibility() {
        isReplaceRowExpanded = !isReadOnly && !userCollapsedReplace
        binding.replaceToggleBtn.isVisible = !isReadOnly
        binding.replaceRow.isVisible = isReplaceRowExpanded
        binding.replaceToggleBtn.rotation = if (isReplaceRowExpanded) 180f else 0f
    }

    private fun updateSearchOptionButtons(colors: EditorSearchBarColors = currentSearchBarColors()) {
        for ((button, active) in arrayOf(
            binding.searchCaseBtn to isSearchCaseSensitive,
            binding.searchWordBtn to isSearchWholeWord,
            binding.searchRegexBtn to isSearchRegex
        )) {
            if (active) {
                button.background = roundedSearchDrawable(colors.accentBg, radiusDp = 6f)
                button.setTextColor(colors.onAccentText)
            } else {
                button.background = roundedSearchDrawable(
                    colors.pillInactiveBg,
                    colors.pillInactiveBorder,
                    radiusDp = 6f
                )
                button.setTextColor(colors.textSecondary)
            }
        }
    }

    private fun toggleSearchPanel() {
        if (binding.searchPanel.visibility == View.VISIBLE) {
            closeSearchPanel()
        } else {
            openSearchPanel()
        }
    }

    private fun openSearchPanel() {
        if (binding.searchEdit.text.isNullOrEmpty() && !suppressSearchPersistence) {
            val savedQuery = context?.let { TextEditorSettings.getLastSearchQuery(it) }.orEmpty()
            val savedReplace = context?.let { TextEditorSettings.getLastReplaceText(it) }.orEmpty()
            isProgrammaticSearchUpdate = true
            try {
                if (savedQuery.isNotEmpty()) {
                    binding.searchEdit.setText(savedQuery)
                }
                if (binding.replaceEdit.text.isNullOrEmpty() && savedReplace.isNotEmpty()) {
                    binding.replaceEdit.setText(savedReplace)
                }
            } finally {
                isProgrammaticSearchUpdate = false
            }
        }
        binding.searchClearBtn.isVisible = !binding.searchEdit.text.isNullOrEmpty()
        binding.replaceClearBtn.isVisible = !binding.replaceEdit.text.isNullOrEmpty()
        if (!binding.searchEdit.text.isNullOrEmpty()) {
            binding.searchEdit.selectAll()
        }
        updateReplaceRowVisibility()
        applySearchPanelTheme(currentTheme)
        binding.searchPanel.visibility = View.VISIBLE
        applyBottomBarInsets()
        binding.searchEdit.requestFocus()
        performSearch(resetCurrent = true)
    }

    private fun closeSearchPanel() {
        binding.searchPanel.visibility = View.GONE
        applyBottomBarInsets()
        runCatching { editor.searcher.stopSearch() }
        binding.searchCountText.text = ""
        binding.searchCountText.isVisible = false
    }

    @Suppress("UNUSED_PARAMETER")
    private fun performSearch(resetCurrent: Boolean) {
        val query = binding.searchEdit.text.toString()
        val searcher = editor.searcher
        if (query.isEmpty()) {
            searcher.stopSearch()
            binding.searchCountText.text = ""
            binding.searchCountText.isVisible = false
            return
        }
        val type = when {
            isSearchRegex -> EditorSearcher.SearchOptions.TYPE_REGULAR_EXPRESSION
            isSearchWholeWord -> EditorSearcher.SearchOptions.TYPE_WHOLE_WORD
            else -> EditorSearcher.SearchOptions.TYPE_NORMAL
        }
        try {
            // Runs in the background; PublishSearchResultEvent brings the count.
            searcher.search(query, EditorSearcher.SearchOptions(type, !isSearchCaseSensitive))
        } catch (e: Throwable) {
            // A regular expression that is still being typed, or one so long and nested (a pasted
            // ad-block list, a877) that compiling it overflows the stack: no matches, no crash.
            searcher.stopSearch()
            binding.searchCountText.text = "0/0"
            binding.searchCountText.isVisible = true
        }
    }

    private fun updateSearchCount() {
        if (!this::binding.isInitialized || binding.searchPanel.visibility != View.VISIBLE) return
        if (binding.searchEdit.text.isNullOrEmpty()) {
            binding.searchCountText.isVisible = false
            return
        }
        val searcher = editor.searcher
        val count = if (searcher.hasQuery()) searcher.matchedPositionCount else 0
        binding.searchCountText.isVisible = true
        if (count <= 0) {
            binding.searchCountText.text = "0/0"
            return
        }
        val current = searcher.currentMatchedPositionIndex
        binding.searchCountText.text = "${(current + 1).coerceAtLeast(1)}/$count"
    }

    private fun nextSearchMatch() {
        val searcher = editor.searcher
        if (!searcher.hasQuery() || searcher.matchedPositionCount <= 0) {
            showToast(getString(R.string.text_editor_no_text_found))
            return
        }
        searcher.gotoNext()
        updateSearchCount()
    }

    private fun prevSearchMatch() {
        val searcher = editor.searcher
        if (!searcher.hasQuery() || searcher.matchedPositionCount <= 0) {
            showToast(getString(R.string.text_editor_no_text_found))
            return
        }
        searcher.gotoPrevious()
        updateSearchCount()
    }

    private fun replaceCurrentMatch() {
        if (isReadOnly) return
        val searcher = editor.searcher
        if (!searcher.hasQuery() || searcher.matchedPositionCount <= 0) {
            showToast(getString(R.string.text_editor_no_text_found))
            return
        }
        if (!searcher.isMatchedPositionSelected) {
            searcher.gotoNext()
            updateSearchCount()
            return
        }
        searcher.replaceCurrentMatch(binding.replaceEdit.text.toString())
        updateSearchCount()
    }

    private fun replaceAllMatches() {
        if (isReadOnly) return
        val searcher = editor.searcher
        if (!searcher.hasQuery()) {
            showToast(getString(R.string.text_editor_no_text_found))
            return
        }
        val count = searcher.matchedPositionCount
        if (count <= 0) {
            showToast(getString(R.string.text_editor_no_text_found))
            return
        }
        searcher.replaceAll(binding.replaceEdit.text.toString()) {
            if (isAdded) {
                updateSearchCount()
                showToast(getString(R.string.text_editor_replaced_count, count))
            }
        }
    }

    // Cursor Navigation History Stack (MT Manager: Posición anterior / Siguiente posición)
    private fun checkRecordCursorJump(newOffset: Int) {
        val diff = abs(newOffset - lastRecordedCursorOffset)
        if (diff > 120) {
            cursorBackStack.addLast(lastRecordedCursorOffset)
            if (cursorBackStack.size > 50) cursorBackStack.removeFirst()
            cursorForwardStack.clear()
            updateNavigationHistoryMenuItems()
        }
        lastRecordedCursorOffset = newOffset
    }

    private fun navigateToPreviousCursorPosition() {
        if (cursorBackStack.isEmpty()) return
        cursorForwardStack.addLast(editor.cursor.left)
        val prev = cursorBackStack.removeLast()
        lastRecordedCursorOffset = prev
        moveCursorToOffset(prev)
        updateNavigationHistoryMenuItems()
        showToast(getString(R.string.text_editor_navigated_back))
    }

    private fun navigateToNextCursorPosition() {
        if (cursorForwardStack.isEmpty()) return
        cursorBackStack.addLast(editor.cursor.left)
        val next = cursorForwardStack.removeLast()
        lastRecordedCursorOffset = next
        moveCursorToOffset(next)
        updateNavigationHistoryMenuItems()
        showToast(getString(R.string.text_editor_navigated_forward))
    }

    private fun moveCursorToOffset(offset: Int) {
        val content = editor.text
        val position = content.indexer.getCharPosition(offset.coerceIn(0, content.length))
        selectAndReveal(position.line, position.column)
    }

    private fun jumpToLine(targetLine: Int) {
        val lineCount = editor.text.lineCount
        if (lineCount <= 0) return
        val line = (targetLine - 1).coerceIn(0, lineCount - 1)
        selectAndReveal(line, 0)
    }

    private fun updateNavigationHistoryMenuItems() {
        for ((key, enabled) in listOf(
            navBackKey to cursorBackStack.isNotEmpty(),
            navForwardKey to cursorForwardStack.isNotEmpty()
        )) {
            key ?: continue
            key.isEnabled = enabled
            key.alpha = if (enabled) 1f else 0.35f
        }
    }

    private fun showSyntaxLanguageDialog() {
        val languages = SyntaxLanguage.entries.toTypedArray()
        val names = languages.map { syntaxName(it) }.toTypedArray()
        val selectedIndex = languages.indexOf(currentLanguage)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.text_editor_syntax_title)
            .setSingleChoiceItems(names, selectedIndex) { dialog, which ->
                val selected = languages[which]
                if (selected != currentLanguage) {
                    currentLanguage = selected
                    viewModel.syntaxLanguage.value = selected
                    applyLanguage()
                    updateSubtitle()
                    requireActivity().invalidateOptionsMenu()
                    showToast(getString(R.string.text_editor_syntax_changed, syntaxName(selected)))
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showThemeSelectorDialog() {
        val themes = EditorTheme.choices(requireContext()).toTypedArray()
        val names = themes.map { it.displayName }.toTypedArray()
        val selectedIndex = themes.indexOf(currentTheme)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.text_editor_theme_title)
            .setSingleChoiceItems(names, selectedIndex) { dialog, which ->
                val chosen = themes[which]
                TextEditorSettings.setTheme(requireContext(), chosen)
                applyTheme(TextEditorSettings.getTheme(requireContext()))
                showToast(getString(R.string.text_editor_theme_changed, chosen.displayName))
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showEncodingDialog() {
        val available = Charset.availableCharsets().values.toList()
        val names = available.map { it.displayName() }.toTypedArray()
        val current = viewModel.encoding.value
        val selectedIndex = available.indexOf(current).coerceAtLeast(0)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.text_editor_encoding)
            .setSingleChoiceItems(names, selectedIndex) { dialog, which ->
                val chosen = available[which]
                viewModel.encoding.value = chosen
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showGotoLineDialog() {
        val totalLines = editor.text.lineCount.coerceAtLeast(1)
        val currentLine = editor.cursor.leftLine + 1
        val input = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.text_editor_goto_line_hint, totalLines)
            setText(currentLine.toString())
            selectAll()
            setPadding(48, 32, 48, 16)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.text_editor_goto_line)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val targetLine = input.text.toString().toIntOrNull()
                if (targetLine != null && targetLine in 1..totalLines) {
                    checkRecordCursorJump(editor.text.getCharIndex(targetLine - 1, 0))
                    jumpToLine(targetLine)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showFileStatsDialog() {
        val fileName = displayName()
        val filePath = viewModel.file.value.toAbsolutePath().toString()
        val sizeBytes = viewModel.fileSize.value
        val formattedSize = "${formatBinaryFileSize(sizeBytes)} ($sizeBytes B)"
        val encodingName = viewModel.encoding.value.displayName()
        val lineEnding = if (viewModel.isCrlf.value) "Windows (CRLF)" else "Unix (LF)"
        val languageName = syntaxName(currentLanguage)
        val content = editor.text
        val lineCount = content.lineCount
        val charCount = content.length
        var nonSpace = 0
        var spaces = 0
        var tabs = 0
        var words = 0
        var inWord = false
        for (line in 0 until lineCount) {
            val text = content.getLine(line)
            for (i in 0 until text.length) {
                val c = text[i]
                if (c.isWhitespace()) {
                    if (c == ' ') spaces++ else if (c == '\t') tabs++
                    inWord = false
                } else {
                    nonSpace++
                    if (!inWord) words++
                    inWord = true
                }
            }
            inWord = false
        }
        val on = getString(R.string.om_text_editor_on)
        val off = getString(R.string.om_text_editor_off)
        val message = """
            ${getString(R.string.file_properties_basic_name)}: $fileName
            ${getString(R.string.om_text_editor_stats_path)}: $filePath
            ${getString(R.string.file_properties_basic_size)}: $formattedSize
            ${getString(R.string.text_editor_encoding)}: $encodingName
            ${getString(R.string.text_editor_line_endings)}: $lineEnding
            ${getString(R.string.text_editor_syntax)}: $languageName
            ${getString(R.string.text_editor_theme)}: ${currentTheme.displayName}
            ${getString(R.string.text_editor_word_wrap)}: ${if (isWordWrap) on else off}
            ${getString(R.string.text_editor_line_numbers)}: ${if (showLineNumbers) on else off}

            ${getString(R.string.om_text_editor_stats_lines)}: $lineCount
            ${getString(R.string.om_text_editor_stats_words)}: $words
            ${getString(R.string.om_text_editor_stats_chars)}: $charCount
            ${getString(R.string.om_text_editor_stats_chars_no_spaces)}: $nonSpace
            ${getString(R.string.om_text_editor_stats_spaces)}: $spaces
            ${getString(R.string.om_text_editor_stats_tabs)}: $tabs
        """.trimIndent()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.text_editor_file_stats)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun toggleAxmlId2Name() {
        val next = !viewModel.axmlId2Name.value
        val apply = {
            context?.let { TextEditorSettings.setAxmlId2Name(it, next) }
            viewModel.setAxmlId2Name(next)
        }
        if (viewModel.isTextChanged.value) {
            MaterialAlertDialogBuilder(requireContext())
                .setMessage(R.string.text_editor_reload_message)
                .setPositiveButton(android.R.string.ok) { _, _ -> apply() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            apply()
        }
    }

    private fun setWordWrap(wrap: Boolean) {
        isWordWrap = wrap
        editor.setWordwrap(wrap, !hasHugeLine)
    }

    /**
     * Spaces as dots and tabs as a line, line ends included (users a222/a223). Control characters
     * (NUL, ESC…) are always drawn as their name in a box by the editor.
     */
    private fun setShowInvisibles(show: Boolean) {
        showInvisibles = show
        editor.nonPrintablePaintingFlags = if (show) {
            CodeEditor.FLAG_DRAW_WHITESPACE_LEADING or CodeEditor.FLAG_DRAW_WHITESPACE_INNER or
                CodeEditor.FLAG_DRAW_WHITESPACE_TRAILING or CodeEditor.FLAG_DRAW_WHITESPACE_FOR_EMPTY_LINE or
                CodeEditor.FLAG_DRAW_LINE_SEPARATOR or CodeEditor.FLAG_DRAW_WHITESPACE_IN_SELECTION
        } else {
            0
        }
        editor.isRenderFunctionCharacters = true
    }

    private fun setLineNumbers(show: Boolean) {
        showLineNumbers = show
        editor.isLineNumberEnabled = show
    }

    private fun toggleReadOnly() {
        if (isReadOnly && refusePartialSave()) return
        setReadOnly(!isReadOnly)
        showToast(getString(if (isReadOnly) R.string.text_editor_read_only_mode_on else R.string.text_editor_edit_mode_on))
    }

    private fun setReadOnly(readOnly: Boolean) {
        isReadOnly = readOnly
        editor.isEditable = !readOnly
        binding.symbolBar.visibility = if (readOnly || !TextEditorSettings.isShowSymbolBar(requireContext())) View.GONE else View.VISIBLE
        if (this::binding.isInitialized) {
            updateReplaceRowVisibility()
        }
        applyBottomBarInsets()
        updateEditModeIcon()
        activity?.invalidateOptionsMenu()
    }

    private fun updateEditModeIcon() {
        if (!this::menuBinding.isInitialized) return
        // The icon shows the current mode (open lock: editing, closed lock: read-only) in the
        // toolbar's color; the old white lock vanished on the light theme (user report).
        menuBinding.toggleEditItem.setIcon(
            if (isReadOnly) R.drawable.ic_editor_lock_24dp else R.drawable.ic_editor_lock_open_24dp
        )
        menuBinding.toggleEditItem.title = getString(
            if (isReadOnly) R.string.text_editor_edit_mode_on else R.string.text_editor_read_only
        )
        menuBinding.readOnlyItem.isChecked = isReadOnly
    }

    private fun setFontSize(sizeSp: Float, showIndicator: Boolean = false) {
        currentFontSizeSp = sizeSp.coerceIn(TextEditorSettings.MIN_FONT_SIZE, TextEditorSettings.MAX_FONT_SIZE)
        if (abs(editor.textSizePx - spToPx(currentFontSizeSp)) > 0.5f) editor.setTextSize(currentFontSizeSp)
        if (showIndicator) showZoomIndicator()
    }

    private fun showZoomIndicator() {
        val percent = (currentFontSizeSp / TextEditorSettings.DEFAULT_FONT_SIZE * 100).toInt()
        val formattedSp = String.format(java.util.Locale.US, "%.1f", currentFontSizeSp)
        binding.zoomIndicator.removeCallbacks(hideZoomIndicatorRunnable)
        binding.zoomIndicator.text = "$formattedSp sp  ($percent%)"
        if (binding.zoomIndicator.visibility != View.VISIBLE) {
            binding.zoomIndicator.alpha = 1f
            binding.zoomIndicator.visibility = View.VISIBLE
        }
    }

    private fun scheduleHideZoomIndicator() {
        binding.zoomIndicator.removeCallbacks(hideZoomIndicatorRunnable)
        binding.zoomIndicator.postDelayed(hideZoomIndicatorRunnable, 1200)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        menuBinding = MenuBinding.inflate(menu, inflater)
        // The ⋮ menu shows its icons, in the menu's own text color (visible on light and dark).
        (menu as? androidx.appcompat.view.menu.MenuBuilder)?.setOptionalIconsVisible(true)
        val iconColor = com.google.android.material.color.MaterialColors.getColor(
            requireContext(), androidx.appcompat.R.attr.colorControlNormal, Color.GRAY
        )
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            if (item.itemId in TOOLBAR_ITEMS) continue
            val icon = item.icon ?: continue
            item.icon = androidx.core.graphics.drawable.DrawableCompat.wrap(icon.mutate()).also {
                androidx.core.graphics.drawable.DrawableCompat.setTint(it, iconColor)
            }
        }
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)
        updateSaveMenuItem()
        updateEncodingMenuItems()
        updateUndoRedoMenuItems()
        updateNavigationHistoryMenuItems()
        updateEditModeIcon()
        menuBinding.previewHtmlItem.isVisible = isHtmlDocument()
        menuBinding.menu.findItem(R.id.action_smali_reference)?.isVisible = currentLanguage == SyntaxLanguage.SMALI
        menuBinding.menu.findItem(R.id.action_translation_mode)?.isVisible = isJsonDocument() && !isDraft
        menuBinding.menu.findItem(R.id.action_translation_mode)?.isEnabled = !isReadOnly
        menuBinding.toggleCommentItem.isEnabled = !isReadOnly
        menuBinding.formatCodeItem.isEnabled = !isReadOnly
        menuBinding.minifyCodeItem.isEnabled = !isReadOnly
        menuBinding.axmlId2NameItem.isVisible = viewModel.isAxml.value
        menuBinding.axmlId2NameItem.isChecked = viewModel.axmlId2Name.value
        menuBinding.wordWrapItem.isChecked = isWordWrap
        menuBinding.lineNumbersItem.isChecked = showLineNumbers
        menuBinding.showInvisiblesItem.isChecked = showInvisibles
        menuBinding.menu.findItem(R.id.action_syntax_highlighting)?.isChecked =
            context?.let { TextEditorSettings.isSyntaxHighlighting(it) } ?: true
        menuBinding.readOnlyItem.isChecked = isReadOnly
        // Undo and redo are keys of the bottom bar: in the menu only while it is hidden (read-only,
        // or turned off in the preferences). Search stays on the toolbar while editing too, as in
        // MT Manager: its bar key is off screen until the bar is scrolled (Telegram report, YAML).
        val barShown = this::binding.isInitialized && binding.symbolBar.visibility == View.VISIBLE
        menuBinding.undoItem.isVisible = !barShown
        menuBinding.redoItem.isVisible = !barShown
        menuBinding.searchItem.isVisible = true
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            // E2E: what the ⋮ menu offers (its popup is not in uiautomator's dump).
            val shown = (0 until menu.size()).map { menu.getItem(it) }
                .filter { it.isVisible }
                .joinToString("|") { it.title.toString() }
            android.util.Log.d("OMEditorMenu", "items=$shown bar=$barShown")
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_save -> {
                save()
                true
            }
            R.id.action_save_as -> {
                if (viewModel.page.value != null) {
                    showToast(R.string.om_text_editor_part_save_as)
                } else if (!refusePartialSave()) {
                    showSaveAsDialog()
                }
                true
            }
            R.id.action_open_files -> {
                (activity as? TextEditorActivity)?.showOpenFiles()
                true
            }
            R.id.action_preview_html -> {
                openHtmlPreview()
                true
            }
            R.id.action_undo -> {
                if (editor.canUndo()) editor.undo()
                true
            }
            R.id.action_redo -> {
                if (editor.canRedo()) editor.redo()
                true
            }
            R.id.action_search -> {
                toggleSearchPanel()
                true
            }
            R.id.action_toggle_edit -> {
                toggleReadOnly()
                true
            }
            R.id.action_syntax -> {
                showSyntaxLanguageDialog()
                true
            }
            R.id.action_smali_reference -> {
                SmaliReference.show(requireContext(), if (isReadOnly) null else { opcode ->
                    insertIfEditable { editor.insertText(opcode, opcode.length) }
                })
                true
            }
            R.id.action_goto_line -> {
                showGotoLineDialog()
                true
            }
            R.id.action_toggle_comment -> {
                toggleCommentSelection()
                true
            }
            R.id.action_translation_mode -> {
                openTranslationMode()
                true
            }
            R.id.action_format_code -> {
                transformCode(minify = false)
                true
            }
            R.id.action_minify_code -> {
                transformCode(minify = true)
                true
            }
            R.id.action_axml_id2name -> {
                toggleAxmlId2Name()
                true
            }
            R.id.action_word_wrap -> {
                item.isChecked = !item.isChecked
                setWordWrap(item.isChecked)
                TextEditorSettings.setWordWrap(requireContext(), item.isChecked)
                true
            }
            R.id.action_line_numbers -> {
                item.isChecked = !item.isChecked
                setLineNumbers(item.isChecked)
                TextEditorSettings.setShowLineNumbers(requireContext(), item.isChecked)
                true
            }
            R.id.action_show_invisibles -> {
                item.isChecked = !item.isChecked
                setShowInvisibles(item.isChecked)
                TextEditorSettings.setShowInvisibles(requireContext(), item.isChecked)
                true
            }
            R.id.action_read_only -> {
                toggleReadOnly()
                true
            }
            R.id.action_theme -> {
                showThemeSelectorDialog()
                true
            }
            R.id.action_syntax_highlighting -> {
                item.isChecked = !item.isChecked
                TextEditorSettings.setSyntaxHighlighting(requireContext(), item.isChecked)
                applyLanguage()
                true
            }
            R.id.action_preferences -> {
                TextEditorPreferencesDialogFragment.show(this)
                true
            }
            R.id.action_file_stats -> {
                showFileStatsDialog()
                true
            }
            R.id.action_read_aloud -> {
                if (binding.searchPanel.visibility == View.VISIBLE) closeSearchPanel()
                readAloud?.start()
                true
            }
            R.id.action_line_endings_lf -> {
                viewModel.setLineEndings(toCrlf = false)
                showToast(getString(R.string.text_editor_line_endings_changed, "Unix (LF)"))
                updateSubtitle()
                true
            }
            R.id.action_line_endings_crlf -> {
                viewModel.setLineEndings(toCrlf = true)
                showToast(getString(R.string.text_editor_line_endings_changed, "Windows (CRLF)"))
                updateSubtitle()
                true
            }
            R.id.action_reload -> {
                onReload()
                true
            }
            R.id.action_encoding -> {
                ensureEncodingSubMenuPopulated()
                // Not consumed, so the (now populated) sub-menu still opens.
                false
            }
            Menu.FIRST -> {
                viewModel.encoding.value = Charset.forName(item.titleCondensed!!.toString())
                true
            }
            else -> super.onOptionsItemSelected(item)
        }

    /** The file this document edits (a scratch file for a new one). */
    val documentPath: Path?
        get() = if (::argsFile.isInitialized) argsFile else args.intent.extraPath

    /** Its name in the window's list of open files. */
    val documentName: String
        get() = if (isDraft) getString(R.string.om_text_editor_untitled)
            else documentPath?.fileName?.toString().orEmpty()

    val isDraftDocument: Boolean
        get() = isDraft

    val hasUnsavedChanges: Boolean
        get() = ::argsFile.isInitialized && viewModel.isTextChanged.value

    /** Closes this document, asking first when its text is not saved (as back does). */
    fun requestClose() {
        updateBackCallback()
        if (::onBackPressedCallback.isInitialized && onBackPressedCallback.isEnabled) {
            onBackPressedCallback.handleOnBackPressed()
        } else {
            finish()
        }
    }

    fun goToLine(line: Int) {
        if (!this::binding.isInitialized) return
        // A file opened in parts: the line may be in another part (a search result deep in a big
        // log); with unsaved edits in this part, stay in it.
        if (viewModel.page.value != null && !viewModel.isTextChanged.value) {
            viewModel.loadFileLine(line)
            return
        }
        editor.post { if (this::binding.isInitialized) jumpToLine(line) }
    }

    fun hideKeyboard() {
        val view = view ?: return
        val imm = requireContext().getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    /** Back asks about unsaved text only for the document on screen. */
    private fun updateBackCallback() {
        if (!::onBackPressedCallback.isInitialized) return
        onBackPressedCallback.isEnabled = !isHidden && viewModel.isTextChanged.value
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        updateBackCallback()
        if (hidden || view == null) return
        // Shown again in the window: its toolbar, title and colors are the window's again.
        val activity = requireActivity() as AppCompatActivity
        activity.setSupportActionBar(binding.toolbar)
        activity.supportActionBar?.setDisplayHomeAsUpEnabled(true)
        updateTitle()
        updateSubtitle()
        applyTheme(currentTheme)
        activity.invalidateOptionsMenu()
    }

    fun onSupportNavigateUp(): Boolean {
        if (binding.searchPanel.visibility == View.VISIBLE) {
            closeSearchPanel()
            return true
        }
        if (onBackPressedCallback.isEnabled) {
            onBackPressedCallback.handleOnBackPressed()
            return true
        }
        return false
    }

    override fun finish() {
        if (isDraft && ::argsFile.isInitialized) TextEditorActivity.deleteDraft(argsFile)
        val activity = requireActivity()
        // Other files open in this window: only this one closes.
        if ((activity as? TextEditorActivity)?.closeDocument(this) == true) return
        // A file sent by another app goes back to the explorer (to keep or copy it).
        (activity as? me.zhanghai.android.files.app.AppActivity)?.leaveToIncomingFile() ?: activity.finish()
    }

    private fun onEncodingChanged(encoding: Charset) {
        updateEncodingMenuItems()
        updateSubtitle()
    }

    private fun ensureEncodingSubMenuPopulated() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        val encodingSubMenu = menuBinding.encodingSubMenu
        if (encodingSubMenu.size() > 0) {
            return
        }
        for ((charsetName, charset) in Charset.availableCharsets()) {
            encodingSubMenu.add(Menu.NONE, Menu.FIRST, Menu.NONE, charset.displayName())
                .titleCondensed = charsetName
        }
        encodingSubMenu.setGroupCheckable(Menu.NONE, true, true)
        updateEncodingMenuItems()
    }

    private fun updateEncodingMenuItems() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        val charsetName = viewModel.encoding.value.name()
        val charsetItem = menuBinding.encodingSubMenu.children
            .find { it.titleCondensed == charsetName }
        charsetItem?.isChecked = true
    }

    private fun updateUndoRedoMenuItems() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        if (!this::binding.isInitialized) return
        menuBinding.undoItem.isEnabled = editor.canUndo()
        menuBinding.redoItem.isEnabled = editor.canRedo()
    }

    private fun onTextStateChanged(state: DataState<CharSequence>) {
        updateTitle()
        when (state) {
            is DataState.Loading -> {
                binding.progress.fadeInUnsafe()
                binding.errorPanel.fadeOutUnsafe()
                binding.editorContainer.visibility = View.VISIBLE
                binding.codeEditor.fadeOutUnsafe()
            }
            is DataState.Success -> {
                binding.progress.fadeOutUnsafe()
                binding.errorPanel.fadeOutUnsafe()
                binding.editorContainer.visibility = View.VISIBLE
                binding.codeEditor.fadeInUnsafe()
                if (viewModel.isPartial.value && !isReadOnly) setReadOnly(true)
                if (viewModel.page.value?.isWritable == false && !isReadOnly) setReadOnly(true)
                if (viewModel.isAbx.value) {
                    if (!isReadOnly) setReadOnly(true)
                    if (currentLanguage != SyntaxLanguage.XML) {
                        currentLanguage = SyntaxLanguage.XML
                        viewModel.syntaxLanguage.value = SyntaxLanguage.XML
                        applyLanguage()
                    }
                    updateSubtitle()
                } else if (viewModel.isAxml.value) {
                    if (currentLanguage != SyntaxLanguage.XML) {
                        currentLanguage = SyntaxLanguage.XML
                        viewModel.syntaxLanguage.value = SyntaxLanguage.XML
                        applyLanguage()
                    }
                    activity?.invalidateOptionsMenu()
                    updateSubtitle()
                }
                val retained = viewModel.retainedContent as? io.github.rosemoe.sora.text.Content
                if (retained != null) {
                    // Same document after a rotation: keep the edits and the undo history.
                    viewModel.retainedContent = null
                    isSettingText = true
                    editor.setText(retained, true, null)
                    isSettingText = false
                    viewModel.retainedSelection?.let { restoreSelection(it[0], it[1]) }
                    viewModel.retainedSelection = null
                } else if (!viewModel.isTextChanged.value) {
                    val loaded = state.data as? TextEditorViewModel.LoadedText
                    if (loaded != null && loaded.isReleased) {
                        // The view came back without its kept copy: read the file again.
                        viewModel.reload()
                        return
                    }
                    val newText = loaded?.text ?: state.data
                    // A line of hundreds of thousands of characters (minified JSON, a238): sora's
                    // basic display mode measures it char by char (the normal mode re-measures the
                    // rest of the line for every wrapped row, so wrapping never finished). Only the
                    // huge lines themselves go uncolored (a861).
                    val longest = loaded?.longestLine ?: longestLine(newText)
                    val huge = longest > HUGE_LINE_CHARS
                    val basicDisplay = huge || newText.length > 2 * 1024 * 1024
                    if (editor.isBasicDisplayMode != basicDisplay) editor.isBasicDisplayMode = basicDisplay
                    editor.isBlockLineEnabled =
                        !PerformanceModeManager.isEnabled && !huge && newText.length <= 1_000_000
                    if (huge != hasHugeLine) {
                        hasHugeLine = huge
                        applyLanguage()
                    }
                    // Word wrap of a huge line is laid out in the background (3.6.0); only a huge
                    // line in text too big to open in parts (inside an archive, over SAF) skips it.
                    val effectiveWrap = if (longest > AUTO_DISABLE_WRAP_LINE_CHARS &&
                        newText.length > TextEditorViewModel.AUTO_PAGE_THRESHOLD
                    ) {
                        if (isWordWrap && this::menuBinding.isInitialized) {
                            menuBinding.wordWrapItem.isChecked = false
                        }
                        false
                    } else {
                        isWordWrap
                    }
                    setWordWrap(effectiveWrap)
                    if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                        android.util.Log.d("OMEditor", "longest line=$longest huge=$huge")
                    }
                    try {
                        setText(newText)
                    } catch (e: Throwable) {
                        // The editor could not take the text (out of memory, a layout error on a
                        // strange file): say so on screen, never close the app.
                        isSettingText = false
                        viewModel.releaseLoaded()
                        try { editor.setText("") } catch (_: Throwable) {}
                        showLoadError(
                            if (e is OutOfMemoryError) {
                                TextEditorViewModel.FileTooLargeException(
                                    viewModel.fileSize.value, TextEditorViewModel.maxFileSize
                                )
                            } else {
                                e
                            }
                        )
                        return
                    }
                    if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                        // E2E: a file opened in parts goes to the given part (1-based) first; the
                        // edit below is then made in that part.
                        val demoPart = args.intent.getIntExtra("DEMO_PART", 0)
                        if (demoPart > 0 && viewModel.page.value != null) {
                            args.intent.removeExtra("DEMO_PART")
                            openPart(demoPart - 1)
                            return
                        }
                    }
                    if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                        // E2E: an edit made in the loaded text, saved by tapping Save.
                        val intent = args.intent
                        val from = intent.getStringExtra("DEMO_REPLACE_FROM")
                        val to = intent.getStringExtra("DEMO_REPLACE_TO")
                        if (from != null && to != null) {
                            intent.removeExtra("DEMO_REPLACE_FROM")
                            val current = editor.text.toString()
                            android.util.Log.d("OMEditor", "demo replace found=${current.contains(from)}")
                            if (current.contains(from)) {
                                editor.setText(current.replace(from, to))
                                viewModel.isTextChanged.value = true
                            }
                        }
                    }
                    // The editor copied it: the bytes and the decoded text are not needed any more.
                    viewModel.releaseLoaded()
                    pendingRestore?.let { restoreSelection(it[0], it[1]) }
                    pendingRestore = null
                    val lineInPart = viewModel.takeLineInPart()
                    if (lineInPart > 0) {
                        editor.post { if (this::binding.isInitialized) jumpToLine(lineInPart) }
                    }
                    val gotoLine = args.intent.getIntExtra("EXTRA_GOTO_LINE", -1)
                    if (gotoLine > 0) {
                        args.intent.removeExtra("EXTRA_GOTO_LINE")
                        goToLine(gotoLine)
                    }
                }
                updateUndoRedoMenuItems()
                updateSubtitle()
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    // E2E: how the text is laid out (wrapped rows per line), and later for long
                    // texts whose wrapped layout is built in the background.
                    val shownAt = android.os.SystemClock.uptimeMillis()
                    for (delay in longArrayOf(1500, 5000, 15000)) {
                        editor.postDelayed({
                            if (this::binding.isInitialized) {
                                android.util.Log.d(
                                    "OMEditor",
                                    "layout lines=${editor.text.lineCount} rows=${editor.layout.rowCount} " +
                                        "wrap=${editor.isWordwrap} width=${editor.width} " +
                                        "chars=${editor.text.length} layingOut=${editor.isLayingOut} " +
                                        "t=${android.os.SystemClock.uptimeMillis() - shownAt}"
                                )
                            }
                        }, delay)
                    }
                }
            }
            is DataState.Error -> showLoadError(state.throwable)
        }
    }

    private fun showLoadError(throwable: Throwable) {
        throwable.printStackTrace()
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d("OMEditor", "load error ${throwable.javaClass.simpleName}: ${throwable.message}")
        }
        binding.progress.fadeOutUnsafe()
        binding.errorText.text = describeLoadError(throwable)
        showLoadErrorActions(throwable)
        binding.editorContainer.visibility = View.INVISIBLE
        binding.errorPanel.fadeInUnsafe()
        binding.codeEditor.fadeOutUnsafe()
    }

    private fun restoreSelection(line: Int, column: Int) {
        val content = editor.text
        if (content.lineCount == 0) return
        val l = line.coerceIn(0, content.lineCount - 1)
        val c = column.coerceIn(0, content.getColumnCount(l))
        editor.post { if (this::binding.isInitialized) selectAndReveal(l, c) }
    }

    /**
     * A file over the limit is not a dead end: open it in the HEX editor (any size, with text
     * search), or read its first part here without being able to save it.
     */
    private fun showLoadErrorActions(throwable: Throwable) {
        val tooLarge = throwable is TextEditorViewModel.FileTooLargeException && !isDraft
        binding.errorOpenHexButton.visibility = if (tooLarge) View.VISIBLE else View.GONE
        // Already partial and still too big for this phone's memory: only the HEX editor is left.
        val canOpenPartial = tooLarge && !viewModel.isPartial.value
        binding.errorOpenPartialButton.visibility = if (canOpenPartial) View.VISIBLE else View.GONE
        if (!tooLarge) return
        binding.errorOpenPartialButton.text = getString(
            R.string.om_text_editor_open_partial,
            formatBinaryFileSize(TextEditorViewModel.maxFileSize, short = true)
        )
        binding.errorOpenHexButton.setOnClickListener {
            me.zhanghai.android.files.viewer.hex.HexEditorActivity.start(requireContext(), argsFile)
            if ((activity as? TextEditorActivity)?.closeDocument(this) != true) requireActivity().finish()
        }
        binding.errorOpenPartialButton.setOnClickListener { viewModel.loadPartial() }
    }

    /** Saving a partial view would cut the file, so it is refused. */
    private fun refusePartialSave(): Boolean {
        if (viewModel.isAbx.value) {
            // Saved as text it would no longer be the binary file Android reads.
            showToast(R.string.om_text_editor_abx_read_only)
            return true
        }
        if (viewModel.page.value?.isWritable == false) {
            showToast(R.string.om_text_editor_part_read_only)
            return true
        }
        if (!viewModel.isPartial.value) return false
        showToast(R.string.om_text_editor_partial_read_only)
        return true
    }

    /** Part to open once the running save of this part has finished. */
    private var pendingPartAfterSave: Int? = null

    private fun setupPartBar() {
        binding.partPrevButton.setOnClickListener { viewModel.page.value?.let { goToPart(it.index - 1) } }
        binding.partNextButton.setOnClickListener { viewModel.page.value?.let { goToPart(it.index + 1) } }
        binding.partLabel.setOnClickListener { showGoToPartDialog() }
        androidx.appcompat.widget.TooltipCompat.setTooltipText(
            binding.partPrevButton, binding.partPrevButton.contentDescription
        )
        androidx.appcompat.widget.TooltipCompat.setTooltipText(
            binding.partNextButton, binding.partNextButton.contentDescription
        )
    }

    private fun updatePartBar(page: TextEditorViewModel.Page?) {
        if (!this::binding.isInitialized) return
        binding.partBar.visibility = if (page != null) View.VISIBLE else View.GONE
        updateSubtitle()
        if (page == null) return
        val ctx = requireContext()
        binding.partLabel.text = getString(
            R.string.om_text_editor_part_status,
            page.index + 1,
            page.count,
            formatBinaryFileSize(page.start, short = true),
            formatBinaryFileSize(page.end, short = true),
            formatBinaryFileSize(page.fileSize, short = true)
        )
        val palette = me.zhanghai.android.files.theme.custom.OpenManagerPalette.from(ctx)
        binding.partBar.setBackgroundColor(palette.bottomBarBg)
        binding.partLabel.setTextColor(palette.iconTint)
        val tint = android.content.res.ColorStateList.valueOf(palette.iconTint)
        for ((button, enabled) in listOf(
            binding.partPrevButton to (page.index > 0),
            binding.partNextButton to (page.index < page.count - 1)
        )) {
            androidx.core.widget.ImageViewCompat.setImageTintList(button, tint)
            button.isEnabled = enabled
            button.alpha = if (enabled) 1f else 0.35f
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d(
                "OMEditorPart",
                "part=${page.index + 1}/${page.count} start=${page.start} end=${page.end} size=${page.fileSize} " +
                    "writable=${page.isWritable} heapMb=${Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) shr 20 }}"
            )
        }
    }

    /** Opens part [index], asking first when this part has unsaved edits (MT Manager). */
    private fun goToPart(index: Int) {
        val page = viewModel.page.value ?: return
        if (index !in 0 until page.count || index == page.index) return
        if (!viewModel.isTextChanged.value) {
            openPart(index)
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setMessage(R.string.om_text_editor_part_unsaved)
            .setPositiveButton(R.string.save) { _, _ ->
                pendingPartAfterSave = index
                save()
                if (viewModel.writeFileState.value !is ActionState.Running) pendingPartAfterSave = null
            }
            .setNegativeButton(R.string.discard) { _, _ -> openPart(index) }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    private fun openPart(index: Int) {
        viewModel.isTextChanged.value = false
        pendingRestore = null
        viewModel.loadPart(index)
    }

    private fun showGoToPartDialog() {
        val page = viewModel.page.value ?: return
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.om_text_editor_part_go_to_hint, page.count)
            setText((page.index + 1).toString())
            selectAll()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = android.widget.FrameLayout(ctx).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.om_text_editor_part_go_to)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                input.text.toString().toIntOrNull()?.let { goToPart((it - 1).coerceIn(0, page.count - 1)) }
            }
            .setNeutralButton(R.string.om_text_editor_part_size) { _, _ -> showPartSizeDialog() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    private fun showPartSizeDialog() {
        val ctx = requireContext()
        val sizes = TextFilePages.PART_SIZES
        val current = sizes.indexOf(TextEditorSettings.getPartSize(ctx))
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.om_text_editor_part_size)
            .setSingleChoiceItems(sizes.map { formatBinaryFileSize(it, short = true) }.toTypedArray(), current) { dialog, which ->
                dialog.dismiss()
                if (which == current) return@setSingleChoiceItems
                if (viewModel.isTextChanged.value) {
                    // Cut again, the unsaved edits of this part would be lost.
                    showToast(R.string.om_text_editor_part_unsaved)
                    return@setSingleChoiceItems
                }
                TextEditorSettings.setPartSize(ctx, sizes[which])
                viewModel.reloadAtSameOffset()
            }
            .show()
    }

    private fun describeLoadError(throwable: Throwable): String {
        val ctx = requireContext()
        if (throwable is TextEditorViewModel.ArchiveGoneException) {
            return getString(R.string.om_archive_gone_format, throwable.archive.substringAfterLast('/'))
        }
        return if (throwable is TextEditorViewModel.FileTooLargeException) {
            getString(
                R.string.om_text_editor_too_large,
                formatBinaryFileSize(throwable.size),
                formatBinaryFileSize(throwable.maxSize)
            )
        } else {
            getString(
                R.string.om_text_editor_open_failed,
                throwable.localizedMessage?.takeIf { it.isNotBlank() } ?: throwable.javaClass.simpleName
            )
        }
    }

    private var hasWarnedLargeFile = false
    private fun checkLargeFileSize() {
        val size = viewModel.fileSize.value
        if (size > 3 * 1024 * 1024L && !hasWarnedLargeFile) {
            hasWarnedLargeFile = true
            showToast(getString(R.string.text_editor_large_file_warning, formatBinaryFileSize(size)))
        }
    }

    private fun setText(text: CharSequence?) {
        isSettingText = true
        editor.setText(text ?: "")
        isSettingText = false
        context?.let {
            logColors(it, text?.length ?: 0)
        }
        viewModel.isTextChanged.value = false
    }

    private fun onIsTextChangedChanged(changed: Boolean) {
        (activity as? TextEditorActivity)?.onDocumentStateChanged()
        updateTitle()
        updateSubtitle()
        updateSaveMenuItem()
    }

    private fun updateTitle() {
        if (isHidden) return
        val fileName = displayName()
        val changed = viewModel.isTextChanged.value
        requireActivity().title = getString(
            if (changed) {
                R.string.text_editor_title_changed_format
            } else {
                R.string.text_editor_title_format
            }, fileName
        )
    }

    private fun onReload() {
        if (viewModel.isTextChanged.value) {
            ConfirmReloadDialogFragment.show(this)
        } else {
            reload()
        }
    }

    override fun reload() {
        viewModel.isTextChanged.value = false
        closeSearchPanel()
        cursorBackStack.clear()
        cursorForwardStack.clear()
        updateNavigationHistoryMenuItems()
        viewModel.reload()
    }

    /** Set by Save in the close dialog: leave once the file is written (not on an error). */
    private var closeAfterSave = false

    override fun saveAndClose() {
        // A draft goes through Save as and then continues in the new file, as with Save.
        closeAfterSave = !isDraft
        save()
        if (viewModel.writeFileState.value !is ActionState.Running) closeAfterSave = false
    }

    private fun save() {
        if (refusePartialSave()) return
        if (isDraft) {
            showSaveAsDialog()
            return
        }
        if (DeadManProtectionManager.isDfrootProtectionActive(requireContext()) &&
            DeadManProtectionManager.isProtectedFromModification(argsFile)
        ) {
            DeadManProtectionManager.showDirtyFlagProtectionDialog(requireActivity())
            return
        }
        performSave()
    }

    private fun performSave() {
        val text = editor.text.toString()
        viewModel.writeFile(argsFile, text, requireContext())
    }

    /** Name and folder for a new document, or a copy of this file somewhere else. */
    private fun showSaveAsDialog() {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val currentParent: Path? = if (isDraft) null else argsFile.parent
        val startFolder = when {
            currentParent != null -> currentParent.toString()
            else -> args.intent.getStringExtra(TextEditorActivity.EXTRA_TARGET_DIR)
                ?: android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOCUMENTS
                ).absolutePath
        }
        val startName = if (isDraft) getString(R.string.om_text_editor_new_file_name) else argsFile.fileName.toString()
        fun field(hint: Int, value: String) = com.google.android.material.textfield.TextInputLayout(ctx).apply {
            this.hint = getString(hint)
            addView(com.google.android.material.textfield.TextInputEditText(context).apply {
                setText(value)
                isSingleLine = true
            })
        }
        val nameField = field(R.string.om_text_editor_save_as_name, startName)
        val folderField = field(R.string.om_text_editor_save_as_folder, startFolder)
        val content = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (22 * density).toInt()
            setPadding(pad, (8 * density).toInt(), pad, 0)
            addView(nameField)
            addView(folderField)
        }
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.om_text_editor_save_as)
            .setView(content)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            // Select the name without its extension, ready to type over.
            nameField.editText?.let { edit ->
                val dot = startName.lastIndexOf('.')
                edit.requestFocus()
                edit.setSelection(0, if (dot > 0) dot else startName.length)
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameField.editText?.text?.toString()?.trim().orEmpty()
                val folder = folderField.editText?.text?.toString()?.trim().orEmpty()
                nameField.error = null
                folderField.error = null
                if (name.isEmpty() || name.contains('/') || name == "." || name == "..") {
                    nameField.error = getString(R.string.om_text_editor_save_as_name_invalid)
                    return@setOnClickListener
                }
                val parent: Path = if (currentParent != null && folder == currentParent.toString()) {
                    currentParent
                } else {
                    val dir = java.io.File(folder)
                    if (!dir.isDirectory) {
                        folderField.error = getString(R.string.om_text_editor_save_as_folder_missing)
                        return@setOnClickListener
                    }
                    java8.nio.file.Paths.get(dir.absolutePath)
                }
                val target = parent.resolve(name)
                dialog.dismiss()
                if (target == argsFile) {
                    performSave()
                    return@setOnClickListener
                }
                val exists = target.isLinuxPath && target.toFile().exists()
                if (exists) {
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                        .setMessage(getString(R.string.om_text_editor_save_as_exists, name))
                        .setPositiveButton(R.string.om_text_editor_replace) { _, _ -> saveTo(target) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    saveTo(target)
                }
            }
        }
        dialog.show()
    }

    private fun saveTo(target: Path) {
        if (DeadManProtectionManager.isDfrootProtectionActive(requireContext()) &&
            DeadManProtectionManager.isProtectedFromModification(target)
        ) {
            DeadManProtectionManager.showDirtyFlagProtectionDialog(requireActivity())
            return
        }
        viewModel.writeFile(target, editor.text.toString(), requireContext())
    }

    /** Saved under another name: continue in that file (and drop the draft). */
    private fun continueIn(target: Path) {
        val activity = requireActivity()
        val intent = Intent(activity, TextEditorActivity::class.java).apply { extraPath = target }
        val window = activity as? TextEditorActivity
        if (window != null && window.documentCount > 1) {
            // Other files are open here: the new one takes this one's place in the list.
            if (isDraft) TextEditorActivity.deleteDraft(argsFile)
            window.openDocument(intent)
            window.closeDocument(this)
            return
        }
        startActivity(intent)
        if (isDraft) TextEditorActivity.deleteDraft(argsFile)
        activity.finish()
    }

    private fun onWriteFileStateChanged(state: ActionState<Pair<Path, String>, Unit>) {
        when (state) {
            is ActionState.Ready, is ActionState.Running -> updateSaveMenuItem()
            is ActionState.Success -> {
                if (state.argument.first != argsFile) {
                    showToast(R.string.text_editor_save_success)
                    viewModel.finishWritingFile()
                    viewModel.isTextChanged.value = false
                    continueIn(state.argument.first)
                    return
                }
                showToast(R.string.text_editor_save_success)
                viewModel.finishWritingFile()
                // Typed while it was being written: those edits are not in the file yet.
                if (viewModel.isSavedTextCurrent) viewModel.isTextChanged.value = false
                updateSubtitle()
                pendingPartAfterSave?.let { part ->
                    pendingPartAfterSave = null
                    if (!viewModel.isTextChanged.value) openPart(part)
                }
                val written = viewModel.lastArchiveWrite.value
                if (written != null && written.isApk) {
                    viewModel.lastArchiveWrite.value = null
                    // The APK changed: its signature no longer matches (MT Manager asks too).
                    offerToSignApk(written)
                }
                if (closeAfterSave) {
                    closeAfterSave = false
                    finish()
                }
            }
            is ActionState.Error -> {
                closeAfterSave = false
                pendingPartAfterSave = null
                val compile = state.throwable as? me.zhanghai.android.files.viewer.dex.DexSmaliEditing.CompileException
                if (compile != null) {
                    viewModel.finishWritingFile()
                    showSmaliCompileError(compile)
                    return
                }
                me.zhanghai.android.files.app.CrashHandler.logHandledException(state.throwable, "TextEditorSave")
                val reason = state.throwable.message
                showToast(
                    if (reason.isNullOrBlank()) {
                        getString(R.string.om_text_editor_save_permission_denied)
                    } else {
                        getString(R.string.om_text_editor_save_failed_format, reason)
                    }
                )
                viewModel.finishWritingFile()
            }
        }
    }

    /** The smali of a DEX class did not compile: smali's messages, and a jump to the first line. */
    private fun showSmaliCompileError(error: me.zhanghai.android.files.viewer.dex.DexSmaliEditing.CompileException) {
        val activity = activity ?: return
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.i("OMDex", "Compile failed line=${error.line}: ${error.message?.lineSequence()?.firstOrNull()}")
        }
        val builder = com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.dex_compile_failed)
            .setMessage(error.message)
            .setNegativeButton(R.string.close, null)
        if (error.line > 0) {
            builder.setPositiveButton(getString(R.string.om_dex_go_to_line_format, error.line)) { _, _ ->
                if (this::binding.isInitialized) jumpToLine(error.line)
            }
        }
        builder.show()
    }

    private fun offerToSignApk(written: me.zhanghai.android.files.provider.archive.ArchiveWriteBack.Result) {
        val activity = activity ?: return
        com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.om_archive_saved_apk_title)
            .setMessage(getString(R.string.om_archive_saved_apk_message, written.entryName, written.archive.name))
            .setPositiveButton(R.string.om_archive_sign_now) { _, _ ->
                me.zhanghai.android.files.filelist.ApkSignerHelper.signApk(
                    activity, java8.nio.file.Paths.get(written.archive.absolutePath)
                )
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun updateSaveMenuItem() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        menuBinding.saveItem.isEnabled = viewModel.writeFileState.value.isReady && viewModel.isTextChanged.value
    }

    private fun isHtmlDocument(): Boolean {
        if (currentLanguage == SyntaxLanguage.HTML) return true
        val ext = argsFile.fileName?.toString()?.substringAfterLast('.', "")
            ?.lowercase(java.util.Locale.ROOT).orEmpty()
        return ext in me.zhanghai.android.files.viewer.html.HtmlViewerActivity.EXTENSIONS
    }

    private fun openHtmlPreview() {
        val ctx = context ?: return
        if (viewModel.isTextChanged.value || isDraft) {
            val previewFile = java.io.File(ctx.cacheDir, "om_html_preview.html")
            runCatching { previewFile.writeText(editor.text.toString(), Charsets.UTF_8) }
                .onFailure {
                    showToast(R.string.om_html_open_failed)
                    return
                }
            val baseDirUri = if (!isDraft && argsFile.isLinuxPath) {
                argsFile.parent?.toFile()?.let { android.net.Uri.fromFile(it).toString().trimEnd('/') + "/" }
            } else {
                null
            }
            me.zhanghai.android.files.viewer.html.HtmlViewerActivity.startPreview(
                ctx, argsFile, previewFile.absolutePath, baseDirUri
            )
        } else {
            me.zhanghai.android.files.viewer.html.HtmlViewerActivity.start(ctx, argsFile)
        }
    }

    private val floatingMenuHost = object : OmTextActionWindow.Host {
        override fun enabledActions(): Set<String> =
            TextEditorSettings.getFloatingActions(requireContext())

        override fun hiddenBaseActions(): Set<String> =
            TextEditorSettings.getHiddenBaseActions(requireContext())

        override fun canToggleComment(): Boolean =
            !isReadOnly && CodeFormatter.toggleComment(listOf("x"), currentLanguage) != null

        override fun toggleComment() = toggleCommentSelection()

        override fun share(text: String) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text)
            startTextIntent(Intent.createChooser(send, getString(R.string.om_editor_action_share)))
        }

        override fun translate(text: String) {
            // Translators (Google Translate, DeepL…) take selected text the way Android's own
            // selection menu passes it.
            val process = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
                .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
                .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            startTextIntent(
                Intent.createChooser(process, getString(R.string.om_editor_action_translate))
            )
        }

        override fun openLink(url: String) {
            startTextIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }

        override fun runPluginAction(
            plugin: me.zhanghai.android.files.extensions.OmPluginManifest,
            action: me.zhanghai.android.files.extensions.OmPluginAction,
            text: String
        ) {
            val ctx = context ?: return
            val cursor = editor.cursor
            val selLeftLine = cursor.leftLine
            val selLeftCol = cursor.leftColumn
            val selRightLine = cursor.rightLine
            val selRightCol = cursor.rightColumn
            val hadSelection = cursor.isSelected && !isReadOnly && editor.isEditable
            if (action.runner.kind == me.zhanghai.android.files.extensions.OmRunnerKind.HTTP_TRANSLATE) {
                val replaceSelection: (String) -> Unit = { output ->
                    runCatching {
                        editor.text.replace(selLeftLine, selLeftCol, selRightLine, selRightCol, output)
                    }
                }
                showPluginTranslation(action, text, replaceSelection.takeIf { hadSelection })
                return
            }
            showToast("${action.title}…")
            viewLifecycleOwner.lifecycleScope.launch {
                val res = me.zhanghai.android.files.extensions.OmActionExecutor
                    .runEditorSelectionAction(ctx, action, text)
                if (!isAdded) return@launch
                res.onSuccess { output ->
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(action.title)
                        .setMessage(output)
                        .apply {
                            if (hadSelection) {
                                setPositiveButton(R.string.om_ext_translate_replace) { _, _ ->
                                    runCatching {
                                        editor.text.replace(selLeftLine, selLeftCol, selRightLine, selRightCol, output)
                                    }
                                }
                            }
                        }
                        .setNeutralButton(R.string.copy) { _, _ ->
                            val cm = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText(action.title, output))
                            showToast(R.string.docx_text_copied)
                        }
                        .setNegativeButton(R.string.close, null)
                        .show()
                }.onFailure { err ->
                    showToast(getString(R.string.om_ext_translate_error_format, err.message ?: err.toString()))
                }
            }
        }

    }

    /**
     * The translation of [source] by a plugin, with a pill to change the target language on the
     * spot. The language is remembered, and the ones already translated here come back at once.
     * [onReplace] is null when the text can not be written back.
     */
    private fun showPluginTranslation(
        action: me.zhanghai.android.files.extensions.OmPluginAction,
        source: String,
        onReplace: ((String) -> Unit)?
    ) {
        val languages = me.zhanghai.android.files.extensions.OmTranslateLanguages
        val ctx = requireContext()
        val accent = me.zhanghai.android.files.theme.custom.OpenManagerPalette.from(ctx).accentColor
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val options = languages.optionsFor(action.runner.defaultTargetLang)
        var target = languages.load(ctx, action.runner.defaultTargetLang)
        val translations = HashMap<String, String>()
        var job: Job? = null

        val pill = TextView(ctx).apply {
            textSize = 13f
            setTextColor(accent)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(40)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            val outline = GradientDrawable().apply {
                cornerRadius = 20 * density
                setStroke(dp(1), accent)
            }
            val mask = GradientDrawable().apply {
                cornerRadius = 20 * density
                setColor(Color.WHITE)
            }
            val ripple = ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 0x33))
            background = android.graphics.drawable.RippleDrawable(ripple, outline, mask)
        }
        val result = TextView(ctx).apply {
            textSize = 16f
            setTextIsSelectable(true)
            setPadding(0, dp(12), 0, dp(4))
        }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), 0)
            addView(pill, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            // The weight only shrinks it: a long translation scrolls and the pill stays in place.
            addView(android.widget.ScrollView(ctx).apply { addView(result) }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ))
        }
        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle(action.title)
            .setView(content)
            .setNeutralButton(R.string.copy) { _, _ ->
                val output = translations[target] ?: return@setNeutralButton
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText(action.title, output))
                showToast(R.string.docx_text_copied)
            }
            .setNegativeButton(R.string.close, null)
        if (onReplace != null) {
            builder.setPositiveButton(R.string.om_ext_translate_replace) { _, _ ->
                translations[target]?.let(onReplace)
            }
        }
        val dialog = builder.create()

        fun showResult(text: String, isTranslation: Boolean) {
            result.text = text
            result.alpha = if (isTranslation) 1f else 0.6f
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.isEnabled = isTranslation
            dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL)?.isEnabled = isTranslation
        }

        fun translate(code: String) {
            job?.cancel()
            target = code
            pill.text = getString(R.string.om_ext_translate_to_format, languages.displayName(code)) + "  ▾"
            translations[code]?.let {
                showResult(it, true)
                return
            }
            // The previous text stays, dimmed, until the new one arrives.
            showResult(result.text.toString().ifEmpty { "…" }, false)
            job = viewLifecycleOwner.lifecycleScope.launch {
                val outcome = me.zhanghai.android.files.extensions.OmActionExecutor
                    .runEditorSelectionAction(ctx, action, source, code)
                // Another language was picked meanwhile, or the dialog is gone.
                if (!isActive || !dialog.isShowing) return@launch
                outcome.onSuccess {
                    translations[code] = it
                    showResult(it, true)
                }.onFailure {
                    showResult(getString(R.string.om_ext_translate_error_format, it.message ?: it.toString()), false)
                }
            }
        }

        pill.setOnClickListener {
            val popup = androidx.appcompat.widget.PopupMenu(ctx, pill)
            options.forEachIndexed { index, code ->
                popup.menu.add(1, index, index, languages.displayName(code)).isChecked = code == target
            }
            popup.menu.setGroupCheckable(1, true, true)
            popup.setOnMenuItemClickListener { item ->
                val code = options[item.itemId]
                languages.save(ctx, code)
                // The same one again retries after an error.
                translate(code)
                true
            }
            popup.show()
        }
        dialog.show()
        dialog.bindToLifecycle(viewLifecycleOwner)
        translate(target)
    }

    private fun startTextIntent(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: android.content.ActivityNotFoundException) {
            showToast(R.string.om_editor_action_no_app)
        }
    }

    private fun toggleCommentSelection() {
        if (isReadOnly || !editor.isEditable) return
        val content = editor.text
        val cursor = editor.cursor
        val first = cursor.leftLine
        val last = if (cursor.isSelected && cursor.rightColumn == 0 && cursor.rightLine > first) {
            cursor.rightLine - 1
        } else {
            cursor.rightLine
        }
        val lines = (first..last).map { content.getLine(it).toString() }
        val updated = CodeFormatter.toggleComment(lines, currentLanguage)
        if (updated == null) {
            showToast(R.string.om_editor_comment_unsupported)
            return
        }
        if (updated == lines) return
        content.beginBatchEdit()
        try {
            content.replace(first, 0, last, content.getColumnCount(last), updated.joinToString("\n"))
        } finally {
            content.endBatchEdit()
        }
    }

    private fun isJsonDocument(): Boolean =
        argsFile.fileName?.toString()?.endsWith(".json", ignoreCase = true) == true

    /** Translation mode works on the text in the editor (saved or not) through a copy in the cache. */
    private fun openTranslationMode() {
        if (isReadOnly || !editor.isEditable) return
        val raw = editor.text.toString()
        val name = displayName()
        viewLifecycleOwner.lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = java.io.File(requireContext().cacheDir, "translation").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    java.io.File(dir, "text.json").apply { writeText(raw, Charsets.UTF_8) }
                }.getOrNull()
            } ?: return@launch
            if (!isAdded) return@launch
            translationLauncher.launch(TranslationModeActivity.createIntent(requireContext(), file, name))
        }
    }

    private val translationLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val path = result.data?.getStringExtra(TranslationModeActivity.EXTRA_FILE)
        if (result.resultCode != android.app.Activity.RESULT_OK || path == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            val translated = withContext(Dispatchers.IO) {
                runCatching { java.io.File(path).readText(Charsets.UTF_8) }.getOrNull()
            } ?: return@launch
            if (!isAdded || !this@TextEditorFragment::binding.isInitialized) return@launch
            val content = editor.text
            if (translated == content.toString()) return@launch
            // One edit, so a single undo brings the text back.
            content.beginBatchEdit()
            try {
                content.replace(0, content.length, translated)
            } finally {
                content.endBatchEdit()
            }
            showToast(R.string.om_translation_applied)
        }
    }

    private fun transformCode(minify: Boolean) {
        if (isReadOnly || !editor.isEditable) return
        val supported = if (minify) {
            CodeFormatter.supportsMinify(currentLanguage)
        } else {
            CodeFormatter.supportsFormat(currentLanguage)
        }
        if (!supported) {
            showToast(R.string.om_editor_format_unsupported)
            return
        }
        val raw = editor.text.toString()
        val lang = currentLanguage
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                if (minify) CodeFormatter.minify(raw, lang) else CodeFormatter.format(raw, lang, OmCodeLanguage.INDENT)
            }
            if (!isAdded || !this@TextEditorFragment::binding.isInitialized) return@launch
            val formatted = result.getOrElse {
                showToast(R.string.om_editor_format_failed)
                return@launch
            }
            if (formatted == raw) return@launch
            val content = editor.text
            content.beginBatchEdit()
            try {
                content.replace(0, content.length, formatted)
            } finally {
                content.endBatchEdit()
            }
        }
    }

    internal companion object {
        // Constants are internal for the unit tests (TextEditorHardFilesTest).
        // Above this size word wrap is laid out in the background.
        const val LONG_TEXT_CHARS = 100_000
        // Lines over 10 KB (minified JSON/JS): sora's basic display mode, and those lines alone
        // are left uncolored.
        const val HUGE_LINE_CHARS = FastSyntaxScanner.HUGE_LINE_CHARS
        // Single lines longer than this skip word wrap when the text is over AUTO_PAGE_THRESHOLD.
        const val AUTO_DISABLE_WRAP_LINE_CHARS = 64_000

        // Items shown on the toolbar itself keep the toolbar's icon color.
        val TOOLBAR_ITEMS = setOf(
            R.id.action_save, R.id.action_preview_html, R.id.action_undo, R.id.action_redo,
            R.id.action_search, R.id.action_toggle_edit
        )
    }

    @Parcelize
    class Args(val intent: Intent) : ParcelableArgs

    private class MenuBinding private constructor(
        val menu: Menu,
        val saveItem: MenuItem,
        val previewHtmlItem: MenuItem,
        val undoItem: MenuItem,
        val redoItem: MenuItem,
        val searchItem: MenuItem,
        val toggleEditItem: MenuItem,
        val syntaxItem: MenuItem,
        val toggleCommentItem: MenuItem,
        val formatCodeItem: MenuItem,
        val minifyCodeItem: MenuItem,
        val axmlId2NameItem: MenuItem,
        val lineNumbersItem: MenuItem,
        val showInvisiblesItem: MenuItem,
        val wordWrapItem: MenuItem,
        val readOnlyItem: MenuItem,
        val lineEndingsItem: MenuItem,
        val encodingSubMenu: SubMenu
    ) {
        companion object {
            fun inflate(menu: Menu, inflater: MenuInflater): MenuBinding {
                inflater.inflate(R.menu.text_editor, menu)
                // Filled on first open by ensureEncodingSubMenuPopulated():
                // Charset.availableCharsets() instantiates every ICU converter (~2.5 MiB native).
                val encodingSubMenu = menu.findItem(R.id.action_encoding).subMenu!!
                return MenuBinding(
                    menu = menu,
                    saveItem = menu.findItem(R.id.action_save),
                    previewHtmlItem = menu.findItem(R.id.action_preview_html),
                    undoItem = menu.findItem(R.id.action_undo),
                    redoItem = menu.findItem(R.id.action_redo),
                    searchItem = menu.findItem(R.id.action_search),
                    toggleEditItem = menu.findItem(R.id.action_toggle_edit),
                    syntaxItem = menu.findItem(R.id.action_syntax),
                    toggleCommentItem = menu.findItem(R.id.action_toggle_comment),
                    formatCodeItem = menu.findItem(R.id.action_format_code),
                    minifyCodeItem = menu.findItem(R.id.action_minify_code),
                    axmlId2NameItem = menu.findItem(R.id.action_axml_id2name),
                    lineNumbersItem = menu.findItem(R.id.action_line_numbers),
                    showInvisiblesItem = menu.findItem(R.id.action_show_invisibles),
                    wordWrapItem = menu.findItem(R.id.action_word_wrap),
                    readOnlyItem = menu.findItem(R.id.action_read_only),
                    lineEndingsItem = menu.findItem(R.id.action_line_endings),
                    encodingSubMenu = encodingSubMenu
                )
            }
        }
    }
}
