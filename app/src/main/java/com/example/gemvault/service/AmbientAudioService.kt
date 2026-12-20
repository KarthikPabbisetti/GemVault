package com.example.gemvault.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RawRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.gemvault.MainActivity
import com.example.gemvault.R
import com.example.gemvault.focus.AmbientTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Gapless looping ambient focus audio powered by Jetpack Media3 [ExoPlayer] for bundled raw
 * tracks and an async procedural [AudioTrack] synthesizer for offline generated loops (such as
 * Brown Noise or fallback when a raw track fails to load).
 */
class AmbientAudioService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var synthesisJob: Job? = null
    private var synthesisGeneration: Long = 0L

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var proceduralTrack: AudioTrack? = null
    private var currentTrackId: String = AmbientTrack.NONE.id
    private var isProceduralActive: Boolean = false
    private var isPlaybackPaused: Boolean = false
    private var currentVolume: Float = 0.65f

    private val audioManager by lazy {
        getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var proceduralAudioFocusRequest: AudioFocusRequest? = null
    private var pausedByAudioFocusLoss: Boolean = false
    private var noisyReceiverRegistered: Boolean = false

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByAudioFocusLoss = false
                if (isProceduralActive) {
                    isPlaybackPaused = true
                    runCatching { proceduralTrack?.pause() }
                    abandonProceduralAudioFocus()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (isProceduralActive && proceduralTrack?.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    pausedByAudioFocusLoss = true
                    runCatching { proceduralTrack?.pause() }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (isProceduralActive) {
                    runCatching { proceduralTrack?.setVolume((currentVolume * 0.2f).coerceIn(0f, 1f)) }
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (isProceduralActive) {
                    runCatching { proceduralTrack?.setVolume(currentVolume) }
                    if (pausedByAudioFocusLoss && !isPlaybackPaused) {
                        pausedByAudioFocusLoss = false
                        runCatching { proceduralTrack?.play() }
                    }
                }
            }
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && isProceduralActive) {
                isPlaybackPaused = true
                pausedByAudioFocusLoss = false
                runCatching { proceduralTrack?.pause() }
            }
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        isRunning.set(true)
        ensureAudioChannel()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(AUDIO_NOTIFICATION_ID)
                .setChannelId(AUDIO_CHANNEL_ID)
                .build()
        )
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        val failedTrack = AmbientTrack.fromId(currentTrackId)
                        if (failedTrack != AmbientTrack.NONE) {
                            playProceduralLoop(failedTrack, currentVolume)
                        }
                    }
                })
            }

        player = exoPlayer
        mediaSession = MediaSession.Builder(this, exoPlayer).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_PLAY_TRACK -> {
                val trackId = intent.getStringExtra(EXTRA_TRACK_ID) ?: AmbientTrack.NONE.id
                val track = AmbientTrack.fromId(trackId)
                val volume = intent.getFloatExtra(EXTRA_VOLUME, 0.65f).coerceIn(0f, 1f)
                isPlaybackPaused = false
                // Always promote foreground immediately on Android 12–16 before async work or stopAudioAndSelf()
                promoteProceduralForeground(track)
                playTrack(track, volume)
            }
            ACTION_SET_VOLUME -> {
                val volume = intent.getFloatExtra(EXTRA_VOLUME, 0.65f).coerceIn(0f, 1f)
                currentVolume = volume
                player?.volume = volume
                proceduralTrack?.setVolume(volume)
            }
            ACTION_PAUSE -> {
                isPlaybackPaused = true
                pausedByAudioFocusLoss = false
                player?.pause()
                if (isProceduralActive) {
                    runCatching { proceduralTrack?.pause() }
                }
            }
            ACTION_RESUME -> {
                isPlaybackPaused = false
                pausedByAudioFocusLoss = false
                if (currentTrackId != AmbientTrack.NONE.id) {
                    if (isProceduralActive) {
                        if (requestProceduralAudioFocus()) {
                            runCatching { proceduralTrack?.play() }
                        }
                    } else {
                        player?.play()
                    }
                }
            }
            ACTION_STOP -> {
                stopAudioAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun playTrack(track: AmbientTrack, volume: Float) {
        currentVolume = volume
        if (track == AmbientTrack.NONE) {
            stopAudioAndSelf()
            return
        }

        val rawRes = rawResForTrack(track)
        if (rawRes == null) {
            playProceduralLoop(track, volume)
            return
        }

        val exo = player ?: run {
            playProceduralLoop(track, volume)
            return
        }

        cancelPendingSynthesis()
        releaseProceduralTrack()
        isProceduralActive = false
        exo.volume = volume

        if (currentTrackId == track.id && exo.mediaItemCount > 0) {
            if (!exo.isPlaying) exo.play()
            return
        }

        currentTrackId = track.id
        val uri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
            .authority(packageName)
            .path(rawRes.toString())
            .build()
        val mediaItem = MediaItem.Builder()
            .setUri(uri)
            .setMediaId(track.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.displayName)
                    .setArtist("GemVault Focus Audio")
                    .build()
            )
            .build()

        exo.setMediaItem(mediaItem)
        exo.prepare()
        exo.play()
    }

    private fun playProceduralLoop(track: AmbientTrack, volume: Float) {
        player?.stop()
        player?.clearMediaItems()
        promoteProceduralForeground(track)

        if (isProceduralActive && currentTrackId == track.id && proceduralTrack != null) {
            registerBecomingNoisyReceiver()
            proceduralTrack?.setVolume(volume)
            if (!isPlaybackPaused && requestProceduralAudioFocus()) {
                runCatching {
                    if (proceduralTrack?.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        proceduralTrack?.play()
                    }
                }
            }
            return
        }

        cancelPendingSynthesis()
        releaseProceduralTrack()
        currentTrackId = track.id
        isProceduralActive = true
        registerBecomingNoisyReceiver()
        val gen = ++synthesisGeneration

        synthesisJob = serviceScope.launch {
            val pcm = ProceduralFocusAudioSynthesizer.synthesizeLoopSamples(track)
            if (!isActive || pcm.isEmpty()) return@launch
            withContext(Dispatchers.Main) {
                if (!isActive ||
                    gen != synthesisGeneration ||
                    currentTrackId != track.id ||
                    !isProceduralActive
                ) {
                    return@withContext
                }
                val bufferBytes = pcm.size * 2
                val audioAttrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(ProceduralFocusAudioSynthesizer.SAMPLE_RATE_HZ)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()

                var candidate: AudioTrack? = null
                val created = runCatching {
                    val audioTrack = AudioTrack(
                        audioAttrs,
                        format,
                        bufferBytes,
                        AudioTrack.MODE_STATIC,
                        AudioManager.AUDIO_SESSION_ID_GENERATE
                    )
                    candidate = audioTrack
                    check(audioTrack.state == AudioTrack.STATE_INITIALIZED) {
                        "AudioTrack failed to initialize (state=${audioTrack.state})"
                    }
                    val written = audioTrack.write(pcm, 0, pcm.size)
                    check(written == pcm.size) {
                        "AudioTrack short write: $written/${pcm.size}"
                    }
                    val loopStatus = audioTrack.setLoopPoints(0, pcm.size, -1)
                    check(loopStatus == AudioTrack.SUCCESS) {
                        "AudioTrack setLoopPoints failed: $loopStatus"
                    }
                    audioTrack.setVolume(currentVolume)
                    if (!isPlaybackPaused && requestProceduralAudioFocus()) {
                        audioTrack.play()
                    }
                    audioTrack
                }.getOrElse {
                    candidate?.let { t -> runCatching { t.release() } }
                    null
                }

                if (created == null) {
                    isProceduralActive = false
                    unregisterBecomingNoisyReceiver()
                    abandonProceduralAudioFocus()
                }
                proceduralTrack = created
            }
        }
    }

    private fun cancelPendingSynthesis() {
        synthesisGeneration += 1L
        synthesisJob?.cancel()
        synthesisJob = null
    }

    private fun promoteProceduralForeground(track: AmbientTrack) {
        val openIntent = PendingIntent.getActivity(
            this,
            21,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (track == AmbientTrack.NONE) "GemVault Focus Audio" else track.displayName
        val notification: Notification = NotificationCompat.Builder(this, AUDIO_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText("GemVault Focus Audio")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                AUDIO_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(AUDIO_NOTIFICATION_ID, notification)
        }
    }

    private fun ensureAudioChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            AUDIO_CHANNEL_ID,
            "Focus Ambient Audio",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Playback status for offline focus soundscapes."
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun requestProceduralAudioFocus(): Boolean {
        if (proceduralAudioFocusRequest != null) return true
        val focusAttrs = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(focusAttrs)
            .setOnAudioFocusChangeListener(audioFocusChangeListener, mainHandler)
            .build()
        val granted = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) {
            proceduralAudioFocusRequest = request
        }
        return granted
    }

    private fun abandonProceduralAudioFocus() {
        val request = proceduralAudioFocusRequest
        proceduralAudioFocusRequest = null
        pausedByAudioFocusLoss = false
        if (request != null) {
            runCatching { audioManager.abandonAudioFocusRequest(request) }
        }
    }

    private fun registerBecomingNoisyReceiver() {
        if (noisyReceiverRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        runCatching {
            ContextCompat.registerReceiver(
                this,
                becomingNoisyReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterBecomingNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        noisyReceiverRegistered = false
        runCatching { unregisterReceiver(becomingNoisyReceiver) }
    }

    private fun releaseProceduralTrack() {
        unregisterBecomingNoisyReceiver()
        abandonProceduralAudioFocus()
        val track = proceduralTrack ?: return
        proceduralTrack = null
        runCatching { track.pause() }
        runCatching { track.flush() }
        runCatching { track.stop() }
        runCatching { track.release() }
    }

    private fun stopAudioAndSelf() {
        isRunning.set(false)
        currentTrackId = AmbientTrack.NONE.id
        isProceduralActive = false
        cancelPendingSynthesis()
        releaseProceduralTrack()
        player?.stop()
        player?.clearMediaItems()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val exo = player
        val proceduralPlaying = proceduralTrack?.playState == AudioTrack.PLAYSTATE_PLAYING
        if (proceduralPlaying) {
            return
        }
        if (exo == null || !exo.playWhenReady) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning.set(false)
        cancelPendingSynthesis()
        serviceScope.cancel()
        releaseProceduralTrack()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }

    @RawRes
    private fun rawResForTrack(track: AmbientTrack): Int? = when (track) {
        AmbientTrack.NONE -> null
        AmbientTrack.LOFI_BEATS -> R.raw.audio_lofi_beats
        AmbientTrack.DEEP_FOCUS -> R.raw.audio_deep_focus
        AmbientTrack.RAIN_FOCUS -> R.raw.audio_rain_focus
        AmbientTrack.CAFE_JAZZ -> R.raw.audio_cafe_jazz
        AmbientTrack.BROWN_NOISE -> null
        AmbientTrack.PINK_NOISE -> R.raw.audio_pink_noise
        AmbientTrack.BINAURAL -> R.raw.audio_binaural
    }

    companion object {
        val isRunning = AtomicBoolean(false)
        private const val AUDIO_CHANNEL_ID = "gemvault_focus_audio"
        private const val AUDIO_NOTIFICATION_ID = 4202

        const val ACTION_PLAY_TRACK = "com.example.gemvault.action.PLAY_AMBIENT_TRACK"
        const val ACTION_SET_VOLUME = "com.example.gemvault.action.SET_AMBIENT_VOLUME"
        const val ACTION_PAUSE = "com.example.gemvault.action.PAUSE_AMBIENT_AUDIO"
        const val ACTION_RESUME = "com.example.gemvault.action.RESUME_AMBIENT_AUDIO"
        const val ACTION_STOP = "com.example.gemvault.action.STOP_AMBIENT_AUDIO"

        const val EXTRA_TRACK_ID = "extra_track_id"
        const val EXTRA_VOLUME = "extra_volume"

        fun playTrack(context: Context, trackId: String, volume: Float) {
            if (AmbientTrack.fromId(trackId) == AmbientTrack.NONE) {
                stop(context)
                return
            }
            val intent = Intent(context, AmbientAudioService::class.java).apply {
                action = ACTION_PLAY_TRACK
                putExtra(EXTRA_TRACK_ID, trackId)
                putExtra(EXTRA_VOLUME, volume.coerceIn(0f, 1f))
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun setVolume(context: Context, volume: Float) {
            if (!isRunning.get()) return
            val intent = Intent(context, AmbientAudioService::class.java).apply {
                action = ACTION_SET_VOLUME
                putExtra(EXTRA_VOLUME, volume.coerceIn(0f, 1f))
            }
            runCatching { context.startService(intent) }
        }

        fun pause(context: Context) {
            if (!isRunning.get()) return
            val intent = Intent(context, AmbientAudioService::class.java).apply {
                action = ACTION_PAUSE
            }
            runCatching { context.startService(intent) }
        }

        fun resume(context: Context) {
            if (!isRunning.get()) return
            val intent = Intent(context, AmbientAudioService::class.java).apply {
                action = ACTION_RESUME
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, AmbientAudioService::class.java))
            }
        }
    }
}

/**
 * Pure Kotlin procedural PCM loop synthesizer for offline focus soundscapes.
 * Applies crossfade overlap at loop boundaries so static [AudioTrack] playback loops seamlessly.
 */
object ProceduralFocusAudioSynthesizer {
    const val SAMPLE_RATE_HZ = 22_050
    private const val LOOP_SECONDS = 4
    const val LOOP_SAMPLE_COUNT = SAMPLE_RATE_HZ * LOOP_SECONDS

    fun synthesizeLoopSamples(
        track: AmbientTrack,
        seed: Int = 42
    ): ShortArray {
        if (track == AmbientTrack.NONE) return ShortArray(0)
        val rng = Random(seed)
        val fadeSamples = 1024.coerceAtMost(LOOP_SAMPLE_COUNT / 4)
        val totalLen = LOOP_SAMPLE_COUNT + fadeSamples
        val raw = DoubleArray(totalLen)

        when (track) {
            AmbientTrack.BROWN_NOISE -> {
                var lastOut = 0.0
                for (i in raw.indices) {
                    val white = rng.nextDouble() * 2.0 - 1.0
                    lastOut = (lastOut + 0.025 * white) / 1.025
                    raw[i] = (lastOut * 3.2).coerceIn(-0.95, 0.95)
                }
            }
            AmbientTrack.BINAURAL -> {
                val baseHz = 200.0
                val beatHz = 40.0
                for (i in raw.indices) {
                    val t = i.toDouble() / SAMPLE_RATE_HZ
                    val carrier = 0.35 * sin(2.0 * PI * baseHz * t)
                    val harmonic = 0.25 * sin(2.0 * PI * (baseHz + beatHz) * t)
                    raw[i] = (carrier + harmonic).coerceIn(-0.9, 0.9)
                }
            }
            else -> {
                // Warm pink-filtered ambient fallback
                var b0 = 0.0
                var b1 = 0.0
                var b2 = 0.0
                for (i in raw.indices) {
                    val white = rng.nextDouble() * 2.0 - 1.0
                    b0 = 0.99765 * b0 + white * 0.0990460
                    b1 = 0.96300 * b1 + white * 0.2965164
                    b2 = 0.57000 * b2 + white * 1.0526913
                    raw[i] = ((b0 + b1 + b2 + white * 0.1848) * 0.14).coerceIn(-0.9, 0.9)
                }
            }
        }

        // Crossfade the extra tail extension into the loop start so sample [N-1] -> [0] is continuous
        for (i in 0 until fadeSamples) {
            val alpha = 0.5 * (1.0 - cos(PI * i / fadeSamples))
            raw[i] = raw[i] * alpha + raw[LOOP_SAMPLE_COUNT + i] * (1.0 - alpha)
        }

        return ShortArray(LOOP_SAMPLE_COUNT) { idx ->
            (raw[idx] * Short.MAX_VALUE * 0.65).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
    }
}
