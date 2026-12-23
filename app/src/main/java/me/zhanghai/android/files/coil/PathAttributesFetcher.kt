/*
 * Copyright (c) 2020 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.coil

import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.core.graphics.drawable.toDrawable
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.DrawableResult
import me.zhanghai.android.files.settings.PerformanceModeManager
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import coil.size.Dimension
import java8.nio.file.Path
import java8.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.CancellationException
import me.zhanghai.android.files.R
import me.zhanghai.android.files.compat.use
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.asMimeType
import me.zhanghai.android.files.file.isApk
import me.zhanghai.android.files.file.isImage
import me.zhanghai.android.files.file.isMedia
import me.zhanghai.android.files.file.isPdf
import me.zhanghai.android.files.file.isVideo
import me.zhanghai.android.files.file.lastModifiedInstant
import me.zhanghai.android.files.filelist.isRemotePath
import me.zhanghai.android.files.provider.common.AndroidFileTypeDetector
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.common.size
import me.zhanghai.android.files.provider.content.resolver.ResolverException
import me.zhanghai.android.files.provider.document.documentSupportsThumbnail
import me.zhanghai.android.files.provider.document.isDocumentPath
import me.zhanghai.android.files.provider.document.resolver.DocumentResolver
import me.zhanghai.android.files.provider.ftp.isFtpPath
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.getDimensionPixelSize
import me.zhanghai.android.files.util.getPackageArchiveInfoCompat
import me.zhanghai.android.files.util.isGetPackageArchiveInfoCompatible
import me.zhanghai.android.files.util.isMediaMetadataRetrieverCompatible
import me.zhanghai.android.files.util.runWithCancellationSignal
import me.zhanghai.android.files.util.setDataSource
import me.zhanghai.android.files.util.valueCompat
import okio.buffer
import okio.source
import java.io.Closeable
import java.io.IOException
import me.zhanghai.android.files.util.setDataSource as appSetDataSource

class PathAttributesKeyer : Keyer<Pair<Path, BasicFileAttributes>> {
    override fun key(data: Pair<Path, BasicFileAttributes>, options: Options): String {
        val (path, attributes) = data
        return "$path:${attributes.lastModifiedInstant.toEpochMilli()}"
    }
}

class PathAttributesFetcher(
    private val data: Pair<Path, BasicFileAttributes>,
    private val options: Options,
    private val imageLoader: ImageLoader,
    private val appIconFetcherFactory: AppIconFetcher.Factory<Path>,
    private val videoFrameFetcherFactory: VideoFrameFetcher.Factory<Path>,
    private val pdfPageFetcherFactory: PdfPageFetcher.Factory<Path>
) : Fetcher {
    private var usedReadableApkCopy = false

    override suspend fun fetch(): FetchResult? {
        val (path, attributes) = data
        val (width, height) = options.size
        val px = maxOf((width as? Dimension.Pixels)?.px ?: 0, (height as? Dimension.Pixels)?.px ?: 0)
        val isApk = AndroidFileTypeDetector.getMimeType(path, attributes).asMimeType().isApk
        // Ultra RAM: the memory cache is tiny, so expensive thumbnails (video frame, APK icon,
        // PDF page) are kept as small files instead of being made again on every scroll back. So is
        // the icon of an APK only root can read, which takes a copy of the whole file.
        val cacheInitially = PerformanceModeManager.isEnabled || keepVideoFrameOnDisk() || isApkOnlyRootCanRead()
        val canReadCache = cacheInitially || (isApk && path.isLinuxPath)
        if (px !in 1..512 || !canReadCache) {
            return fetchUncached()
        }
        val context = options.context
        val key = ThumbnailDiskCache.key(
            path.toString(), attributes.lastModifiedInstant.toEpochMilli(), attributes.size(), px
        )
        ThumbnailDiskCache.get(context, key)?.let { file ->
            val bitmap = android.graphics.BitmapFactory.decodeFile(file.path)
            if (bitmap != null) {
                return DrawableResult(bitmap.toDrawable(context.resources), true, DataSource.DISK)
            }
        }
        val result = fetchUncached()
        if (result is DrawableResult && (cacheInitially || usedReadableApkCopy)) {
            ThumbnailDiskCache.put(context, key, result.drawable, px)
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d("OMThumb", "fetch ${path.fileName} px=$px -> ${result?.javaClass?.simpleName}")
        }
        return result
    }

    /** Outside Ultra RAM: an old video in a folder with few videos (see [VideoThumbnailPolicy]). */
    private fun keepVideoFrameOnDisk(): Boolean {
        val (path, attributes) = data
        if (!AndroidFileTypeDetector.getMimeType(path, attributes).asMimeType().isVideo) return false
        val videos = if (path.isLinuxPath) {
            val parent = runCatching { path.toFile().parentFile }.getOrNull() ?: return false
            VideoThumbnailPolicy.videosIn(parent).takeIf { it >= 0 } ?: return false
        } else {
            // A remote or document folder cannot be counted cheaply; its frames cost the most.
            0
        }
        return VideoThumbnailPolicy.shouldKeep(
            attributes.lastModifiedInstant.toEpochMilli(), System.currentTimeMillis(), videos
        )
    }

    private fun isApkOnlyRootCanRead(): Boolean {
        val (path, attributes) = data
        return AndroidFileTypeDetector.getMimeType(path, attributes).asMimeType().isApk &&
            ReadableApkCopy.isNeeded(path)
    }

    private suspend fun fetchUncached(): FetchResult? {
        val (path, attributes) = data
        val (width, height) = options.size
        // @see android.provider.MediaStore.ThumbnailConstants.MINI_SIZE
        val isThumbnail = width is Dimension.Pixels && width.px <= 512
            && height is Dimension.Pixels && height.px <= 384
        if (isThumbnail) {
            width as Dimension.Pixels
            height as Dimension.Pixels
            if (path.isDocumentPath && attributes.documentSupportsThumbnail) {
                val thumbnail = runWithCancellationSignal { signal ->
                    try {
                        DocumentResolver.getThumbnail(
                            path as DocumentResolver.Path, width.px, height.px, signal
                        )
                    } catch (e: ResolverException) {
                        e.printStackTrace()
                        null
                    }
                }
                if (thumbnail != null) {
                    return DrawableResult(
                        thumbnail.toDrawable(options.context.resources), true, path.dataSource
                    )
                }
            }
            if (path.isRemotePath) {
                // FTP doesn't support random access and requires one connection per parallel read.
                val shouldReadRemotePath = !path.isFtpPath
                    && Settings.READ_REMOTE_FILES_FOR_THUMBNAIL.valueCompat
                    && me.zhanghai.android.files.filelist.RemoteThumbnailPolicy.allows(attributes.size())
                if (!shouldReadRemotePath) {
                    error("Cannot read $path for thumbnail")
                }
            }
        }
        val mimeType = AndroidFileTypeDetector.getMimeType(data.first, data.second).asMimeType()
        when {
            mimeType.isApk && path.isGetPackageArchiveInfoCompatible -> {
                var usedCopy = false
                try {
                    if (!ReadableApkCopy.isNeeded(path)) {
                        try {
                            return appIconFetcherFactory.create(path, options, imageLoader).fetch()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (!path.isLinuxPath) throw e
                            android.util.Log.w(
                                "OMApkIcon",
                                "Direct APK icon load failed for $path (${e.message}); trying root copy"
                            )
                        }
                    }
                    usedCopy = true
                    usedReadableApkCopy = true
                    val apkSize = attributes.size().takeIf { it > 0 }
                        ?: runCatching { path.size() }.getOrDefault(0L)
                    return ReadableApkCopy.use(path, apkSize, options.context.cacheDir) {
                        appIconFetcherFactory.create(it, options, imageLoader).fetch()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w(
                        "OMApkIcon",
                        "Failed to load APK icon for $path (copy=$usedCopy): ${e.message}"
                    )
                }
            }
            mimeType.isImage || mimeType == MimeType.GENERIC -> {
                val inputStream = path.newInputStream()
                return SourceResult(
                    ImageSource(inputStream.source().buffer(), options.context),
                    if (mimeType != MimeType.GENERIC) mimeType.value else null, path.dataSource
                )
            }
            mimeType.isMedia && path.isMediaMetadataRetrieverCompatible -> {
                val embeddedPicture = try {
                    MediaMetadataRetriever().use { retriever ->
                        retriever.setDataSource(path)
                        retriever.embeddedPicture
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    null
                }
                if (embeddedPicture != null) {
                    return SourceResult(
                        ImageSource(
                            embeddedPicture.inputStream().source().buffer(), options.context
                        ), null, path.dataSource
                    )
                }
                if (mimeType.isVideo) {
                    try {
                        return videoFrameFetcherFactory.create(path, options, imageLoader).fetch()
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            mimeType.isPdf && (path.isLinuxPath || path.isDocumentPath) -> {
                try {
                    return pdfPageFetcherFactory.create(path, options, imageLoader).fetch()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
        return null
    }

    class Factory(private val context: Context) : Fetcher.Factory<Pair<Path, BasicFileAttributes>> {
        private val appIconFetcherFactory = object : AppIconFetcher.Factory<Path>(
            // This is used by FileListAdapter.
            context.getDimensionPixelSize(R.dimen.large_icon_size), context
        ) {
            override fun getApplicationInfo(data: Path): Pair<ApplicationInfo, Closeable?> {
                val (packageInfo, closeable) =
                    context.packageManager.getPackageArchiveInfoCompat(data, 0, fallbackCopyOnNull = false)
                val applicationInfo = packageInfo?.applicationInfo
                if (applicationInfo == null) {
                    closeable?.close()
                    throw IOException("ApplicationInfo is null")
                }
                return applicationInfo to closeable
            }
        }

        private val videoFrameFetcherFactory = object : VideoFrameFetcher.Factory<Path>() {
            override fun MediaMetadataRetriever.setDataSource(data: Path) {
                appSetDataSource(data)
            }
        }

        private val pdfPageFetcherFactory = object : PdfPageFetcher.Factory<Path>() {
            override fun openParcelFileDescriptor(data: Path): ParcelFileDescriptor =
                when {
                    data.isLinuxPath ->
                        ParcelFileDescriptor.open(data.toFile(), ParcelFileDescriptor.MODE_READ_ONLY)
                    data.isDocumentPath ->
                        DocumentResolver.openParcelFileDescriptor(data as DocumentResolver.Path, "r")
                    else -> throw IllegalArgumentException(data.toString())
                }
        }

        override fun create(
            data: Pair<Path, BasicFileAttributes>,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher =
            PathAttributesFetcher(
                data, options, imageLoader, appIconFetcherFactory, videoFrameFetcherFactory,
                pdfPageFetcherFactory
            )
    }
}
