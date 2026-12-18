package com.tempobox.playback

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLog
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class RotatingLineFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    private fun warnings() = ShadowLog.getLogsForTag(TAG).filter { it.type == Log.WARN }

    @Test
    fun `a lasting failure is logged once, and again after it recovers and recurs`() {
        // A plain file where the log's directory should be: mkdirs fails.
        val blocker = File(folder.root, "logs").apply { writeText("not a directory") }
        val out = RotatingLineFile(File(blocker, "events.log"), dispatcher, scope, 1024, TAG)

        repeat(5) { out.append("line $it") }
        scope.advanceUntilIdle()
        assertThat(warnings()).hasSize(1)

        check(blocker.delete())
        out.append("written")
        scope.advanceUntilIdle()
        assertThat(File(blocker, "events.log").readLines()).containsExactly("written")

        File(blocker, "events.log").delete()
        check(blocker.delete())
        blocker.writeText("blocked again")
        out.append("dropped")
        scope.advanceUntilIdle()
        assertThat(warnings()).hasSize(2)
    }

    @Test
    fun `when rotation keeps failing, the file stops growing at twice the limit`() {
        val file = File(folder.root, "events.log")
        // A non-empty directory where the previous generation goes: delete() fails.
        File(folder.root, "events.log.1").mkdirs()
        File(folder.root, "events.log.1/keep").writeText("x")
        val out = RotatingLineFile(file, dispatcher, scope, 100, TAG)

        repeat(50) { out.append("line number $it") }
        scope.advanceUntilIdle()

        assertThat(file.length()).isAtLeast(200L)
        assertThat(file.length()).isLessThan(200L + "line number 49\n".length)
        // One warning for the failed rotation, one for dropping lines.
        assertThat(warnings()).hasSize(2)
    }

    private companion object {
        const val TAG = "RotatingLineFileTest"
    }
}
