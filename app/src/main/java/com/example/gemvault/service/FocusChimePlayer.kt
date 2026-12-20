package com.example.gemvault.service

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper

/**
 * Lightweight 5-second auto-stopping chime helper for timer/Pomodoro completions,
 * phase transitions, and schedule start alarm reminders.
 *
 * Uses [AudioAttributes.USAGE_ALARM] so chimes remain audible when Focus DND is active.
 */
object FocusChimePlayer {

    private const val DEFAULT_CHIME_VOLUME = 0.75f

    private val lock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private var activePlayer: MediaPlayer? = null
    private var stopRunnable: Runnable? = null

    @Volatile
    internal var chimePlayCountForTest: Int = 0
        private set

    @Volatile
    internal var lastChimeDurationMsForTest: Long? = null
        private set

    fun playShortChime(context: Context, durationMs: Long = 5_000L) {
        if (durationMs <= 0L) return
        val appContext = context.applicationContext ?: context

        synchronized(lock) {
            stopLocked()
            chimePlayCountForTest += 1
            lastChimeDurationMsForTest = durationMs

            val candidateUris = buildList {
                runCatching { RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) }
                    .getOrNull()?.let(::add)
                runCatching { RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) }
                    .getOrNull()?.let { if (it !in this) add(it) }
            }

            var startedPlayer: MediaPlayer? = null
            for (uri in candidateUris) {
                startedPlayer = startPlayerForUri(appContext, uri)
                if (startedPlayer != null) break
            }

            if (startedPlayer != null) {
                activePlayer = startedPlayer
                val runnable = Runnable {
                    synchronized(lock) {
                        if (activePlayer === startedPlayer) {
                            stopLocked()
                        }
                    }
                }
                stopRunnable = runnable
                runCatching { mainHandler.postDelayed(runnable, durationMs) }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    internal fun resetForTest() {
        stop()
        chimePlayCountForTest = 0
        lastChimeDurationMsForTest = null
    }

    private fun startPlayerForUri(context: Context, uri: Uri): MediaPlayer? {
        var player: MediaPlayer? = null
        val started = runCatching {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setOnErrorListener { mp, _, _ ->
                    synchronized(lock) {
                        if (activePlayer === mp) {
                            stopLocked()
                        } else {
                            runCatching { mp.release() }
                        }
                    }
                    true
                }
                setDataSource(context, uri)
                isLooping = true
                setVolume(DEFAULT_CHIME_VOLUME, DEFAULT_CHIME_VOLUME)
                prepare()
                start()
            }
        }.isSuccess

        return if (started) {
            player
        } else {
            runCatching { player?.release() }
            null
        }
    }

    private fun stopLocked() {
        stopRunnable?.let { runnable ->
            runCatching { mainHandler.removeCallbacks(runnable) }
        }
        stopRunnable = null

        activePlayer?.let { player ->
            runCatching {
                if (player.isPlaying) {
                    player.stop()
                }
            }
            runCatching { player.reset() }
            runCatching { player.release() }
        }
        activePlayer = null
    }
}
