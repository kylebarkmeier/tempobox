package com.tempobox.playback

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class AudioEventRecorderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val file by lazy { File(folder.root, "audio/events.log") }
    private val recorder by lazy {
        AudioEventRecorder(context, AudioEventLog(file, dispatcher, scope, enabled = true))
    }

    /** The recorded lines without their timestamps. */
    private fun lines(): List<String> {
        shadowOf(Looper.getMainLooper()).idle()
        scope.advanceUntilIdle()
        return if (file.exists()) file.readLines().map { it.substringAfter(' ') } else emptyList()
    }

    /**
     * An event at [currentPositionMs] of the current item. With [readingNext]
     * the event's own period is the next item, at its start, the way Media3
     * reports read-ahead events near the end of a track.
     */
    private fun eventTime(currentPositionMs: Long = 83_000, bufferedMs: Long = 0, readingNext: Boolean = false): EventTime =
        EventTime(
            0,
            Timeline.EMPTY,
            if (readingNext) 1 else 0,
            null,
            if (readingNext) 0 else currentPositionMs,
            Timeline.EMPTY,
            0,
            null,
            currentPositionMs,
            bufferedMs,
        )

    /** Mocked like AudioOutputsTest: Robolectric's built devices report no sink role. */
    private fun device(id: Int, type: Int, name: String, sink: Boolean = true): AudioDeviceInfo = mockk {
        every { this@mockk.id } returns id
        every { this@mockk.type } returns type
        every { this@mockk.isSink } returns sink
        every { productName } returns name
    }

    private fun volumeIntent(stream: Int, previous: Int, value: Int) = Intent("android.media.VOLUME_CHANGED_ACTION")
        .putExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", stream)
        .putExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", previous)
        .putExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", value)

    @Test
    fun `an underrun records the audible position and buffer state`() {
        recorder.onAudioUnderrun(eventTime(bufferedMs = 0), 8_192, 46, 120)
        assertThat(lines()).containsExactly(
            "underrun pos=1:23 track-buffer-ms=46 since-last-feed-ms=120 buffered-ms=0",
        )
    }

    @Test
    fun `a read-ahead underrun keeps the position being heard and says so`() {
        recorder.onAudioUnderrun(eventTime(currentPositionMs = 239_000, readingNext = true), 8_192, 46, 120)
        assertThat(lines()).containsExactly(
            "underrun pos=3:59 reading-next=true track-buffer-ms=46 since-last-feed-ms=120 buffered-ms=0",
        )
    }

    @Test
    fun `play and pause name the reason, and a reason-only change is not a new pause`() {
        recorder.onPlayWhenReadyChanged(eventTime(), false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
        recorder.onPlayWhenReadyChanged(eventTime(), false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        recorder.onPlayWhenReadyChanged(eventTime(), true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        recorder.onPlaybackSuppressionReasonChanged(
            eventTime(),
            Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS,
        )
        assertThat(lines()).containsExactly(
            "pause reason=output-disconnected pos=1:23",
            "play-reason reason=request playing=false pos=1:23",
            "play reason=request pos=1:23",
            "suppression reason=transient-focus-loss pos=1:23",
        ).inOrder()
    }

    @Test
    fun `a track change names the track`() {
        val item = MediaItem.Builder()
            .setMediaId("42")
            .setMediaMetadata(MediaMetadata.Builder().setArtist("Cosmic Gate").setTitle("Exploration of Space").build())
            .build()
        recorder.onMediaItemTransition(eventTime(), item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        recorder.onMediaItemTransition(eventTime(), MediaItem.Builder().setMediaId("7").build(), Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
        assertThat(lines()).containsExactly(
            "track reason=auto item=\"Cosmic Gate - Exploration of Space\"",
            "track reason=seek item=7",
        ).inOrder()
    }

    @Test
    fun `an audio track setup records its configuration`() {
        val config = AudioSink.AudioTrackConfig(C.ENCODING_PCM_16BIT, 44_100, 0xC, false, false, 35_280)
        recorder.onAudioTrackInitialized(eventTime(), config)
        assertThat(lines()).containsExactly(
            "audio-track encoding=pcm16 rate=44100 channel-mask=0xc buffer-bytes=35280 offload=false tunneling=false",
        )
    }

    @Test
    fun `music volume steps are tracked by the recorder, other streams are ignored`() {
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 15, 0)
        recorder.start()
        context.sendBroadcast(volumeIntent(AudioManager.STREAM_RING, 5, 3))
        context.sendBroadcast(volumeIntent(AudioManager.STREAM_MUSIC, 15, 13))
        context.sendBroadcast(volumeIntent(AudioManager.STREAM_MUSIC, 13, 13))
        // A merged broadcast carries a stale "previous": the recorder's own value wins.
        context.sendBroadcast(volumeIntent(AudioManager.STREAM_MUSIC, 12, 10))
        context.sendBroadcast(volumeIntent(AudioManager.STREAM_MUSIC, -1, -1))
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

        val recorded = lines()
        assertThat(recorded.first()).startsWith("service-start ")
        assertThat(recorded.first()).contains(" music=15 max=$max")
        assertThat(recorded.filter { it.startsWith("volume") })
            .containsExactly("volume music=15->13 max=$max", "volume music=13->10 max=$max").inOrder()
        recorder.stop()
        assertThat(lines().last()).isEqualTo("service-stop")
    }

    @Test
    fun `outputs present at start are listed once, later changes are logged`() {
        val shadow = shadowOf(audioManager)
        shadow.setOutputDevices(listOf(device(1, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Pixel")))
        recorder.start()
        val start = lines().single()
        assertThat(start).startsWith("service-start outputs=speaker(Pixel) ")

        val a2dp = device(2, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Flip 5")
        shadow.addOutputDevice(a2dp, true)
        shadow.addOutputDevice(device(3, AudioDeviceInfo.TYPE_BUILTIN_MIC, "Mic", sink = false), true)
        shadow.removeOutputDevice(a2dp, true)
        recorder.stop()
        assertThat(lines()).containsExactly(
            start,
            "output-added device=\"bt-a2dp(Flip 5)\"",
            "output-removed device=\"bt-a2dp(Flip 5)\"",
            "service-stop",
        ).inOrder()
    }

    @Test
    fun `audio mode changes are recorded`() {
        recorder.start()
        audioManager.mode = AudioManager.MODE_IN_CALL
        audioManager.mode = AudioManager.MODE_NORMAL
        assertThat(lines().filter { it.startsWith("audio-mode") })
            .containsExactly("audio-mode mode=in-call", "audio-mode mode=normal").inOrder()
        recorder.stop()
    }

    @Test
    fun `unknown codes are named with their number`() {
        assertThat(AudioEventRecorder.playWhenReadyReasonName(99)).isEqualTo("unknown(99)")
        assertThat(AudioEventRecorder.playbackStateName(Player.STATE_BUFFERING)).isEqualTo("buffering")
        assertThat(AudioEventRecorder.modeName(AudioManager.MODE_IN_CALL)).isEqualTo("in-call")
        assertThat(AudioEventRecorder.encodingName(1234)).isEqualTo("encoding(1234)")
    }
}
