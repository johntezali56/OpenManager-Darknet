/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import me.zhanghai.android.files.ui.tintNavigationIconLikeActions
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import java8.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.databinding.ActivityDexClassEditorBinding
import me.zhanghai.android.files.databinding.ItemDexMemberBinding
import me.zhanghai.android.files.provider.archive.ArchiveWriteBack
import me.zhanghai.android.files.provider.common.newOutputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.ui.applyEdgeToEdgeInsets
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.util.copyText
import me.zhanghai.android.files.util.extraPath
import java.io.File
import java.io.FileInputStream

class DexClassEditorActivity : AppActivity() {

    private lateinit var binding: ActivityDexClassEditorBinding
    private lateinit var dexFile: File
    private lateinit var classDescriptor: String
    private var originalPath: Path? = null
    private var initialTab: Int = 0

    private val methodsList = mutableListOf<DexMethodModel>()
    private val fieldsList = mutableListOf<DexFieldModel>()

    private lateinit var methodsAdapter: MethodsAdapter
    private lateinit var fieldsAdapter: FieldsAdapter

    /** The DEX's time when the class was read: saved from the code editor, it is read again. */
    private var loadedDexModified = 0L

    private var cachedJavaCode: String? = null
    private var isDecompilingJava = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityDexClassEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.appBarLayout.applyEdgeToEdgeInsets(applyTop = true, applyHorizontal = true)
        binding.rvMethods.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        binding.rvFields.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        binding.layoutClassDetails.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        binding.layoutSmaliActions.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        binding.layoutJavaActions.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        binding.etJavaCode.keyListener = null

        val dexPathStr = intent.getStringExtra(EXTRA_DEX_PATH)
        classDescriptor = intent.getStringExtra(EXTRA_CLASS_DESCRIPTOR) ?: ""
        originalPath = intent.extraPath
        initialTab = intent.getIntExtra(EXTRA_INITIAL_TAB, 0)

        if (dexPathStr == null || classDescriptor.isEmpty()) {
            finish()
            return
        }

        dexFile = File(dexPathStr)
        val className = intent.getStringExtra(EXTRA_CLASS_NAME) ?: classDescriptor
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: ""

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        // After the up option: it can put the layout's untinted (white) arrow back.
        binding.toolbar.tintNavigationIconLikeActions()
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.title = className
        binding.toolbar.subtitle = if (packageName.isNotEmpty()) packageName else classDescriptor

        setupTabs()
        setupRecyclerViews()
        setupButtons()
        loadClassData()

        if (initialTab in 1..4) {
            binding.tabLayout.getTabAt(initialTab)?.select()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::dexFile.isInitialized && loadedDexModified != 0L && dexFile.lastModified() > loadedDexModified) {
            cachedJavaCode = null
            loadClassData()
        }
    }

    /** The class's smali (as typed here) in the full code editor, at [line] when given. */
    private fun openInCodeEditor(line: Int = 0) {
        val text = binding.etSmaliCode.text.toString().takeIf { it.isNotBlank() }
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching { DexSmaliEditing.prepare(this@DexClassEditorActivity, dexFile, classDescriptor, originalPath, text) }
            }
            if (!isUiAlive) return@launch
            file.onSuccess { startActivity(DexSmaliEditing.editorIntent(this@DexClassEditorActivity, it, line)) }
                .onFailure {
                    Toast.makeText(this@DexClassEditorActivity, getString(R.string.om_error_format, it.message ?: ""), Toast.LENGTH_LONG).show()
                }
        }
    }

    private fun setupTabs() {
        binding.tabLayout.addTab(binding.tabLayout.newTab().setText(R.string.dex_tab_smali))
        binding.tabLayout.addTab(binding.tabLayout.newTab().setText(R.string.dex_tab_methods))
        binding.tabLayout.addTab(binding.tabLayout.newTab().setText(R.string.dex_tab_fields))
        binding.tabLayout.addTab(binding.tabLayout.newTab().setText(R.string.dex_tab_class_details))
        binding.tabLayout.addTab(binding.tabLayout.newTab().setText(R.string.dex_tab_java))

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                when (tab?.position) {
                    0 -> showView(binding.layoutSmali)
                    1 -> showView(binding.rvMethods)
                    2 -> showView(binding.rvFields)
                    3 -> showView(binding.layoutClassDetails)
                    4 -> {
                        showView(binding.layoutJava)
                        loadJavaCode()
                    }
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }

    private fun showView(view: View) {
        binding.layoutSmali.visibility = if (view == binding.layoutSmali) View.VISIBLE else View.GONE
        binding.rvMethods.visibility = if (view == binding.rvMethods) View.VISIBLE else View.GONE
        binding.rvFields.visibility = if (view == binding.rvFields) View.VISIBLE else View.GONE
        binding.layoutClassDetails.visibility = if (view == binding.layoutClassDetails) View.VISIBLE else View.GONE
        binding.layoutJava.visibility = if (view == binding.layoutJava) View.VISIBLE else View.GONE
    }

    private fun setupRecyclerViews() {
        methodsAdapter = MethodsAdapter(methodsList)
        binding.rvMethods.layoutManager = LinearLayoutManager(this)
        binding.rvMethods.adapter = methodsAdapter

        fieldsAdapter = FieldsAdapter(fieldsList)
        binding.rvFields.layoutManager = LinearLayoutManager(this)
        binding.rvFields.adapter = fieldsAdapter
    }

    private fun setupButtons() {
        binding.btnCopySmali.setOnClickListener {
            val code = binding.etSmaliCode.text.toString()
            clipboardManager.copyText(code, this)
            Toast.makeText(this, R.string.dex_smali_copied, Toast.LENGTH_SHORT).show()
        }

        binding.btnSaveSmali.setOnClickListener {
            saveAndCompileSmali()
        }

        binding.btnCodeEditor.setOnClickListener { openInCodeEditor() }

        binding.btnCopyJava.setOnClickListener {
            val code = binding.etJavaCode.text.toString()
            clipboardManager.copyText(code, this)
            Toast.makeText(this, R.string.dex_java_copied, Toast.LENGTH_SHORT).show()
        }

        binding.btnExportJava.setOnClickListener {
            exportJavaFile()
        }
    }

    private fun loadClassData() {
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            val smaliText = DexEngine.disassembleClass(dexFile, classDescriptor)
            val colored = me.zhanghai.android.files.viewer.text.FastSyntaxScanner.highlightToSpannable(
                smaliText, me.zhanghai.android.files.viewer.text.SyntaxLanguage.SMALI
            )
            val modified = dexFile.lastModified()
            val (methods, fields) = DexEngine.getClassMembers(dexFile, classDescriptor)

            withContext(Dispatchers.Main) {
                loadedDexModified = modified
                binding.etSmaliCode.setText(colored)

                methodsList.clear()
                methodsList.addAll(methods)
                methodsAdapter.notifyDataSetChanged()

                fieldsList.clear()
                fieldsList.addAll(fields)
                fieldsAdapter.notifyDataSetChanged()

                binding.tabLayout.getTabAt(1)?.text = "${getString(R.string.dex_tab_methods)} (${methods.size})"
                binding.tabLayout.getTabAt(2)?.text = "${getString(R.string.dex_tab_fields)} (${fields.size})"

                binding.tvDetailDescriptor.text = classDescriptor
                var parsedSuper: String? = null
                val parsedInterfaces = mutableListOf<String>()
                var parsedFlags: String? = null
                var parsedSource: String? = null
                for (rawLine in smaliText.lineSequence().take(40)) {
                    val line = rawLine.trim()
                    when {
                        line.startsWith(".class ") -> {
                            parsedFlags = line.removePrefix(".class ").substringBeforeLast(' ', "").trim().ifEmpty { "default" }
                        }
                        line.startsWith(".super ") -> {
                            parsedSuper = line.removePrefix(".super ").trim()
                        }
                        line.startsWith(".implements ") -> {
                            parsedInterfaces.add(line.removePrefix(".implements ").trim())
                        }
                        line.startsWith(".source ") -> {
                            parsedSource = line.removePrefix(".source ").trim().trim('"')
                        }
                    }
                }
                binding.tvDetailSuperclass.text = parsedSuper ?: "java.lang.Object"
                binding.tvDetailInterfaces.text = if (parsedInterfaces.isNotEmpty()) parsedInterfaces.joinToString("\n") else "—"
                binding.tvDetailAccessFlags.text = parsedFlags ?: "default"
                binding.tvDetailSourceFile.text = parsedSource ?: "${binding.toolbar.title}.java"

                binding.progressBar.visibility = View.GONE
            }
        }
    }

    private fun loadJavaCode(forceReload: Boolean = false) {
        if (cachedJavaCode != null && !forceReload) {
            binding.etJavaCode.setText(cachedJavaCode)
            return
        }
        if (isDecompilingJava) return
        isDecompilingJava = true
        binding.progressBar.visibility = View.VISIBLE
        binding.etJavaCode.setText(R.string.dex_decompile_progress)

        lifecycleScope.launch(Dispatchers.IO) {
            val javaCode = JadxDecompilerEngine.decompileClass(dexFile, classDescriptor)
            withContext(Dispatchers.Main) {
                cachedJavaCode = javaCode
                binding.etJavaCode.setText(javaCode)
                binding.progressBar.visibility = View.GONE
                isDecompilingJava = false
            }
        }
    }

    private fun exportJavaFile() {
        val code = cachedJavaCode ?: binding.etJavaCode.text.toString()
        if (code.isBlank() || code.startsWith("// [JADX] Class not found") || code.startsWith("// [JADX] No se encontró")) {
            Toast.makeText(this, R.string.om_dex_no_valid_java, Toast.LENGTH_SHORT).show()
            return
        }
        val simpleName = binding.toolbar.title.toString()
        val fileName = "$simpleName.java"
        val parentDir = dexFile.parentFile ?: cacheDir
        val outFile = File(parentDir, fileName)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    outFile.writeText(code, Charsets.UTF_8)
                    outFile.name
                }
            }
            if (!isUiAlive) return@launch
            result.onSuccess { name ->
                Toast.makeText(this@DexClassEditorActivity, getString(R.string.om_dex_saved_as_format, name), Toast.LENGTH_LONG).show()
            }.onFailure { e ->
                Toast.makeText(this@DexClassEditorActivity, getString(R.string.om_dex_save_file_error_format, e.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun saveAndCompileSmali() {
        val code = binding.etSmaliCode.text.toString()
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            val (success, message) = DexEngine.assembleClassSmali(
                this@DexClassEditorActivity,
                dexFile,
                code,
                classDescriptor
            )

            // Invalidate Java cache since Smali modified bytecode
            cachedJavaCode = null

            // If original path is different (e.g. non-linux or content), sync back
            var writeBackError: String? = null
            val orig = originalPath
            if (success && orig != null && !orig.isLinuxPath) {
                try {
                    if (ArchiveWriteBack.isSupported(orig)) {
                        ArchiveWriteBack.writeFiles(this@DexClassEditorActivity, listOf(orig to dexFile))
                    } else {
                        FileInputStream(dexFile).use { input ->
                            orig.newOutputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    writeBackError = e.localizedMessage ?: e.message
                }
            }

            withContext(Dispatchers.Main) {
                binding.progressBar.visibility = View.GONE
                if (writeBackError != null) {
                    MaterialAlertDialogBuilder(this@DexClassEditorActivity)
                        .setTitle(R.string.om_dex_save_warning_title)
                        .setMessage(getString(R.string.om_dex_save_warning_msg_format, writeBackError))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                } else if (success) {
                    val snackbar = Snackbar.make(binding.root, R.string.dex_compile_success, Snackbar.LENGTH_LONG)
                    snackbar.show()
                } else {
                    MaterialAlertDialogBuilder(this@DexClassEditorActivity)
                        .setTitle(R.string.dex_compile_failed)
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.dex_class_editor_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                finish()
                return true
            }
            R.id.action_copy -> {
                if (binding.layoutJava.isVisible) {
                    val code = binding.etJavaCode.text.toString()
                    clipboardManager.copyText(code, this)
                    Toast.makeText(this, R.string.dex_java_copied, Toast.LENGTH_SHORT).show()
                } else {
                    val code = binding.etSmaliCode.text.toString()
                    clipboardManager.copyText(code, this)
                    Toast.makeText(this, R.string.dex_smali_copied, Toast.LENGTH_SHORT).show()
                }
                return true
            }
            R.id.action_save -> {
                saveAndCompileSmali()
                return true
            }
            R.id.action_export_java -> {
                exportJavaFile()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    inner class MethodsAdapter(
        private val items: List<DexMethodModel>
    ) : RecyclerView.Adapter<MethodsAdapter.ViewHolder>() {

        inner class ViewHolder(val binding: ItemDexMemberBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val b = ItemDexMemberBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(b)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            with(holder.binding) {
                tvMemberBadge.text = if (item.isConstructor) "C" else "M"
                val bg = tvMemberBadge.background as? GradientDrawable
                    ?: GradientDrawable().apply { shape = GradientDrawable.OVAL }
                bg.setColor(if (item.isConstructor) 0xFFFFA726.toInt() else 0xFF2196F3.toInt())
                tvMemberBadge.background = bg

                tvMemberName.text = item.name
                tvMemberFlags.text = item.accessFlagsString
                tvMemberSignature.text = item.signature

                root.setOnClickListener {
                    openInCodeEditor(DexSmaliEditing.methodLine(binding.etSmaliCode.text.toString(), item.name))
                }
            }
        }

        override fun getItemCount(): Int = items.size
    }

    inner class FieldsAdapter(
        private val items: List<DexFieldModel>
    ) : RecyclerView.Adapter<FieldsAdapter.ViewHolder>() {

        inner class ViewHolder(val binding: ItemDexMemberBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val b = ItemDexMemberBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(b)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            with(holder.binding) {
                tvMemberBadge.text = "F"
                val bg = tvMemberBadge.background as? GradientDrawable
                    ?: GradientDrawable().apply { shape = GradientDrawable.OVAL }
                bg.setColor(0xFF4CAF50.toInt())
                tvMemberBadge.background = bg

                tvMemberName.text = item.name
                tvMemberFlags.text = item.accessFlagsString
                tvMemberSignature.text = item.displayType

                root.setOnClickListener {
                    openInCodeEditor(DexSmaliEditing.fieldLine(binding.etSmaliCode.text.toString(), item.name))
                }
            }
        }

        override fun getItemCount(): Int = items.size
    }

    companion object {
        const val EXTRA_DEX_PATH = "extra_dex_path"
        const val EXTRA_CLASS_DESCRIPTOR = "extra_class_descriptor"
        const val EXTRA_CLASS_NAME = "extra_class_name"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_INITIAL_TAB = "extra_initial_tab"
    }
}
