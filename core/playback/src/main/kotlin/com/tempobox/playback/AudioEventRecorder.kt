package com.tempobox.playback

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime
import androidx.media3.exoplayer.audio.AudioSink
import com.tempobox.common.TimeFormat

/**
 * Feeds [AudioEventLog] from the player (as an [AnalyticsListener]) and from
 * the system: music stream volume changes (a Bluetooth speaker that lowers
 * itself shows up here), outputs appearing and disappearing, and audio mode
 * changes (calls). [start] registers the system listeners, [stop] removes
 * them; the analytics side goes away with the player.
 */
@OptIn(UnstableApi::class)
internal class AudioEventRecorder(
    private val context: Context,
    private val log: AudioEventLog,
) : AnalyticsListener {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var volumeReceiver: BroadcastReceiver? = null
    private var modeListener: AudioManager.OnModeChangedListener? = null

    /**
     * Outputs already reported, by [deviceKey]. Seeded in [start], so the
     * replay AudioManager sends on registration logs nothing, and a real
     * connect is still logged when that replay never comes.
     */
    private val knownOutputs = mutableSetOf<String>()

    /** Last music volume seen; the system may merge quick broadcasts, so a broadcast's own "previous" can be stale. */
    private var lastMusicVolume = -1

    /** Last playWhenReady seen; Media3 also reports a change of reason alone. */
    private var lastPlayWhenReady: Boolean? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            added.filter { it.isSink && knownOutputs.add(deviceKey(it)) }
                .forEach { log.record("output-added", "device" to describe(it)) }
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            removed.filter { it.isSink && knownOutputs.remove(deviceKey(it)) }
                .forEach { log.record("output-removed", "device" to describe(it)) }
        }
    }

    fun start() {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        outputs.forEach { knownOutputs.add(deviceKey(it)) }
        lastMusicVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        log.record(
            "service-start",
            "outputs" to outputs.joinToString(", ") { describe(it) },
            "music" to lastMusicVolume,
            "max" to audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
        )
        audioManager.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getIntExtra(EXTRA_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return
                onMusicVolume(intent.getIntExtra(EXTRA_VALUE, -1), intent.getIntExtra(EXTRA_PREVIOUS_VALUE, -1))
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(VOLUME_CHANGED_ACTION),
            ContextCompat.RECEIVER_EXPORTED, // system broadcast
        )
        volumeReceiver = receiver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) registerModeListener()
    }

    /** Call after the player is released, so its teardown events land before the stop line. */
    fun stop() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        volumeReceiver?.let(context::unregisterReceiver)
        volumeReceiver = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            modeListener?.let(audioManager::removeOnModeChangedListener)
        }
        modeListener = null
        log.record("service-stop")
    }

    private fun onMusicVolume(value: Int, previous: Int) {
        if (value < 0) return
        val from = if (lastMusicVolume >= 0) lastMusicVolume else previous
        lastMusicVolume = value
        if (from == value) return
        log.record(
            "volume",
            "music" to "$from->$value",
            "max" to audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
        )
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerModeListener() {
        val listener = AudioManager.OnModeChangedListener { mode ->
            log.record("audio-mode", "mode" to modeName(mode))
        }
        audioManager.addOnModeChangedListener(ContextCompat.getMainExecutor(context), listener)
        modeListener = listener
    }

    // ------------------------------------------------------------------ player events

    override fun onMediaItemTransition(eventTime: EventTime, mediaItem: MediaItem?, reason: Int) {
        log.record("track", "reason" to transitionReasonName(reason), "item" to mediaItem?.let(::label))
    }

    override fun onPlayWhenReadyChanged(eventTime: EventTime, playWhenReady: Boolean, reason: Int) {
        val event = when {
            playWhenReady == lastPlayWhenReady -> "play-reason" // same value, new reason only
            playWhenReady -> "play"
            else -> "pause"
        }
        lastPlayWhenReady = playWhenReady
        log.record(
            event,
            "reason" to playWhenReadyReasonName(reason),
            "playing" to playWhenReady.takeIf { event == "play-reason" },
            "pos" to position(eventTime),
        )
    }

    override fun onPlaybackSuppressionReasonChanged(eventTime: EventTime, playbackSuppressionReason: Int) {
        log.record("suppression", "reason" to suppressionReasonName(playbackSuppressionReason), "pos" to position(eventTime))
    }

    override fun onPlaybackStateChanged(eventTime: EventTime, state: Int) {
        log.record(
            "state",
            "state" to playbackStateName(state),
            "pos" to position(eventTime),
            "buffered-ms" to eventTime.totalBufferedDurationMs,
        )
    }

    override fun onAudioUnderrun(eventTime: EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
        log.record(
            "underrun",
            "pos" to position(eventTime),
            "reading-next" to readingNext(eventTime),
            "track-buffer-ms" to bufferSizeMs,
            "since-last-feed-ms" to elapsedSinceLastFeedMs,
            "buffered-ms" to eventTime.totalBufferedDurationMs,
        )
    }

    override fun onAudioInputFormatChanged(eventTime: EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
        log.record(
            "input-format",
            "reading-next" to readingNext(eventTime),
            "mime" to format.sampleMimeType,
            "rate" to format.sampleRate.takeIf { it != Format.NO_VALUE },
            "channels" to format.channelCount.takeIf { it != Format.NO_VALUE },
            "bitrate" to format.bitrate.takeIf { it != Format.NO_VALUE },
        )
    }

    override fun onAudioTrackInitialized(eventTime: EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
        log.record("audio-track", *trackConfigFields(audioTrackConfig))
    }

    override fun onAudioTrackReleased(eventTime: EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
        log.record("audio-track-released")
    }

    override fun onAudioSinkError(eventTime: EventTime, audioSinkError: Exception) {
        log.record("sink-error", "pos" to position(eventTime), "reading-next" to readingNext(eventTime), "error" to audioSinkError.toString())
    }

    override fun onAudioCodecError(eventTime: EventTime, audioCodecError: Exception) {
        log.record("codec-error", "pos" to position(eventTime), "reading-next" to readingNext(eventTime), "error" to audioCodecError.toString())
    }

    override fun onVolumeChanged(eventTime: EventTime, volume: Float) {
        log.record("player-volume", "volume" to volume)
    }

    override fun onPlayerError(eventTime: EventTime, error: PlaybackException) {
        log.record("player-error", "code" to error.errorCodeName, "pos" to position(eventTime))
    }

    private fun label(item: MediaItem): String {
        val metadata = item.mediaMetadata
        val title = metadata.title?.toString()
        val artist = metadata.artist?.toString()
        return when {
            title != null && artist != null -> "$artist - $title"
            title != null -> title
            else -> item.mediaId
        }
    }

    companion object {
        // Hidden AudioManager extras, also used by PlaybackService's volume gestures.
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        private const val EXTRA_PREVIOUS_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"

        /**
         * Where playback is (`m:ss`): the audible position, not the event's
         * own period position, which for read-ahead events (underruns, sink
         * and codec errors, input format) is already the next item's start.
         */
        internal fun position(eventTime: EventTime): String = TimeFormat.duration(eventTime.currentPlaybackPositionMs)

        /** True when the event comes from the next queue item the renderer is already reading (gapless read-ahead). */
        internal fun readingNext(eventTime: EventTime): Boolean? =
            true.takeIf { eventTime.windowIndex != eventTime.currentWindowIndex }

        internal fun transitionReasonName(reason: Int): String = when (reason) {
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "auto"
            Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "seek"
            Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "repeat"
            Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> "queue-changed"
            else -> "unknown($reason)"
        }

        internal fun playWhenReadyReasonName(reason: Int): String = when (reason) {
            // Any play()/pause() call: the user, another controller, or the
            // service itself (which records an app-action line first).
            Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "request"
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "audio-focus-loss"
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "output-disconnected"
            Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "remote"
            Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "end-of-item"
            Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "suppressed-too-long"
            else -> "unknown($reason)"
        }

        internal fun suppressionReasonName(reason: Int): String = when (reason) {
            Player.PLAYBACK_SUPPRESSION_REASON_NONE -> "none"
            Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS -> "transient-focus-loss"
            Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT -> "unsuitable-output"
            Player.PLAYBACK_SUPPRESSION_REASON_SCRUBBING -> "scrubbing"
            else -> "unknown($reason)"
        }

        internal fun playbackStateName(state: Int): String = when (state) {
            Player.STATE_IDLE -> "idle"
            Player.STATE_BUFFERING -> "buffering"
            Player.STATE_READY -> "ready"
            Player.STATE_ENDED -> "ended"
            else -> "unknown($state)"
        }

        // Comparing against constants from newer APIs is harmless on older
        // ones: those values just never arrive there.
        @SuppressLint("InlinedApi")
        internal fun modeName(mode: Int): String = when (mode) {
            AudioManager.MODE_NORMAL -> "normal"
            AudioManager.MODE_RINGTONE -> "ringtone"
            AudioManager.MODE_IN_CALL -> "in-call"
            AudioManager.MODE_IN_COMMUNICATION -> "in-communication"
            AudioManager.MODE_CALL_SCREENING -> "call-screening"
            else -> "unknown($mode)"
        }

        internal fun trackConfigFields(config: AudioSink.AudioTrackConfig): Array<Pair<String, Any?>> = arrayOf(
            "encoding" to encodingName(config.encoding),
            "rate" to config.sampleRate,
            "channel-mask" to "0x" + Integer.toHexString(config.channelConfig),
            "buffer-bytes" to config.bufferSize,
            "offload" to config.offload,
            "tunneling" to config.tunneling,
        )

        internal fun encodingName(encoding: Int): String = when (encoding) {
            C.ENCODING_PCM_16BIT -> "pcm16"
            C.ENCODING_PCM_24BIT -> "pcm24"
            C.ENCODING_PCM_32BIT -> "pcm32"
            C.ENCODING_PCM_FLOAT -> "pcm-float"
            C.ENCODING_PCM_8BIT -> "pcm8"
            else -> "encoding($encoding)"
        }

        /** Device ids are unique while connected; the type keeps fakes with a shared id apart. */
        private fun deviceKey(device: AudioDeviceInfo): String = "${device.id}:${device.type}"

        private fun describe(device: AudioDeviceInfo): String =
            deviceTypeName(device.type) + (device.productName?.toString()?.takeIf { it.isNotBlank() }?.let { "($it)" } ?: "")

        @SuppressLint("InlinedApi") // see modeName
        internal fun deviceTypeName(type: Int): String = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired-headphones"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired-headset"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bt-a2dp"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bt-sco"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "ble-headset"
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> "ble-speaker"
            AudioDeviceInfo.TYPE_BLE_BROADCAST -> "ble-broadcast"
            AudioDeviceInfo.TYPE_USB_DEVICE -> "usb-device"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "usb-headset"
            AudioDeviceInfo.TYPE_HDMI -> "hdmi"
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "remote-submix"
            AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
            else -> "type($type)"
        }
    }
}
