/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.image

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.viewpager2.widget.ViewPager2
import dev.chrisbanes.insetter.applySystemWindowInsetsToPadding
import java8.nio.file.Path
import kotlinx.parcelize.Parcelize
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.ImageViewerFragmentBinding
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.provider.common.delete
import me.zhanghai.android.files.ui.DepthPageTransformer
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.ParcelableState
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.createSendImageIntent
import me.zhanghai.android.files.util.createSendStreamIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.extraPathList
import me.zhanghai.android.files.util.finish
import me.zhanghai.android.files.util.getState
import me.zhanghai.android.files.util.mediumAnimTime
import me.zhanghai.android.files.util.putState
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.startActivitySafe
import me.zhanghai.android.systemuihelper.SystemUiHelper
import java.io.IOException

class ImageViewerFragment : Fragment(), ConfirmDeleteDialogFragment.Listener {
    private val args by args<Args>()
    /**
     * The folder's images come from the activity's intent, which the system already keeps. They
     * used to be copied into the fragment's arguments and saved state too: with 1,000 images that
     * state reached ~2 MB and Android closed the app when it went to the background (a screenshot
     * was enough), with TransactionTooLargeException.
     */
    private val argsPaths by lazy { requireActivity().intent.extraPathList }

    private lateinit var paths: MutableList<Path>

    private val removedUris = mutableListOf<String>()

    private val selectedUris = LinkedHashSet<String>()

    private var selectMenuItem: MenuItem? = null
    private var selectAllMenuItem: MenuItem? = null
    private var clearSelectionMenuItem: MenuItem? = null

    private lateinit var binding: ImageViewerFragmentBinding

    private lateinit var systemUiHelper: SystemUiHelper

    private lateinit var adapter: ImageViewerAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Only the deleted/selected images are saved, as URIs: a few bytes instead of the whole list.
        val state = savedInstanceState?.getState<State>()
        state?.removedUris?.let { removedUris += it }
        val removed = state?.removedUris.orEmpty().toSet()
        paths = argsPaths.filterNot { it.toUri().toString() in removed }.toMutableList()
        state?.selectedUris?.let { savedSelected ->
            val validUris = paths.mapTo(HashSet()) { it.toUri().toString() }
            selectedUris += savedSelected.filter { it in validUris }
        }

        setHasOptionsMenu(true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        ImageViewerFragmentBinding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        if (paths.isEmpty()) {
            // TODO: Show a toast.
            finish()
            return
        }

        val activity = activity as AppCompatActivity
        activity.setSupportActionBar(binding.toolbar)
        activity.supportActionBar!!.setDisplayHomeAsUpEnabled(true)
        // Our app bar will draw the status bar background.
        activity.window.statusBarColor = Color.TRANSPARENT
        binding.appBarLayout.applySystemWindowInsetsToPadding(left = true, top = true, right = true)
        systemUiHelper = SystemUiHelper(
            activity, SystemUiHelper.LEVEL_IMMERSIVE, SystemUiHelper.FLAG_IMMERSIVE_STICKY
        ) { visible: Boolean ->
            binding.appBarLayout.animate()
                .alpha(if (visible) 1f else 0f)
                .translationY(if (visible) 0f else -binding.appBarLayout.bottom.toFloat())
                .setDuration(mediumAnimTime.toLong())
                .setInterpolator(FastOutSlowInInterpolator())
                .start()
        }
        // This will set up window flags.
        systemUiHelper.show()
        adapter = ImageViewerAdapter(viewLifecycleOwner) { systemUiHelper.toggle() }.apply {
            replace(paths)
        }
        binding.viewPager.apply {
            // 1 is the default for the old androidx.viewpager.widget.ViewPager.
            offscreenPageLimit = 1
            adapter = this@ImageViewerFragment.adapter
            // ViewPager saves its position and will restore it later.
            setCurrentItem(args.position, false)
            setPageTransformer(DepthPageTransformer)
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    updateTitle()
                }
            })
        }
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)

        if (paths.isEmpty()) {
            // We did finish the activity in onActivityCreated(), however we will still be called
            // here before the activity is actually finished.
            return
        }

        updateTitle()
        updateActivityResult()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        outState.putState(State(ArrayList(removedUris), ArrayList(selectedUris)))
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)

        inflater.inflate(R.menu.image_viewer, menu)
        selectMenuItem = menu.findItem(R.id.action_select)
        selectAllMenuItem = menu.findItem(R.id.action_select_all)
        clearSelectionMenuItem = menu.findItem(R.id.action_clear_selection)
        updateSelectionUi()
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)

        updateSelectionUi()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_select -> {
                toggleSelectCurrent()
                true
            }
            R.id.action_select_all -> {
                selectAll()
                true
            }
            R.id.action_clear_selection -> {
                clearSelection()
                true
            }
            R.id.action_delete -> {
                confirmDelete()
                true
            }
            R.id.action_share -> {
                share()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }

    private fun toggleSelectCurrent() {
        if (paths.isEmpty()) return
        val uri = currentPath.toUri().toString()
        if (!selectedUris.add(uri)) {
            selectedUris.remove(uri)
        }
        updateActivityResult()
        updateTitle()
    }

    private fun selectAll() {
        for (path in paths) {
            selectedUris.add(path.toUri().toString())
        }
        updateActivityResult()
        updateTitle()
    }

    private fun clearSelection() {
        if (selectedUris.isEmpty()) return
        selectedUris.clear()
        updateActivityResult()
        updateTitle()
    }

    private fun selectedPaths(): List<Path> =
        if (selectedUris.isEmpty()) {
            emptyList()
        } else {
            paths.filter { it.toUri().toString() in selectedUris }
        }

    private fun updateActivityResult() {
        val selected = selectedPaths()
        if (selected.isNotEmpty()) {
            requireActivity().setResult(
                Activity.RESULT_OK,
                Intent().apply { extraPathList = selected }
            )
        } else {
            requireActivity().setResult(Activity.RESULT_CANCELED, null)
        }
    }

    private fun updateSelectionUi() {
        val hasCurrent = paths.isNotEmpty() &&
            this::binding.isInitialized &&
            binding.viewPager.currentItem in paths.indices
        val isCurrentSelected = hasCurrent && currentPath.toUri().toString() in selectedUris
        selectMenuItem?.apply {
            setIcon(
                if (isCurrentSelected) {
                    R.drawable.ic_check_box_control_normal_24dp
                } else {
                    R.drawable.ic_check_box_outline_blank_control_normal_24dp
                }
            )
            setTitle(if (isCurrentSelected) R.string.image_viewer_unselect else R.string.image_viewer_select)
            isVisible = hasCurrent
        }
        selectAllMenuItem?.isVisible = paths.size > 1 && selectedUris.size < paths.size
        clearSelectionMenuItem?.isVisible = selectedUris.isNotEmpty()
    }

    private fun confirmDelete() {
        val selected = selectedPaths()
        if (selected.size > 1) {
            ConfirmDeleteDialogFragment.show(selected.first(), selected.size, this)
        } else {
            ConfirmDeleteDialogFragment.show(selected.singleOrNull() ?: currentPath, 1, this)
        }
    }

    override fun delete(path: Path) {
        val targets = if (selectedUris.isNotEmpty()) {
            selectedPaths().ifEmpty { listOf(path) }
        } else {
            listOf(path)
        }
        val deletedPaths = mutableListOf<Path>()
        for (target in targets) {
            try {
                target.delete()
                deletedPaths += target
            } catch (e: IOException) {
                e.printStackTrace()
                showToast(e.toString())
            }
        }
        if (deletedPaths.isEmpty()) return
        val deletedUris = deletedPaths.mapTo(HashSet()) { it.toUri().toString() }
        paths.removeAll { it.toUri().toString() in deletedUris }
        removedUris += deletedUris
        selectedUris.removeAll(deletedUris)
        updateActivityResult()
        if (paths.isEmpty()) {
            finish()
            return
        }
        adapter.replace(paths)
        // ViewPager only asynchronously sets current item to 0, which isn't a desirable behavior
        // for us and will make updateTitle() crash for index out of bounds.
        if (binding.viewPager.currentItem > paths.lastIndex) {
            binding.viewPager.currentItem = paths.lastIndex
        }
        updateTitle()
        // Work around blank screen due to ViewPager2.PageTransformer not being called (and thus the
        // next item keeps its 0 alpha) when we have offscreenPageLimit = 1.
        binding.viewPager.doOnPreDraw { binding.viewPager.requestTransform() }
    }

    private fun updateTitle() {
        val path = currentPath
        requireActivity().title = path.fileName.toString()
        val size = paths.size
        val selectedCount = selectedUris.size
        binding.toolbar.subtitle = when {
            size > 1 && selectedCount > 0 -> getString(
                R.string.image_viewer_subtitle_selected_format,
                binding.viewPager.currentItem + 1,
                size,
                selectedCount
            )
            size > 1 -> getString(
                R.string.image_viewer_subtitle_format, binding.viewPager.currentItem + 1, size
            )
            selectedCount > 0 -> getString(R.string.image_viewer_selected_count_format, selectedCount)
            else -> null
        }
        updateSelectionUi()
    }

    private fun share() {
        val selected = selectedPaths()
        if (selected.size > 1) {
            val intent = selected.map { it.fileProviderUri }
                .createSendStreamIntent(listOf(MimeType.IMAGE_ANY))
            startActivitySafe(intent)
            return
        }
        val path = selected.singleOrNull() ?: currentPath
        val intent = path.fileProviderUri.createSendImageIntent()
            .apply { extraPath = path }
        // The phone's own share sheet (Huawei Share, Quick Share…), not Android's generic one.
        startActivitySafe(intent)
    }

    private val currentPath: Path
        get() = paths[binding.viewPager.currentItem]

    @Parcelize
    class Args(val position: Int) : ParcelableArgs

    @Parcelize
    private class State(
        val removedUris: ArrayList<String>,
        val selectedUris: ArrayList<String> = ArrayList()
    ) : ParcelableState
}
