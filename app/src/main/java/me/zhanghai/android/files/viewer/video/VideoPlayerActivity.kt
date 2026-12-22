/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.video

import android.annotation.SuppressLint
import android.app.Dialog
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.util.Rational
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.MenuItemCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.MediaSource
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.Path
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.filejob.FileJobService
import me.zhanghai.android.files.filelist.SmartUriPathResolver
import me.zhanghai.android.files.filelist.isInsideRecycleBin
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.provider.root.DeadManProtectionManager
import me.zhanghai.android.files.settings.PerformanceModeManager
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.ui.bindToLifecycle
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.extraPathList
import me.zhanghai.android.files.util.getColorStateListByAttr
import me.zhanghai.android.files.util.valueCompat
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.guessFromExtension
import me.zhanghai.android.files.file.isVideo
import android.app.Activity
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt
import java.util.Locale

/**
 * Lightweight Media3/ExoPlayer video player tuned for high-resolution files on modest devices:
 * - hardware decoders first, automatic fallback to the next decoder if one fails to initialize;
 * - SurfaceView output (decoder → display overlay, no extra GPU copy);
 * - local files and content:// URIs are streamed in place (no full copy before playing);
 * - late frames are dropped by the renderer to keep audio and video in sync instead of stuttering;
 * - small buffers (smaller still in Ultra RAM mode) since sources are local;
 * - dragging the seek bar previews key frames (cheap even in 4K), the exact frame on release;
 * - long videos reopen where they were left;
 * - a software decoder that cannot keep up with a big video is reported once, not left a mystery.
 */
@OptIn(UnstableApi::class)
open class VideoPlayerActivity : AppActivity() {
    private lateinit var videoRoot: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var overlayControls: FrameLayout
    private lateinit var tvVideoTitle: TextView
    private lateinit var tvVideoElapsed: TextView
    private lateinit var tvVideoDuration: TextView
    private lateinit var tvSeekFeedback: TextView
    private lateinit var tvStats: TextView
    private lateinit var btnSpeed: TextView
    private lateinit var buffering: ProgressBar
    private lateinit var seekBarVideo: SeekBar
    private lateinit var ivVideoPlayPause: ImageView
    private lateinit var btnVideoPlayPause: FrameLayout
    private lateinit var btnVideoAspect: ImageButton
    private lateinit var ivPauseBlur: ImageView
    private lateinit var seekMark: View
    private lateinit var bottomBar: View
    private lateinit var btnPrevious: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnSelect: ImageButton
    private lateinit var centerControls: View

    /** The folder's videos (a770/a858): null in the vault and for URIs from other apps. */
    private var playlist: VideoPlaylist<Path>? = null

    /** Videos marked with Select, in the order marked; returned to the file list. */
    private val selectedPaths = LinkedHashSet<Path>()
    private var sourceJob: Job? = null

    private var player: ExoPlayer? = null
    private var currentPath: Path? = null
    private var externalUri: Uri? = null
    private var tempFile: File? = null
    private var isUserTracking = false
    private var isControlsVisible = true
    /** Leaving for another screen of the app (back to the list, locate): not a picture-in-picture. */
    private var leavingInApp = false
    private var pipReceiverRegistered = false
    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val p = player ?: return
            when (intent.getIntExtra(EXTRA_PIP_ACTION, 0)) {
                PIP_REWIND -> p.seekTo((p.currentPosition - SEEK_STEP_MS).coerceAtLeast(0L))
                PIP_PLAY_PAUSE -> togglePlayPause()
                PIP_FORWARD -> {
                    val duration = p.duration
                    val target = p.currentPosition + SEEK_STEP_MS
                    p.seekTo(if (duration != C.TIME_UNSET) minOf(target, duration) else target)
                }
            }
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                Log.i(TAG, "PiP action ${intent.getIntExtra(EXTRA_PIP_ACTION, 0)} playing=${p.playWhenReady}")
            }
        }
    }
    private var isZoomed = false
    private var isLocating = false
    private var orientationChosen = false
    private var speedIndex = NORMAL_SPEED_INDEX
    private var videoAspect = 0f

    private var decoderName: String? = null
    private var exceedsCapabilities = false
    private var lastRenderedFrames = 0
    private var lastStatsAtMs = 0L
    private var measuredFps = 0f
    private var lastDecodedFrames = 0
    private var decodedFps = 0f
    private var resumeChecked = false
    private var struggleReported = false
    private var lastScrubSeekAtMs = 0L
    private lateinit var resumeStore: VideoResumeStore
    private val resumeKey: String?
        get() = if (!remembersPosition) null else currentPath?.toString() ?: externalUri?.toString()

    /** Played from [createCustomSource] (the vault) instead of a path or URI. */
    private var hasCustomSource = false

    /** Released in onStop ([releasesWhenHidden]): where to come back to. */
    private var releasedWhileHidden = false
    private var hiddenPositionMs = 0L

    /** Paused by the seek gesture itself: no privacy blur, and play again when it ends. */
    private var pausedBySeekGesture = false
    private var resumeAfterSeekGesture = false

    /** Where the video was before the last seek (gesture or bar), shown as a dot on the bar. */
    private var seekMarkMs = -1L

    /** The finger came down where a drag would fight the bar or the system's edge gestures. */
    private var dragZone = DragZone.FREE
    private var dragRejected = false

    private var pauseBlurShown = false
    private val showPauseBlurRunnable = Runnable { showPauseBlur() }

    // Hooks for players of other sources (the vault player).
    /** A source of its own instead of a path or URI; called again after [releasesWhenHidden]. */
    protected open fun createCustomSource(): MediaSource? = null

    /** Whether this player may open at all (the vault: only while unlocked). */
    protected open fun canOpen(): Boolean = true

    /** Frees the decoder and the source while hidden (the vault lets go of its file to lock). */
    protected open val releasesWhenHidden: Boolean
        get() = false

    /** After being hidden and released: whether the video can come back (or the screen closes). */
    protected open fun canResumeAfterHidden(): Boolean = true

    protected open val remembersPosition: Boolean
        get() = true

    /** Called with each new player, e.g. to add a listener of its own. */
    protected open fun onPlayerCreated(player: ExoPlayer) {}

    /** Picture-in-picture (off in the vault: its videos never leave the vault's own screens). */
    protected open val allowsPictureInPicture: Boolean
        get() = true

    protected open val pauseBlurSpec: PauseBlurProcessor.Spec
        get() = PauseBlurProcessor.STANDARD_SPEC

    private val handler = Handler(Looper.getMainLooper())

    private val hideControlsRunnable = Runnable { hideControls() }
    private val hideSeekFeedbackRunnable = Runnable {
        tvSeekFeedback.visibility = View.GONE
        // Hidden while the value of a drag was in their place.
        centerControls.visibility = View.VISIBLE
    }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (!isUserTracking) {
                val position = p.currentPosition
                seekBarVideo.progress = position.toInt()
                seekBarVideo.secondaryProgress = p.bufferedPosition.toInt()
                // Only when the second changes: rewriting the same text every tick keeps the
                // window busy (accessibility events), so it never goes idle while paused.
                val elapsed = formatTime(position)
                if (tvVideoElapsed.text.toString() != elapsed) tvVideoElapsed.text = elapsed
            }
            if (tvStats.visibility == View.VISIBLE) updateStats()
            checkDecoderKeepsUp(p)
            // Tick slower while controls and stats are hidden: nothing visible changes.
            val visible = isControlsVisible || tvStats.visibility == View.VISIBLE
            handler.postDelayed(this, if (visible) 250L else 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()
        // The rotation chosen with the button stays for the next videos (user request: someone
        // who wants portrait should not have to tap it every time). Automatic follows each video.
        rotationMode = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_ROTATION, 0).coerceIn(0, 3)
        when (rotationMode) {
            1 -> requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            2 -> requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            3 -> requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        }
        setContentView(R.layout.activity_video_player)
        if (!canOpen()) {
            finish()
            return
        }

        videoRoot = findViewById(R.id.videoRoot)
        surfaceView = findViewById(R.id.videoSurface)
        overlayControls = findViewById(R.id.overlayControls)
        tvVideoTitle = findViewById(R.id.tvVideoTitle)
        tvVideoElapsed = findViewById(R.id.tvVideoElapsed)
        tvVideoDuration = findViewById(R.id.tvVideoDuration)
        tvSeekFeedback = findViewById(R.id.tvVideoSeekFeedback)
        tvStats = findViewById(R.id.tvVideoStats)
        btnSpeed = findViewById(R.id.btnVideoSpeed)
        buffering = findViewById(R.id.videoBuffering)
        seekBarVideo = findViewById(R.id.seekBarVideo)
        ivVideoPlayPause = findViewById(R.id.ivVideoPlayPause)
        btnVideoPlayPause = findViewById(R.id.btnVideoPlayPause)
        btnVideoAspect = findViewById(R.id.btnVideoAspect)
        ivPauseBlur = findViewById(R.id.videoPauseBlur)
        seekMark = findViewById(R.id.videoSeekMark)
        bottomBar = seekBarVideo.parent.parent as View
        btnPrevious = findViewById(R.id.btnVideoPrevious)
        btnNext = findViewById(R.id.btnVideoNext)
        btnShuffle = findViewById(R.id.btnVideoShuffle)
        btnSelect = findViewById(R.id.btnVideoSelect)
        centerControls = findViewById(R.id.videoCenterControls)
        findViewById<ImageButton>(R.id.btnVideoRotate).setOnClickListener { cycleRotation() }
        seekMark.setOnClickListener { jumpToSeekMark() }
        seekBarVideo.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionSeekMark() }

        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            Av1SoftwareDecoder.debugOverride = intent.getStringExtra("DEMO_AV1_DECODER")
            if (intent.hasExtra("DEMO_AUTO_PIP")) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_AUTO_PIP, intent.getBooleanExtra("DEMO_AUTO_PIP", false)).apply()
            }
        }
        resumeStore = VideoResumeStore(this)
        currentPath = intent.extraPath
        externalUri = intent.data
        val customSource = createCustomSource()
        hasCustomSource = customSource != null
        if (customSource == null && currentPath == null && externalUri == null) {
            Toast.makeText(this, R.string.om_video_invalid_path, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        tvVideoTitle.text = intent.getStringExtra(EXTRA_DISPLAY_NAME)
            ?: currentPath?.fileName?.toString()
            ?: externalUri?.lastPathSegment?.substringAfterLast('/')
            ?: getString(R.string.om_video_title)
        tvVideoTitle.isSelected = true

        findViewById<ImageButton>(R.id.btnVideoBack).setOnClickListener {
            leavingInApp = true
            updatePipParams()
            leaveToIncomingFile()
        }
        setupPip()
        findViewById<ImageButton>(R.id.btnVideoMore).setOnClickListener { showMoreMenu(it) }
        btnVideoPlayPause.setOnClickListener {
            togglePlayPause()
            scheduleControlsAutoHide()
        }
        btnVideoAspect.alpha = 0.7f
        btnVideoAspect.setOnClickListener {
            setZoomed(!isZoomed)
            scheduleControlsAutoHide()
        }
        btnSpeed.setOnClickListener {
            speedIndex = (speedIndex + 1) % SPEEDS.size
            val speed = SPEEDS[speedIndex]
            player?.setPlaybackSpeed(speed)
            btnSpeed.text = formatSpeed(speed)
            scheduleControlsAutoHide()
        }
        setupPlaylist(savedInstanceState)
        setupGestures()
        videoRoot.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) layoutSurface()
        }

        seekBarVideo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                tvVideoElapsed.text = formatTime(progress.toLong())
                // Live preview while dragging: only key frames, which decode at once even in 4K.
                val now = System.currentTimeMillis()
                if (isUserTracking && now - lastScrubSeekAtMs >= SCRUB_INTERVAL_MS) {
                    lastScrubSeekAtMs = now
                    player?.seekTo(progress.toLong())
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                isUserTracking = true
                lastScrubSeekAtMs = 0L
                player?.let {
                    setSeekMark(it.currentPosition)
                    setScrubbing(it, true)
                }
                hidePauseBlur()
                player?.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                handler.removeCallbacks(hideControlsRunnable)
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                isUserTracking = false
                player?.setSeekParameters(SeekParameters.EXACT)
                player?.let { setScrubbing(it, false) }
                sb?.let { player?.seekTo(it.progress.toLong()) }
                schedulePauseBlurIfPaused()
                scheduleControlsAutoHide()
            }
        })

        initPlayer()
        if (customSource != null) playSource(customSource) else resolveSource()
    }

    private fun initPlayer() {
        val ultraRam = PerformanceModeManager.isEnabled
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildVideoRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                eventHandler: Handler,
                eventListener: VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long,
                out: ArrayList<Renderer>
            ) {
                // First in the list: AV1 goes to dav1d on every core when there is no AV1
                // hardware decoder; every other format falls through to MediaCodec.
                if (Av1SoftwareDecoder.shouldUse()) {
                    out.add(Av1SoftwareDecoder.createRenderer(allowedVideoJoiningTimeMs, eventHandler, eventListener))
                }
                super.buildVideoRenderers(
                    context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    eventHandler, eventListener, allowedVideoJoiningTimeMs, out
                )
            }
        }
            // If the preferred (hardware) decoder cannot be configured for this stream, try the
            // next one instead of failing: the main reason 4K files "don't play" on some devices.
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
        // Sources are local, so a few MB of queued samples are plenty. ExoPlayer's default video
        // target (~128 MB) kept ~40 MB of 4K samples on the Java heap, which on low-RAM devices
        // means GC pauses and dropped frames.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                if (ultraRam) 2_500 else 5_000,
                if (ultraRam) 8_000 else 15_000,
                1_000,
                2_000
            )
            .setTargetBufferBytes(sampleBufferBytes(Runtime.getRuntime().maxMemory(), ultraRam))
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        val exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setSeekBackIncrementMs(SEEK_STEP_MS)
            .setSeekForwardIncrementMs(SEEK_STEP_MS)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        exoPlayer.setVideoSurfaceView(surfaceView)
        exoPlayer.videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        exoPlayer.addListener(playerListener)
        exoPlayer.addAnalyticsListener(analyticsListener)
        player = exoPlayer
        onPlayerCreated(exoPlayer)
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = player ?: return
            buffering.visibility = if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
            if (playbackState == Player.STATE_READY) {
                val duration = p.duration
                if (duration != C.TIME_UNSET) {
                    seekBarVideo.max = duration.toInt()
                    tvVideoDuration.text = formatTime(duration)
                    positionSeekMark()
                    maybeResume(p, duration)
                }
            }
            if (playbackState == Player.STATE_ENDED) {
                resumeKey?.let { resumeStore.remove(it) }
                // The next video of the folder plays on (not after the last one, nor in PiP).
                val next = playlist?.takeIf { it.hasNext && !isInPip() }?.next(wrap = false)
                if (next != null) {
                    switchTo(next)
                    return
                }
                ivVideoPlayPause.setImageResource(R.drawable.ic_play_arrow_24dp)
                showControls()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            ivVideoPlayPause.setImageResource(if (isPlaying) R.drawable.ic_pause_24dp else R.drawable.ic_play_arrow_24dp)
            if (isInPip()) {
                updatePipParams()
                return
            }
            val p = player
            if (isPlaying) {
                scheduleControlsAutoHide()
            } else if (p == null || VideoGestures.showsControlsWhenStopped(
                    // The scrubbing mode stops playback before the gesture pauses it itself.
                    seekingByGesture = drag == VideoDrag.SEEK || pausedBySeekGesture,
                    playWhenReady = p.playWhenReady,
                    buffering = p.playbackState == Player.STATE_BUFFERING,
                    suppressed = p.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
                )
            ) {
                showControls()
            }
            updatePipParams()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Paused (by the user, the system or leaving): the frame is blurred, for privacy.
            // Not for the pause of the seek gesture itself, nor while buffering.
            if (playWhenReady) {
                handler.removeCallbacks(showPauseBlurRunnable)
                hidePauseBlur()
            } else if (!pausedBySeekGesture && !isUserTracking) {
                handler.removeCallbacks(showPauseBlurRunnable)
                handler.post(showPauseBlurRunnable)
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width == 0 || videoSize.height == 0) return
            videoAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            if (!orientationChosen && rotationMode == 0) {
                orientationChosen = true
                requestedOrientation = if (videoAspect > 1.05f) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
            layoutSurface()
            updatePipParams()
        }

        override fun onTracksChanged(tracks: Tracks) {
            val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: return
            val support = if (video.length > 0) video.getTrackSupport(0) else C.FORMAT_HANDLED
            // No popup over the video (users asked, MT Manager shows none): the video plays
            // anyway, and the stats panel says it exceeds the declared decoder limits.
            if (support == C.FORMAT_EXCEEDS_CAPABILITIES && !exceedsCapabilities) {
                exceedsCapabilities = true
                val format = video.getTrackFormat(0)
                Log.i(TAG, "Video ${format.width}x${format.height} exceeds declared decoder capabilities")
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!isUiAlive) return
            Log.w(TAG, "Playback error ${error.errorCodeName}", error)
            Toast.makeText(
                this@VideoPlayerActivity,
                getString(R.string.om_video_load_error_format, error.errorCodeName),
                Toast.LENGTH_LONG
            ).show()
            showControls()
        }
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            this@VideoPlayerActivity.decoderName = decoderName
            Log.i(TAG, "Video decoder: $decoderName (${initializationDurationMs} ms)")
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            Log.i(TAG, "Video format: ${format.sampleMimeType} ${format.width}x${format.height} @${format.frameRate}")
        }

        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            Log.i(TAG, "Dropped $droppedFrames frames in $elapsedMs ms")
        }
    }

    /** Opens local files and content:// URIs in place; other providers (archives, SMB...) via a cache copy. */
    private fun resolveSource() {
        val path = currentPath
        val uri = externalUri
        if (path != null && !path.isArchivePath && path.isLinuxPath && path.toFile().canRead()) {
            play(Uri.fromFile(path.toFile()))
            return
        }
        if (path == null && uri != null) {
            play(uri)
            return
        }
        buffering.visibility = View.VISIBLE
        sourceJob?.cancel()
        sourceJob = lifecycleScope.launch {
            try {
                val copy = withContext(Dispatchers.IO) {
                    val rawName = tvVideoTitle.text?.toString() ?: "video.mp4"
                    val ext = rawName.substringAfterLast('.', "mp4").takeIf { it.isNotBlank() && it.length <= 6 } ?: "mp4"
                    val temp = File(cacheDir, "video_preview_${System.currentTimeMillis()}.$ext")
                    path!!.newInputStream().use { input ->
                        FileOutputStream(temp).use { output -> input.copyTo(output, bufferSize = 256 * 1024) }
                    }
                    temp
                }
                if (!isUiAlive) {
                    copy.delete()
                    return@launch
                }
                tempFile = copy
                play(Uri.fromFile(copy))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (isUiAlive) {
                    Toast.makeText(
                        this@VideoPlayerActivity,
                        getString(R.string.om_video_load_error_format, e.message ?: ""),
                        Toast.LENGTH_SHORT
                    ).show()
                    finish()
                }
            }
        }
    }

    private fun play(uri: Uri) {
        val p = player ?: return
        p.setMediaItem(MediaItem.fromUri(uri))
        startPlayback(p)
    }

    private fun playSource(source: MediaSource) {
        val p = player ?: return
        p.setMediaSource(source)
        startPlayback(p)
    }

    private fun startPlayback(p: ExoPlayer) {
        p.prepare()
        p.playWhenReady = true
        handler.removeCallbacks(progressRunnable)
        handler.post(progressRunnable)
    }

    /** Sizes the SurfaceView to the video aspect: letterboxed (fit) or cropped to fill (zoom). */
    private fun layoutSurface() {
        val width = videoRoot.width
        val height = videoRoot.height
        if (width == 0 || height == 0 || videoAspect <= 0f) return
        val viewAspect = width.toFloat() / height
        val fitWidth: Int
        val fitHeight: Int
        if ((videoAspect > viewAspect) != isZoomed) {
            fitWidth = width
            fitHeight = (width / videoAspect).toInt()
        } else {
            fitHeight = height
            fitWidth = (height * videoAspect).toInt()
        }
        val surfaceLp = surfaceView.layoutParams as FrameLayout.LayoutParams
        if (surfaceLp.width != fitWidth || surfaceLp.height != fitHeight) {
            surfaceLp.width = fitWidth
            surfaceLp.height = fitHeight
            surfaceLp.gravity = android.view.Gravity.CENTER
            surfaceView.layoutParams = surfaceLp
        }
        // Overscan the pause overlay slightly so no subpixel punch-hole seam shows at the edge.
        val blurW = (fitWidth + 4).coerceAtMost(width)
        val blurH = (fitHeight + 4).coerceAtMost(height)
        val blurLp = ivPauseBlur.layoutParams as FrameLayout.LayoutParams
        if (blurLp.width != blurW || blurLp.height != blurH) {
            blurLp.width = blurW
            blurLp.height = blurH
            blurLp.gravity = android.view.Gravity.CENTER
            ivPauseBlur.layoutParams = blurLp
        }
    }

    /**
     * Gestures of a full player: tap (controls), double tap (±10 s / pause), horizontal drag
     * (seek with a live preview), vertical drag on the left (brightness) or the right (volume),
     * long press (2× while held) and pinch (fit or fill the screen).
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                toggleControls()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val third = videoRoot.width / 3f
                when {
                    e.x < third -> seekBy(-SEEK_STEP_MS)
                    e.x > third * 2 -> seekBy(SEEK_STEP_MS)
                    else -> togglePlayPause()
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (drag == VideoDrag.NONE && !isPinching) startSpeedHold()
            }
        })
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private var factor = 1f

            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                factor = 1f
                isPinching = true
                endDrag(commit = false)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                factor *= detector.scaleFactor
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                when {
                    factor > 1.12f && !isZoomed -> setZoomed(true)
                    factor < 0.89f && isZoomed -> setZoomed(false)
                }
            }
        })
        val slop = ViewConfiguration.get(this).scaledTouchSlop * 1.5f
        videoRoot.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isPinching = false
                    drag = VideoDrag.NONE
                    dragRejected = false
                    dragStartX = event.x
                    dragStartY = event.y
                    dragZone = dragZoneAt(event.y)
                }
                MotionEvent.ACTION_MOVE -> if (!isPinching && !isSpeedHeld && !dragRejected && event.pointerCount == 1) {
                    if (drag == VideoDrag.NONE) {
                        val kind = VideoGestures.classify(
                            event.x - dragStartX, event.y - dragStartY, slop, dragStartX, videoRoot.width
                        )
                        if (kind != VideoDrag.NONE && !VideoGestures.allowedIn(dragZone, kind)) {
                            // Started on the time bar or on the system's edge (swipe up to go
                            // home): that gesture is theirs, not the player's.
                            dragRejected = true
                            if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Gesture ignored $kind in $dragZone")
                        } else {
                            drag = kind
                            if (drag != VideoDrag.NONE) beginDrag(event)
                        }
                    }
                    if (drag != VideoDrag.NONE) updateDrag(event)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    endDrag(commit = event.actionMasked == MotionEvent.ACTION_UP)
                    stopSpeedHold()
                }
            }
            // A drag or pinch is not also a tap, double tap or long press.
            if (drag == VideoDrag.NONE && !isPinching) {
                detector.onTouchEvent(event)
            } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                detector.onTouchEvent(cancel)
                cancel.recycle()
            }
            true
        }
    }

    private var drag = VideoDrag.NONE
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragStartPositionMs = 0L
    private var dragTargetMs = 0L
    private var dragStartBrightness = 0.5f
    private var dragStartVolume = 0
    private var isPinching = false
    private var isSpeedHeld = false
    private var lastGestureSeekAtMs = 0L

    /**
     * Where a drag starting at [y] would clash: the system's gesture edges (bottom: swipe up to go
     * home; top: notifications) take every drag, the time bar (while shown) takes vertical ones.
     */
    private fun dragZoneAt(y: Float): DragZone {
        val insets = androidx.core.view.ViewCompat.getRootWindowInsets(videoRoot)
        val gestures = insets?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemGestures())
        val mandatory = insets?.getInsets(androidx.core.view.WindowInsetsCompat.Type.mandatorySystemGestures())
        val minEdge = 20 * resources.displayMetrics.density
        val bottomEdge = maxOf(gestures?.bottom ?: 0, mandatory?.bottom ?: 0).toFloat().coerceAtLeast(minEdge)
        val topEdge = maxOf(gestures?.top ?: 0, mandatory?.top ?: 0).toFloat().coerceAtLeast(minEdge)
        if (y >= videoRoot.height - bottomEdge || y <= topEdge) return DragZone.SYSTEM_EDGE
        if (isControlsVisible && overlayControls.visibility == View.VISIBLE) {
            val bar = IntArray(2)
            val root = IntArray(2)
            bottomBar.getLocationInWindow(bar)
            videoRoot.getLocationInWindow(root)
            val barTop = bar[1] - root[1] - 16 * resources.displayMetrics.density
            if (y >= barTop) return DragZone.SEEK_BAR
        }
        return DragZone.FREE
    }

    private val audioManager: AudioManager by lazy { getSystemService(AudioManager::class.java) }

    private fun beginDrag(event: MotionEvent) {
        handler.removeCallbacks(hideSeekFeedbackRunnable)
        when (drag) {
            VideoDrag.SEEK -> {
                val p = player ?: run { drag = VideoDrag.NONE; return }
                dragStartPositionMs = p.currentPosition
                dragTargetMs = dragStartPositionMs
                lastGestureSeekAtMs = 0L
                // Preview with key frames: they decode at once, even in 4K.
                p.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                setScrubbing(p, true)
                // Paused while the finger moves (the preview frames are not fought by playback),
                // played again on release if it was playing. The bar follows the finger and a dot
                // stays where the video was, to go back there with a tap.
                resumeAfterSeekGesture = p.playWhenReady
                if (p.playWhenReady) {
                    pausedBySeekGesture = true
                    p.pause()
                }
                handler.removeCallbacks(showPauseBlurRunnable)
                hidePauseBlur()
                isUserTracking = true
                setSeekMark(dragStartPositionMs)
                // Hidden controls stay hidden (a1015); shown ones stay while the finger moves.
                handler.removeCallbacks(hideControlsRunnable)
            }
            VideoDrag.BRIGHTNESS -> {
                val current = window.attributes.screenBrightness
                dragStartBrightness = if (current >= 0f) current else systemBrightness()
            }
            VideoDrag.VOLUME -> dragStartVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            VideoDrag.NONE -> Unit
        }
        // The value of the gesture takes the place of play/pause; back when it goes away.
        centerControls.visibility = View.INVISIBLE
        // Start from where the finger is now, so the value does not jump by the slop.
        dragStartX = event.x
        dragStartY = event.y
    }

    private fun updateDrag(event: MotionEvent) {
        when (drag) {
            VideoDrag.SEEK -> {
                val p = player ?: return
                val duration = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                dragTargetMs = VideoGestures.seekTarget(
                    dragStartPositionMs, event.x - dragStartX, videoRoot.width, duration
                )
                if (duration > 0) seekBarVideo.progress = dragTargetMs.toInt()
                tvVideoElapsed.text = formatTime(dragTargetMs)
                showGestureFeedback(
                    VideoGestures.seekLabel(dragStartPositionMs, dragTargetMs, duration),
                    if (dragTargetMs < dragStartPositionMs) R.drawable.ic_gesture_fast_rewind_32dp
                    else R.drawable.ic_gesture_fast_forward_32dp
                )
                val now = System.currentTimeMillis()
                if (now - lastGestureSeekAtMs >= SCRUB_INTERVAL_MS) {
                    lastGestureSeekAtMs = now
                    p.seekTo(dragTargetMs)
                }
            }
            VideoDrag.BRIGHTNESS -> {
                val value = VideoGestures.brightness(dragStartBrightness, event.y - dragStartY, videoRoot.height)
                window.attributes = window.attributes.apply { screenBrightness = value }
                showGestureFeedback(
                    getString(R.string.om_video_brightness, (value * 100).roundToInt()),
                    R.drawable.ic_gesture_brightness_32dp
                )
            }
            VideoDrag.VOLUME -> {
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val value = VideoGestures.volume(dragStartVolume, event.y - dragStartY, videoRoot.height, max)
                if (value != audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
                }
                showGestureFeedback(
                    getString(R.string.om_video_volume, value * 100 / max.coerceAtLeast(1)),
                    when {
                        value == 0 -> R.drawable.ic_gesture_volume_off_32dp
                        value * 2 < max -> R.drawable.ic_gesture_volume_down_32dp
                        else -> R.drawable.ic_gesture_volume_up_32dp
                    }
                )
            }
            VideoDrag.NONE -> Unit
        }
    }

    private fun endDrag(commit: Boolean) {
        val ended = drag
        drag = VideoDrag.NONE
        if (ended == VideoDrag.NONE) return
        val pausedForSeek = pausedBySeekGesture
        val resumedAfterSeek = resumeAfterSeekGesture
        if (ended == VideoDrag.SEEK) {
            isUserTracking = false
            player?.let { p ->
                p.setSeekParameters(SeekParameters.EXACT)
                setScrubbing(p, false)
                if (commit) p.seekTo(dragTargetMs)
                if (resumeAfterSeekGesture) p.play() else schedulePauseBlurIfPaused()
            }
            pausedBySeekGesture = false
            resumeAfterSeekGesture = false
            // Cut short by leaving (it does not play on): paused for real, so with the controls.
            if (pausedForSeek && !resumedAfterSeek) showControls()
            scheduleControlsAutoHide()
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            Log.i(TAG, when (ended) {
                VideoDrag.SEEK -> "Gesture seek from=$dragStartPositionMs to=$dragTargetMs " +
                    "paused=$pausedForSeek resumed=$resumedAfterSeek"
                VideoDrag.BRIGHTNESS -> "Gesture brightness=${window.attributes.screenBrightness} from=$dragStartBrightness"
                VideoDrag.VOLUME -> "Gesture volume=${audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)}" +
                    "/${audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)} from=$dragStartVolume"
                VideoDrag.NONE -> ""
            })
        }
        handler.removeCallbacks(hideSeekFeedbackRunnable)
        handler.postDelayed(hideSeekFeedbackRunnable, 600)
    }

    private fun systemBrightness(): Float = try {
        android.provider.Settings.System.getInt(
            contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS
        ) / 255f
    } catch (_: Exception) {
        0.5f
    }

    /** The value of a gesture, with its icon above it (brightness, volume, seek, speed). */
    /** 0 = automatic (by the video's shape), 1 = landscape, 2 = portrait, 3 = the sensor (auto-rotate). */
    private var rotationMode = 0

    /** The rotate button: automatic → landscape → portrait → auto-rotate (sensor) → automatic. */
    private fun cycleRotation() {
        rotationMode = (rotationMode + 1) % 4
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_ROTATION, rotationMode).apply()
        val (orientation, label) = when (rotationMode) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE to R.string.om_video_rotation_landscape
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT to R.string.om_video_rotation_portrait
            3 -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR to R.string.om_video_rotation_sensor
            else -> (if (videoAspect > 1.05f) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) to R.string.om_video_rotation_auto
        }
        requestedOrientation = orientation
        handler.removeCallbacks(hideSeekFeedbackRunnable)
        showGestureFeedback(getString(label), R.drawable.ic_screen_rotation_24dp)
        handler.postDelayed(hideSeekFeedbackRunnable, 1200)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Rotation mode $rotationMode orientation=$orientation")
    }

    private fun showGestureFeedback(text: String, iconRes: Int = 0) {
        tvSeekFeedback.text = text
        if (tvSeekFeedback.tag != iconRes) {
            tvSeekFeedback.tag = iconRes
            tvSeekFeedback.setCompoundDrawablesRelativeWithIntrinsicBounds(0, iconRes, 0, 0)
        }
        tvSeekFeedback.visibility = View.VISIBLE
    }

    /** Long press: 2× while the finger stays down, then back to the chosen speed. */
    private fun startSpeedHold() {
        val p = player ?: return
        if (!p.isPlaying) return
        isSpeedHeld = true
        p.setPlaybackSpeed(VideoGestures.HOLD_SPEED)
        me.zhanghai.android.files.util.Haptics.longPress(videoRoot)
        handler.removeCallbacks(hideSeekFeedbackRunnable)
        showGestureFeedback(formatSpeed(VideoGestures.HOLD_SPEED), R.drawable.ic_gesture_fast_forward_32dp)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Gesture speed hold ${VideoGestures.HOLD_SPEED}")
    }

    private fun stopSpeedHold() {
        if (!isSpeedHeld) return
        isSpeedHeld = false
        player?.setPlaybackSpeed(SPEEDS[speedIndex])
        handler.removeCallbacks(hideSeekFeedbackRunnable)
        handler.postDelayed(hideSeekFeedbackRunnable, 300)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Gesture speed back ${SPEEDS[speedIndex]}")
    }

    private fun setZoomed(zoomed: Boolean) {
        isZoomed = zoomed
        btnVideoAspect.alpha = if (isZoomed) 1f else 0.7f
        layoutSurface()
        handler.removeCallbacks(hideSeekFeedbackRunnable)
        showGestureFeedback(getString(if (isZoomed) R.string.om_video_fill else R.string.om_video_fit))
        handler.postDelayed(hideSeekFeedbackRunnable, 900)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Gesture zoom=${if (isZoomed) "fill" else "fit"}")
    }

    private fun seekBy(deltaMs: Long) {
        val p = player ?: return
        val duration = p.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        p.seekTo((p.currentPosition + deltaMs).coerceIn(0, duration))
        tvSeekFeedback.text = if (deltaMs > 0) "+${deltaMs / 1000} s" else "−${-deltaMs / 1000} s"
        tvSeekFeedback.visibility = View.VISIBLE
        handler.removeCallbacks(hideSeekFeedbackRunnable)
        handler.postDelayed(hideSeekFeedbackRunnable, 700)
    }

    private fun maybeResume(p: ExoPlayer, durationMs: Long) {
        if (resumeChecked) return
        resumeChecked = true
        val key = resumeKey ?: return
        val saved = resumeStore.get(key) ?: return
        if (!shouldRememberPosition(saved, durationMs) || p.currentPosition > RESUME_EDGE_MS) return
        p.seekTo(saved)
        Log.i(TAG, "Resumed at $saved ms")
        Toast.makeText(this, getString(R.string.om_video_resumed, formatTime(saved)), Toast.LENGTH_SHORT).show()
    }

    /** Notes once when a software decoder drops most frames of a big video. */
    private fun checkDecoderKeepsUp(p: ExoPlayer) {
        if (struggleReported || !p.isPlaying) return
        val format = p.videoFormat ?: return
        if (minOf(format.width, format.height) < 1440) return
        val counters = p.videoDecoderCounters ?: return
        val software = isSoftwareDecoder(decoderName)
        if (isDecoderStruggling(counters.renderedOutputBufferCount, counters.droppedBufferCount, software)) {
            struggleReported = true
            // Logged and shown in the stats panel only, no popup over the video.
            Log.i(TAG, "Software decoder cannot keep up with ${format.width}x${format.height}")
        }
    }

    private fun updateStats() {
        val p = player ?: return
        val format = p.videoFormat
        val counters = p.videoDecoderCounters
        val now = System.currentTimeMillis()
        val rendered = counters?.renderedOutputBufferCount ?: 0
        // Decoded = shown + decoded too late to show: what the decoder itself manages per second.
        val decoded = rendered + (counters?.droppedBufferCount ?: 0)
        if (lastStatsAtMs > 0 && now - lastStatsAtMs >= 900) {
            measuredFps = (rendered - lastRenderedFrames) * 1000f / (now - lastStatsAtMs)
            decodedFps = (decoded - lastDecodedFrames) * 1000f / (now - lastStatsAtMs)
            lastRenderedFrames = rendered
            lastDecodedFrames = decoded
            lastStatsAtMs = now
        } else if (lastStatsAtMs == 0L) {
            lastRenderedFrames = rendered
            lastDecodedFrames = decoded
            lastStatsAtMs = now
        }
        val isDav1d = decoderName?.contains("libdav1d", ignoreCase = true) == true
        val software = decoderName != null && isSoftwareDecoder(decoderName)
        tvStats.text = buildString {
            append(decoderName ?: "—")
            if (decoderName != null) append(if (isSoftwareDecoder(decoderName)) " · software" else " · hardware")
            append('\n')
            if (format != null) {
                append(format.sampleMimeType?.substringAfter('/') ?: "?")
                append("  ").append(format.width).append('×').append(format.height)
                if (format.frameRate > 0) append(String.format(Locale.ROOT, " @ %.2f", format.frameRate))
                append('\n')
            }
            if (isDav1d) {
                append("dav1d ").append(Av1SoftwareDecoder.modeLabel())
                append(" · ").append(Runtime.getRuntime().availableProcessors()).append(" cores\n")
            }
            append(String.format(Locale.ROOT, "fps %.1f  ×%s", measuredFps, formatSpeed(SPEEDS[speedIndex])))
            append(String.format(Locale.ROOT, "  decoded %.1f/s\n", decodedFps))
            append("dropped ").append(counters?.droppedBufferCount ?: 0)
            append(" / rendered ").append(rendered)
            if (isDav1d) {
                append(" / not decoded ").append(androidx.media3.decoder.av1.Libdav1dVideoRenderer.skippedNonReferenceInputs)
                val share = androidx.media3.decoder.av1.Libdav1dVideoRenderer.skipShare
                if (share > 0.005) append(String.format(Locale.ROOT, " (skip %.0f%%)", share * 100))
            }
            // When the processor is the limit, say it plainly instead of leaving a low number.
            val target = (format?.frameRate ?: 0f) * SPEEDS[speedIndex]
            if (software && target > 0 && decodedFps > 0 && decodedFps < target * 0.8f && p.isPlaying) {
                append(String.format(Locale.ROOT, "\nCPU limit: decodes %.0f of %.0f fps", decodedFps, target))
            }
            if (exceedsCapabilities) append("\nexceeds declared decoder caps")
        }
    }

    /**
     * Media3's scrubbing mode while the finger moves (bar or gesture): rapid seeks are coalesced
     * and only video is decoded; turned off before the last, exact seek.
     */
    private fun setScrubbing(p: ExoPlayer, enabled: Boolean) {
        if (p.isScrubbingModeEnabled != enabled) {
            runCatching { p.setScrubbingModeEnabled(enabled) }
        }
    }

    private fun setSeekMark(positionMs: Long) {
        seekMarkMs = positionMs
        positionSeekMark()
    }

    private fun positionSeekMark() {
        val max = seekBarVideo.max
        val track = seekBarVideo.width - seekBarVideo.paddingLeft - seekBarVideo.paddingRight
        if (seekMarkMs < 0 || max <= 0 || track <= 0) {
            seekMark.visibility = View.GONE
            return
        }
        val markWidth = if (seekMark.width > 0) seekMark.width else (24 * resources.displayMetrics.density).toInt()
        val fraction = (seekMarkMs.toFloat() / max).coerceIn(0f, 1f)
        val x = seekBarVideo.paddingLeft + track * fraction - markWidth / 2f
        seekMark.translationX = if (seekBarVideo.layoutDirection == View.LAYOUT_DIRECTION_RTL) -x else x
        seekMark.visibility = View.VISIBLE
    }

    /** Tap on the dot: back to where the video was; the dot moves to where it was just now. */
    private fun jumpToSeekMark() {
        val p = player ?: return
        if (seekMarkMs < 0) return
        val here = p.currentPosition
        p.seekTo(seekMarkMs)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Seek mark back to=$seekMarkMs from=$here")
        setSeekMark(here)
        scheduleControlsAutoHide()
    }

    private fun schedulePauseBlurIfPaused() {
        handler.removeCallbacks(showPauseBlurRunnable)
        if (player?.playWhenReady == false) {
            // After the new frame is on screen, not the one before the seek.
            handler.postDelayed(showPauseBlurRunnable, PAUSE_BLUR_AFTER_SEEK_MS)
        }
    }

    /**
     * Privacy while paused: the current frame is captured at low resolution via PixelCopy,
     * pre-blurred and dimmed across 3 border-clamped passes (eliminating View RenderEffect
     * edge shimmer over SurfaceView), and drawn opaque over the paused frame.
     */
    private fun showPauseBlur() {
        val p = player ?: return
        if (pauseBlurShown || p.playWhenReady || isUserTracking || drag == VideoDrag.SEEK) return
        // A small window on top of other apps: the paused frame stays as it is.
        if (isInPip()) return
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        pauseBlurShown = true
        val width = surfaceView.width
        val height = surfaceView.height
        val spec = pauseBlurSpec
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && width > 0 && height > 0 &&
            surfaceView.holder.surface?.isValid == true && videoAspect > 0f) {
            val (copyW, copyH) = PauseBlurProcessor.captureSize(width, height, spec.maxDimension)
            val small = Bitmap.createBitmap(copyW, copyH, Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(surfaceView, small, { result ->
                    val processed = if (result == PixelCopy.SUCCESS) {
                        runCatching {
                            PauseBlurProcessor.blurBitmapInPlace(small, spec)
                            small
                        }.getOrNull()
                    } else {
                        null
                    }
                    revealPauseBlur(processed)
                }, handler)
            } catch (e: Exception) {
                revealPauseBlur(null)
            }
        } else {
            revealPauseBlur(null)
        }
    }

    private fun revealPauseBlur(frame: Bitmap?) {
        if (!pauseBlurShown || isFinishing) return
        val view = ivPauseBlur
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.setRenderEffect(null)
        }
        view.clearColorFilter()
        if (frame != null) {
            val drawable = android.graphics.drawable.BitmapDrawable(resources, frame).apply {
                isFilterBitmap = true
                @Suppress("DEPRECATION")
                setDither(true)
            }
            view.setImageDrawable(drawable)
            view.setBackgroundColor(Color.TRANSPARENT)
        } else {
            view.setImageDrawable(null)
            view.setBackgroundColor(Color.argb(225, 0, 0, 0))
        }
        view.animate().cancel()
        if (view.visibility != View.VISIBLE) {
            view.alpha = 0f
            view.visibility = View.VISIBLE
        }
        view.animate().alpha(1f).setDuration(PAUSE_BLUR_FADE_MS).start()
        if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Pause blur shown frame=${frame != null}")
    }

    private fun hidePauseBlur() {
        if (!pauseBlurShown) return
        pauseBlurShown = false
        ivPauseBlur.animate().cancel()
        ivPauseBlur.animate().alpha(0f).setDuration(PAUSE_BLUR_FADE_MS).withEndAction {
            if (!pauseBlurShown) {
                ivPauseBlur.visibility = View.GONE
                ivPauseBlur.setImageDrawable(null)
            }
        }.start()
        if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Pause blur hidden")
    }

    /**
     * Play/pause from a keyboard, a TV remote or a headset button (and the space bar), like any
     * player: the activity has no media session, so these keys come to the window.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val p = player ?: return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_SPACE -> {
                if (event.repeatCount == 0) togglePlayPause()
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (!p.isPlaying) togglePlayPause()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> p.pause()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> p.seekForward()
            KeyEvent.KEYCODE_MEDIA_REWIND -> p.seekBack()
            KeyEvent.KEYCODE_MEDIA_NEXT -> if (playlist != null) playNext() else return super.onKeyDown(keyCode, event)
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (playlist != null) playPrevious() else return super.onKeyDown(keyCode, event)
            else -> return super.onKeyDown(keyCode, event)
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Media key $keyCode playing=${p.playWhenReady}")
        return true
    }

    private fun togglePlayPause() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) {
            p.seekTo(0)
            p.play()
        } else if (p.isPlaying) {
            p.pause()
        } else {
            p.play()
        }
    }

    private fun toggleControls() {
        if (isControlsVisible) hideControls() else {
            showControls()
            scheduleControlsAutoHide()
        }
    }

    private fun showControls() {
        if (isInPip()) return
        isControlsVisible = true
        overlayControls.visibility = View.VISIBLE
        overlayControls.animate().alpha(1.0f).setDuration(200).start()
    }

    private fun hideControls() {
        if (player?.isPlaying != true) return
        isControlsVisible = false
        overlayControls.animate().alpha(0.0f).setDuration(300).withEndAction {
            overlayControls.visibility = View.GONE
        }.start()
        hideSystemUI()
    }

    private fun scheduleControlsAutoHide() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, 3500)
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUI() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }

    override fun onStart() {
        super.onStart()
        if (releasedWhileHidden) {
            // Released while hidden (the vault): back where it was, paused (and blurred), or
            // closed when it cannot come back (the vault locked meanwhile: its list asks again).
            if (!canResumeAfterHidden()) {
                finish()
                return
            }
            val source = createCustomSource()
            if (source == null) {
                finish()
                return
            }
            releasedWhileHidden = false
            initPlayer()
            player?.let { p ->
                p.setMediaSource(source)
                p.seekTo(hiddenPositionMs)
                p.prepare()
                p.playWhenReady = false
            }
            Log.i(TAG, "Reopened after being hidden at ${hiddenPositionMs} ms")
        }
        handler.removeCallbacks(progressRunnable)
        if (player != null) handler.post(progressRunnable)
        // Back while paused: veiled again once the frame is on screen.
        if (player?.playWhenReady == false) schedulePauseBlurIfPaused()
    }

    override fun onStop() {
        super.onStop()
        // The picture-in-picture window was closed: playback ends there, like any player.
        val closedFromPip = isInPip()
        player?.let { p ->
            val counters = p.videoDecoderCounters
            Log.i(
                TAG, "Summary decoder=$decoderName rendered=${counters?.renderedOutputBufferCount ?: 0} " +
                    "dropped=${counters?.droppedBufferCount ?: 0} skipped=${counters?.skippedOutputBufferCount ?: 0} " +
                    "notDecoded=${androidx.media3.decoder.av1.Libdav1dVideoRenderer.skippedNonReferenceInputs} " +
                    "mode=${androidx.media3.decoder.av1.Libdav1dVideoRenderer.speedFlags} " +
                    "positionMs=${p.currentPosition}"
            )
            val key = resumeKey
            if (key != null && p.duration != C.TIME_UNSET && p.playbackState != Player.STATE_ENDED) {
                resumeStore.put(key, p.currentPosition, p.duration)
            }
        }
        // A gesture cut short by leaving: ended without playing on, nor seeking.
        resumeAfterSeekGesture = false
        endDrag(commit = false)
        stopSpeedHold()
        // Free the decoder while hidden; position and media item are kept.
        player?.pause()
        handler.removeCallbacks(progressRunnable)
        handler.removeCallbacks(showPauseBlurRunnable)
        if (releasesWhenHidden && !isChangingConfigurations) {
            player?.let { p ->
                hiddenPositionMs = p.currentPosition
                releasedWhileHidden = true
                p.removeListener(playerListener)
                p.removeAnalyticsListener(analyticsListener)
                p.release()
            }
            player = null
        }
        if (closedFromPip && !isFinishing) {
            if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "PiP closed")
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        leavingInApp = false
        updatePipParams()
    }

    private fun isInPip(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode

    private fun pipSupported(): Boolean =
        allowsPictureInPicture && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /**
     * Entering picture-in-picture on Home: off by default (a video suddenly floating over the
     * launcher surprises in a file manager); a long press on the PiP button turns it on.
     */
    private fun autoPip(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_AUTO_PIP, false)

    private fun setupPip() {
        val button = findViewById<ImageButton>(R.id.btnVideoPip)
        if (!pipSupported()) return
        button.visibility = View.VISIBLE
        button.setOnClickListener { enterPip() }
        button.setOnLongClickListener {
            val auto = !autoPip()
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_AUTO_PIP, auto).apply()
            Toast.makeText(
                this, if (auto) R.string.om_video_pip_auto_on else R.string.om_video_pip_auto_off,
                Toast.LENGTH_SHORT
            ).show()
            updatePipParams()
            scheduleControlsAutoHide()
            true
        }
        ContextCompat.registerReceiver(
            this, pipActionReceiver, android.content.IntentFilter(ACTION_PIP),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        pipReceiverRegistered = true
    }

    private fun enterPip(): Boolean {
        if (!pipSupported() || isInPip()) return false
        val entered = try {
            enterPictureInPictureMode(buildPipParams())
        } catch (e: IllegalStateException) {
            false
        }
        // Turned off for the app in the system settings: say so instead of doing nothing.
        if (!entered) Toast.makeText(this, R.string.om_video_pip_disabled, Toast.LENGTH_SHORT).show()
        return entered
    }

    private fun updatePipParams() {
        if (!pipSupported()) return
        runCatching { setPictureInPictureParams(buildPipParams()) }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        if (videoAspect > 0f) {
            // The system takes 1:2.39 to 2.39:1; a wider or taller video is cropped to it.
            builder.setAspectRatio(Rational((videoAspect * 1000).toInt().coerceIn(419, 2390), 1000))
        }
        val rect = Rect()
        if (::surfaceView.isInitialized && surfaceView.getGlobalVisibleRect(rect)) builder.setSourceRectHint(rect)
        val playing = player?.playWhenReady == true
        builder.setActions(
            listOf(
                pipAction(PIP_REWIND, R.drawable.ic_replay_10_24dp, R.string.om_video_pip_rewind),
                if (playing) {
                    pipAction(PIP_PLAY_PAUSE, R.drawable.ic_pause_24dp, R.string.om_video_pip_pause)
                } else {
                    pipAction(PIP_PLAY_PAUSE, R.drawable.ic_play_arrow_24dp, R.string.om_video_pip_play)
                },
                pipAction(PIP_FORWARD, R.drawable.ic_forward_10_24dp, R.string.om_video_pip_forward)
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Android 12+: Home while playing slides the video into the small window.
            builder.setAutoEnterEnabled(playing && autoPip() && !leavingInApp)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun pipAction(action: Int, icon: Int, title: Int): RemoteAction {
        val intent = Intent(ACTION_PIP).setPackage(packageName).putExtra(EXTRA_PIP_ACTION, action)
        val pending = PendingIntent.getBroadcast(
            this, action, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = getString(title)
        return RemoteAction(Icon.createWithResource(this, icon), text, text, pending)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 8-11 (12+ enters by itself, see buildPipParams): Home or Recents while playing.
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S &&
            !leavingInApp && !isLocating && !isFinishing && player?.isPlaying == true && autoPip()
        ) {
            enterPip()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            // Only the picture: no controls, feedback, stats or blur in the small window.
            handler.removeCallbacks(hideControlsRunnable)
            handler.removeCallbacks(showPauseBlurRunnable)
            endDrag(commit = false)
            stopSpeedHold()
            overlayControls.animate().cancel()
            overlayControls.alpha = 0f
            overlayControls.visibility = View.GONE
            isControlsVisible = false
            tvSeekFeedback.visibility = View.GONE
            hidePauseBlur()
        } else if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            // Back to full screen.
            hideSystemUI()
            showControls()
            scheduleControlsAutoHide()
            if (player?.playWhenReady == false) schedulePauseBlurIfPaused()
        } else if (!isFinishing) {
            // The small window was closed (and the activity already stopped).
            if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "PiP closed")
            finish()
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            Log.i(TAG, "PiP mode=$isInPictureInPictureMode positionMs=${player?.currentPosition} playing=${player?.playWhenReady}")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // The video playing now and the selection survive a rotation or the process being killed.
        playlist?.let {
            outState.putInt(STATE_PLAYLIST_INDEX, it.currentIndex)
            outState.putBoolean(STATE_SHUFFLED, it.isShuffled)
        }
        if (selectedPaths.isNotEmpty()) {
            outState.putStringArrayList(STATE_SELECTED, ArrayList(selectedPaths.map { it.toUri().toString() }))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        sourceJob?.cancel()
        if (pipReceiverRegistered) {
            runCatching { unregisterReceiver(pipActionReceiver) }
            pipReceiverRegistered = false
        }
        handler.removeCallbacksAndMessages(null)
        player?.run {
            removeListener(playerListener)
            removeAnalyticsListener(analyticsListener)
            release()
        }
        player = null
        tempFile?.delete()
        tempFile = null
    }

    private fun setupPlaylist(savedInstanceState: Bundle?) {
        val path = currentPath
        if (hasCustomSource || path == null) return
        savedInstanceState?.getStringArrayList(STATE_SELECTED)?.forEach { uri ->
            runCatching { java8.nio.file.Paths.get(java.net.URI.create(uri)) }.getOrNull()?.let { selectedPaths.add(it) }
        }
        btnSelect.visibility = View.VISIBLE
        btnSelect.setOnClickListener {
            toggleSelectCurrent()
            scheduleControlsAutoHide()
        }
        btnPrevious.setOnClickListener {
            playPrevious()
            scheduleControlsAutoHide()
        }
        btnNext.setOnClickListener {
            playNext()
            scheduleControlsAutoHide()
        }
        btnShuffle.setOnClickListener {
            toggleShuffle()
            scheduleControlsAutoHide()
        }
        updateSelectUi()
        val given = intent.extraPathList
        if (given.size > 1) {
            val index = intent.getIntExtra(EXTRA_PLAYLIST_INDEX, -1).takeIf { given.getOrNull(it) == path }
                ?: given.indexOf(path)
            if (index >= 0) {
                applyPlaylist(VideoPlaylist(given, index), savedInstanceState)
                return
            }
        }
        // Opened from elsewhere (search, Open as…): the other videos of its folder, by name.
        if (!path.isLinuxPath || path.isArchivePath) return
        lifecycleScope.launch {
            val siblings = withContext(Dispatchers.IO) { siblingVideos(path) }
            if (!isUiAlive || playlist != null || currentPath != path) return@launch
            val index = siblings.indexOf(path)
            if (siblings.size > 1 && index >= 0) applyPlaylist(VideoPlaylist(siblings, index), savedInstanceState)
        }
    }

    private fun siblingVideos(path: Path): List<Path> {
        val dir = path.toFile().parentFile ?: return emptyList()
        val files = dir.listFiles() ?: return emptyList()
        val name = path.fileName.toString()
        return files.asSequence()
            .filter { it.isFile && !it.name.startsWith('.') }
            .filter { it.name == name || MimeType.guessFromExtension(it.extension).isVideo }
            .sortedWith(compareBy(VideoPlaylist.NATURAL_ORDER) { it.name })
            .map { path.resolveSibling(it.name) }
            .toList()
    }

    private fun applyPlaylist(list: VideoPlaylist<Path>, savedInstanceState: Bundle?) {
        playlist = list
        // Shuffle lasts while the player is open: every video opened from a panel starts in that
        // panel's order (Telegram 930: a Shuffle left on from before looked like the sort ignored).
        if (savedInstanceState?.getBoolean(STATE_SHUFFLED, false) == true) list.setShuffled(true)
        // Back from a rotation or a killed process: the video that was playing, not the first one.
        val saved = savedInstanceState?.getInt(STATE_PLAYLIST_INDEX, -1) ?: -1
        if (saved >= 0 && saved != list.currentIndex) {
            list.select(saved)?.let { path ->
                if (player != null) {
                    switchTo(path)
                } else {
                    // Still in onCreate: the source is resolved right after, for this path.
                    currentPath = path
                    intent.extraPath = path
                    tvVideoTitle.text = path.fileName?.toString() ?: getString(R.string.om_video_title)
                    updateSelectUi()
                }
            }
        }
        updatePlaylistUi()
        updateShuffleUi()
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            Log.i(TAG, "Playlist size=${list.size} index=${list.currentIndex} shuffled=${list.isShuffled} " +
                "order=${list.items.take(10).joinToString(",") { it.fileName.toString() }}")
        }
    }

    private fun updatePlaylistUi() {
        val visibility = if ((playlist?.size ?: 0) > 1) View.VISIBLE else View.GONE
        btnPrevious.visibility = visibility
        btnNext.visibility = visibility
        btnShuffle.visibility = visibility
    }

    /** Previous: back to the start when a few seconds in (like music players), else the previous video. */
    private fun playPrevious() {
        val list = playlist ?: return
        val p = player
        if (p != null && p.currentPosition > RESTART_INSTEAD_OF_PREVIOUS_MS) {
            p.seekTo(0)
            if (!p.isPlaying) p.play()
            return
        }
        list.previous()?.let { switchTo(it) }
    }

    private fun playNext() {
        playlist?.next()?.let { switchTo(it) }
    }

    private fun toggleShuffle() {
        val list = playlist ?: return
        list.setShuffled(!list.isShuffled)
        updateShuffleUi()
        handler.removeCallbacks(hideSeekFeedbackRunnable)
        showGestureFeedback(
            getString(if (list.isShuffled) R.string.om_video_shuffle_on else R.string.om_video_shuffle_off),
            R.drawable.ic_shuffle_24dp
        )
        handler.postDelayed(hideSeekFeedbackRunnable, 1200)
    }

    private fun updateShuffleUi() {
        val shuffled = playlist?.isShuffled == true
        btnShuffle.alpha = if (shuffled) 1f else 0.5f
        btnShuffle.isSelected = shuffled
    }

    /** Plays [path] in place of the current video (Next, Previous, the end of one). */
    private fun switchTo(path: Path) {
        val p = player ?: return
        if (path == currentPath && p.playbackState != Player.STATE_IDLE) return
        val key = resumeKey
        if (key != null && p.duration != C.TIME_UNSET && p.playbackState != Player.STATE_ENDED) {
            resumeStore.put(key, p.currentPosition, p.duration)
        }
        sourceJob?.cancel()
        p.stop()
        p.clearMediaItems()
        tempFile?.delete()
        tempFile = null
        currentPath = path
        intent.extraPath = path
        resumeChecked = false
        orientationChosen = false
        exceedsCapabilities = false
        struggleReported = false
        seekMarkMs = -1L
        seekMark.visibility = View.GONE
        seekBarVideo.progress = 0
        seekBarVideo.secondaryProgress = 0
        tvVideoElapsed.text = formatTime(0)
        hidePauseBlur()
        tvVideoTitle.text = path.fileName?.toString() ?: getString(R.string.om_video_title)
        updateSelectUi()
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            Log.i(TAG, "Playlist switch index=${playlist?.currentIndex} name=${path.fileName}")
        }
        // The new name shows for a moment, however the video before it ended.
        showControls()
        resolveSource()
    }

    /** What does not fit in the top bar of a 360 dp wide screen: statistics, location and delete. */
    private fun showMoreMenu(anchor: View) {
        handler.removeCallbacks(hideControlsRunnable)
        val tint = getColorStateListByAttr(androidx.appcompat.R.attr.colorControlNormal)
        val popup = PopupMenu(this, anchor)
        fun add(title: Int, icon: Int, action: () -> Unit) {
            val item = popup.menu.add(title).setIcon(icon)
            MenuItemCompat.setIconTintList(item, tint)
            item.setOnMenuItemClickListener {
                action()
                true
            }
        }
        add(R.string.om_video_stats, R.drawable.information_icon_white_24dp) {
            tvStats.visibility = if (tvStats.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            updateStats()
        }
        if (!hasCustomSource) {
            add(R.string.om_smart_open_location, R.drawable.directory_icon_white_24dp) { locateVideoInExplorer() }
        }
        if (canDelete()) add(R.string.delete, R.drawable.delete_icon_white_24dp) { confirmDelete() }
        popup.setForceShowIcon(true)
        popup.setOnDismissListener {
            hideSystemUI()
            scheduleControlsAutoHide()
        }
        popup.show()
    }

    /** Not for a URI of another app, nor for a video inside an archive or a read-only place. */
    protected open fun canDelete(): Boolean =
        currentPath?.let { !it.isArchivePath && !it.fileSystem.isReadOnly } == true

    protected open fun deleteMessage(): String =
        getString(R.string.file_delete_message_file_format, currentPath?.fileName?.toString().orEmpty())

    /** Called with the delete question before it is shown (the vault keeps it out of screenshots). */
    protected open fun onDeleteDialogCreated(dialog: Dialog) {}

    /**
     * Deletes the video like the file list does: to the recycle bin when that is the default, with
     * the job that knows root, SAF and servers (and reports what fails). False when nothing was done.
     */
    protected open fun deleteVideo(): Boolean {
        val path = currentPath ?: return false
        if (DeadManProtectionManager.isDfrootProtectionActive(this) &&
            DeadManProtectionManager.isProtectedFromModification(path)
        ) {
            DeadManProtectionManager.showDirtyFlagProtectionDialog(this)
            return false
        }
        if (Settings.isRecycleBinActive && Settings.MOVE_TO_RECYCLE_BIN_DEFAULT.valueCompat &&
            !path.isInsideRecycleBin
        ) {
            val recycleBin = Settings.recycleBinDirectory
            runCatching {
                val directory = File(recycleBin.toString())
                directory.mkdirs()
                File(directory, ".nomedia").createNewFile()
            }
            FileJobService.move(listOf(path), recycleBin, applicationContext)
            Toast.makeText(this, R.string.files_moved_to_recycle_bin_toast, Toast.LENGTH_SHORT).show()
        } else {
            FileJobService.delete(listOf(path), applicationContext)
        }
        return true
    }

    /** Asks with the name of the video, paused meanwhile so the list does not move on under it. */
    private fun confirmDelete() {
        val resume = player?.playWhenReady == true
        player?.pause()
        val dialog = MaterialAlertDialogBuilder(this)
            .setMessage(deleteMessage())
            .setPositiveButton(R.string.delete) { _, _ -> deleteAndAdvance() }
            .setNegativeButton(android.R.string.cancel) { dialog, _ -> dialog.cancel() }
            .setOnCancelListener { if (resume) player?.play() }
            .create()
        onDeleteDialogCreated(dialog)
        dialog.bindToLifecycle(this).show()
    }

    /** Then the next video of the folder, the previous one after the last, or the list if none is left. */
    private fun deleteAndAdvance() {
        val deleted = currentPath
        val key = resumeKey
        if (!deleteVideo()) return
        if (me.zhanghai.android.files.BuildConfig.DEBUG) Log.i(TAG, "Deleted ${deleted?.fileName}")
        // Lets go of the file, so its position is not remembered on the way out either.
        sourceJob?.cancel()
        player?.stop()
        player?.clearMediaItems()
        key?.let { resumeStore.remove(it) }
        deleted?.let { selectedPaths.remove(it) }
        updateSelectUi()
        val list = playlist
        val next = list?.removeCurrent()
        if (next == null) {
            finish()
            return
        }
        // Rebuilt from the intent if the process is killed: without the deleted video.
        intent.extraPathList = list.items
        intent.putExtra(EXTRA_PLAYLIST_INDEX, list.currentIndex)
        updatePlaylistUi()
        switchTo(next)
    }

    private fun toggleSelectCurrent() {
        val path = currentPath ?: return
        if (!selectedPaths.add(path)) selectedPaths.remove(path)
        updateSelectUi()
        handler.removeCallbacks(hideSeekFeedbackRunnable)
        showGestureFeedback(getString(R.string.om_video_selected_format, selectedPaths.size))
        handler.postDelayed(hideSeekFeedbackRunnable, 1000)
    }

    /** The checkbox of the current video, and the result for the file list (as the image viewer). */
    private fun updateSelectUi() {
        val selected = currentPath?.let { it in selectedPaths } == true
        btnSelect.setImageResource(
            if (selected) R.drawable.ic_check_box_control_normal_24dp
            else R.drawable.ic_check_box_outline_blank_control_normal_24dp
        )
        btnSelect.isSelected = selected
        if (selectedPaths.isNotEmpty()) {
            setResult(Activity.RESULT_OK, Intent().apply { extraPathList = selectedPaths.toList() })
        } else {
            setResult(Activity.RESULT_CANCELED)
        }
    }

    private fun locateVideoInExplorer() {
        if (isLocating) return
        isLocating = true
        leavingInApp = true
        updatePipParams()
        lifecycleScope.launch {
            try {
                val ok = SmartUriPathResolver.locateCurrentOrIncomingInExplorer(
                    this@VideoPlayerActivity,
                    intent,
                    currentPath
                )
                if (!isUiAlive) return@launch
                if (ok) {
                    finish()
                } else {
                    Toast.makeText(this@VideoPlayerActivity, R.string.om_smart_open_error, Toast.LENGTH_SHORT).show()
                }
            } catch (_: Throwable) {
                if (isUiAlive) {
                    Toast.makeText(this@VideoPlayerActivity, R.string.om_smart_open_error, Toast.LENGTH_SHORT).show()
                }
            } finally {
                isLocating = false
                if (!isFinishing) {
                    leavingInApp = false
                    updatePipParams()
                }
            }
        }
    }

    companion object {
        private const val PREFS = "om_video_player"
        private const val KEY_ROTATION = "rotation_mode"
        private const val KEY_AUTO_PIP = "auto_pip"
        private const val STATE_PLAYLIST_INDEX = "playlist_index"
        private const val STATE_SHUFFLED = "playlist_shuffled"
        private const val STATE_SELECTED = "selected"
        const val EXTRA_PLAYLIST_INDEX = "me.zhanghai.android.files.viewer.video.extra.PLAYLIST_INDEX"

        /** Most videos handed over in the intent (the rest of a huge folder is left out). */
        const val PLAYLIST_SIZE_MAX = 1000
        private const val ACTION_PIP = "me.zhanghai.android.files.viewer.video.action.PIP"
        private const val EXTRA_PIP_ACTION = "pip_action"
        private const val PIP_REWIND = 1
        private const val PIP_PLAY_PAUSE = 2
        private const val PIP_FORWARD = 3
        const val EXTRA_DISPLAY_NAME = "me.zhanghai.android.files.viewer.video.extra.DISPLAY_NAME"
        private const val TAG = "OMVideoPlayer"
        private const val SEEK_STEP_MS = 10_000L
        private val SPEEDS = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        private const val NORMAL_SPEED_INDEX = 2
        private const val SCRUB_INTERVAL_MS = 120L
        private const val RESTART_INSTEAD_OF_PREVIOUS_MS = 3_000L
        private const val PAUSE_BLUR_FADE_MS = 220L
        private const val PAUSE_BLUR_AFTER_SEEK_MS = 350L

        fun start(context: Context, path: Path) {
            val intent = Intent(context, VideoPlayerActivity::class.java).apply {
                extraPath = path
            }
            context.startActivity(intent)
        }

        /**
         * An intent for [path] with the folder's [videos] in the list's order as the playlist (as
         * the image viewer gets the images). Started for a result: the videos marked with Select.
         */
        fun intentWithPlaylist(context: Context, path: Path, videos: List<Path>): Intent =
            Intent(context, VideoPlayerActivity::class.java).apply {
                extraPath = path
                val (window, index) = VideoPlaylist.window(videos, path, PLAYLIST_SIZE_MAX)
                if (window.size > 1) {
                    extraPathList = window
                    putExtra(EXTRA_PLAYLIST_INDEX, index)
                }
            }

    }
}
