/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.vault

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import me.zhanghai.android.files.BuildConfig
import me.zhanghai.android.files.R
import me.zhanghai.android.files.vault.VaultAuth.secure
import me.zhanghai.android.files.viewer.video.VideoPlayerActivity
import java.io.File

/**
 * Plays a vault video with the full player (gestures, seek dot, blur when paused) through
 * [OmVaultDataSource]: decrypted by range in memory, instant seeks, nothing remembered (no resume
 * position, no recent files), FLAG_SECURE. The player is released while hidden, so the vault can
 * lock; coming back reopens it where it was, or closes when the vault locked meanwhile.
 */
@OptIn(UnstableApi::class)
class VaultPlayerActivity : VideoPlayerActivity() {
    private val file: File by lazy { File(intent.getStringExtra(EXTRA_PATH).orEmpty()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
    }

    override fun onStart() {
        // Counted as shown first, so the vault is not locked while the player reopens the file.
        VaultSession.screenStarted()
        super.onStart()
    }

    override fun onStop() {
        // The player lets go of the file first (super), then the vault may lock.
        super.onStop()
        VaultSession.screenStopped(isChangingConfigurations)
        // Locked now (nothing else of the vault on screen): closed already in the background, so
        // coming back shows the vault asking for the password, not a player being torn down.
        if (!isChangingConfigurations && !VaultSession.isUnlocked) finish()
    }

    override fun canOpen(): Boolean = VaultSession.isUnlocked

    override fun createCustomSource(): MediaSource? {
        if (!VaultSession.isUnlocked) return null
        return ProgressiveMediaSource.Factory(OmVaultDataSource.Factory(file))
            .createMediaSource(MediaItem.fromUri("omvault://local/${file.name}"))
    }

    override val releasesWhenHidden: Boolean
        get() = true

    override fun canResumeAfterHidden(): Boolean = VaultSession.isUnlocked

    override val remembersPosition: Boolean
        get() = false

    // A vault video never plays in a window on top of other apps.
    override val allowsPictureInPicture: Boolean
        get() = false

    override val pauseBlurSpec: me.zhanghai.android.files.viewer.video.PauseBlurProcessor.Spec
        get() = me.zhanghai.android.files.viewer.video.PauseBlurProcessor.VAULT_SPEC

    // Straight from the vault, as its list does: never through the recycle bin, and the question
    // (with the name) stays out of screenshots like every screen of the vault.
    override fun canDelete(): Boolean = VaultSession.isUnlocked

    override fun deleteMessage(): String =
        getString(R.string.om_vault_delete_confirm, intent.getStringExtra(VideoPlayerActivity.EXTRA_DISPLAY_NAME).orEmpty())

    override fun onDeleteDialogCreated(dialog: Dialog) {
        dialog.secure()
    }

    override fun deleteVideo(): Boolean {
        if (!VaultSession.isUnlocked || !file.delete()) {
            Toast.makeText(this, R.string.file_job_delete_error_title, Toast.LENGTH_SHORT).show()
            return false
        }
        VaultConfig.thumbFile(file).delete()
        return true
    }

    override fun onPlayerCreated(player: ExoPlayer) {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "playback error ${error.errorCodeName}")
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (BuildConfig.DEBUG && reason == Player.DISCONTINUITY_REASON_SEEK) {
                    Log.i(TAG, "player seek toMs=${newPosition.positionMs}")
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (BuildConfig.DEBUG && playbackState == Player.STATE_READY) {
                    Log.i(TAG, "player ready durationMs=${player.duration} positionMs=${player.currentPosition}")
                }
            }
        })
    }

    companion object {
        private const val TAG = "OMVault"
        private const val EXTRA_PATH = "path"

        fun intent(context: Context, file: File, name: String): Intent =
            Intent(context, VaultPlayerActivity::class.java)
                .putExtra(EXTRA_PATH, file.path)
                .putExtra(VideoPlayerActivity.EXTRA_DISPLAY_NAME, name)
    }
}
