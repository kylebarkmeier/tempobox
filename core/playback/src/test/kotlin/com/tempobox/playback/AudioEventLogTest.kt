package com.tempobox.playback

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class AudioEventLogTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    private fun log(enabled: Boolean = true, maxBytes: Long = AudioEventLog.MAX_BYTES): Pair<AudioEventLog, File> {
        // The parent directory does not exist yet: the log must create it.
        val file = File(folder.root, "audio/events.log")
        return AudioEventLog(file, dispatcher, scope, enabled, maxBytes) to file
    }

    @Test
    fun `format writes the event then key=value pairs and skips nulls`() {
        val line = AudioEventLog.format("underrun", "pos" to "1:23", "skipped" to null, "buffered-ms" to 0L)
        assertThat(line).isEqualTo("underrun pos=1:23 buffered-ms=0")
    }

    @Test
    fun `format quotes values with spaces, quotes or equals signs`() {
        val line = AudioEventLog.format(
            "track",
            "item" to "Paul van Dyk - For An Angel",
            "odd" to "a=\"b\"",
            "empty" to "",
            "multi" to "two\nlines",
        )
        assertThat(line).isEqualTo(
            "track item=\"Paul van Dyk - For An Angel\" odd=\"a=\\\"b\\\"\" empty=\"\" multi=\"two lines\"",
        )
    }

    @Test
    fun `format blanks control characters from untrusted tags`() {
        val line = AudioEventLog.format("track", "item" to "Tab\there \u001B[31mred", "plain" to "a\u0007b")
        assertThat(line).isEqualTo("track item=\"Tab here  [31mred\" plain=\"a b\"")
    }

    @Test
    fun `record writes a timestamped line`() {
        val (log, file) = log()
        log.record("volume", "music" to "15->13", "max" to 25)
        scope.advanceUntilIdle()
        val line = file.readText().trimEnd()
        // The timestamp is in the device's zone, so only its shape is fixed.
        assertThat(line).matches("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\S* volume music=15->13 max=25$")
    }

    @Test
    fun `lines keep the order they were recorded in`() {
        val (log, file) = log()
        repeat(20) { log.record("track", "n" to it) }
        scope.advanceUntilIdle()
        val numbers = file.readLines().map { it.substringAfter(" n=").toInt() }
        assertThat(numbers).containsExactlyElementsIn(0 until 20).inOrder()
    }

    @Test
    fun `a disabled log records nothing`() {
        val (log, file) = log(enabled = false)
        log.record("play", "reason" to "user-or-controller")
        scope.advanceUntilIdle()
        assertThat(file.exists()).isFalse()
    }

    @Test
    fun `a full log rotates to one previous generation`() {
        val (log, file) = log(maxBytes = 100)
        repeat(5) { log.record("state", "state" to "buffering", "n" to it) }
        scope.advanceUntilIdle()
        val previous = File(file.path + ".1")
        assertThat(previous.exists()).isTrue()
        // Line length depends on the zone's offset text, so how many lines
        // each generation holds varies; the newest lines are always kept, in order.
        val kept = (previous.readLines() + file.readLines()).map { it.substringAfter(" n=").toInt() }
        assertThat(kept).isNotEmpty()
        assertThat(kept).containsExactlyElementsIn(kept.first()..4).inOrder()
        assertThat(file.readLines().last()).endsWith(" n=4")
    }
}
