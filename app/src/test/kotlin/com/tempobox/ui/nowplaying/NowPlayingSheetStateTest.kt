package com.tempobox.ui.nowplaying

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Drives the queue list's nested-scroll connection the way the list does
 * (pre-scroll, post-scroll per finger event, then pre-fling and post-fling
 * on release) and checks where the queue layer comes to rest.
 */
class NowPlayingSheetStateTest {

    /** Virtual 60 fps frames, so Animatable settles run under the test scheduler. */
    private val frameClock = object : MonotonicFrameClock {
        private var frameTimeNanos = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            delay(FRAME_MS)
            frameTimeNanos += FRAME_MS * 1_000_000
            return onFrame(frameTimeNanos)
        }
    }

    private fun TestScope.openQueue(): NowPlayingSheetState {
        val state = NowPlayingSheetState(
            initialStage = SheetStage.EXPANDED,
            initialQueueShown = true,
            scope = this,
            settleVelocityThresholdPx = VELOCITY_THRESHOLD,
        )
        state.onContainerHeight(HEIGHT)
        advanceUntilIdle()
        assertThat(state.queueOffsetPx.value).isEqualTo(0f)
        return state
    }

    /** Finger events with the list already at the top: it consumes nothing. */
    private suspend fun TestScope.dragDownAtTop(state: NowPlayingSheetState, events: Int, step: Float) {
        val connection = state.queueNestedScrollConnection
        repeat(events) {
            val delta = Offset(0f, step)
            val pre = connection.onPreScroll(delta, NestedScrollSource.UserInput)
            connection.onPostScroll(Offset.Zero, delta - pre, NestedScrollSource.UserInput)
            advanceUntilIdle()
        }
    }

    private suspend fun TestScope.release(state: NowPlayingSheetState, velocityY: Float) {
        val connection = state.queueNestedScrollConnection
        val velocity = Velocity(0f, velocityY)
        val preConsumed = connection.onPreFling(velocity)
        connection.onPostFling(preConsumed, velocity - preConsumed)
        advanceUntilIdle()
    }

    @Test
    fun `a short quick flick down from the top closes the queue`() = runTest(frameClock) {
        val state = openQueue()
        dragDownAtTop(state, events = 5, step = 57f) // ~285 px, well short of half
        assertThat(state.queueOffsetPx.value).isLessThan(HEIGHT / 2f)

        release(state, velocityY = 3600f)

        assertThat(state.queueShown).isFalse()
        assertThat(state.queueOffsetPx.value).isEqualTo(HEIGHT)
    }

    @Test
    fun `a slow short drag from the top springs back open`() = runTest(frameClock) {
        val state = openQueue()
        dragDownAtTop(state, events = 5, step = 57f)

        release(state, velocityY = 0f)

        assertThat(state.queueShown).isTrue()
        assertThat(state.queueOffsetPx.value).isEqualTo(0f)
    }

    @Test
    fun `a long slow drag past half closes the queue`() = runTest(frameClock) {
        val state = openQueue()
        dragDownAtTop(state, events = 10, step = 120f) // 1200 px of 2000

        release(state, velocityY = 0f)

        assertThat(state.queueShown).isFalse()
        assertThat(state.queueOffsetPx.value).isEqualTo(HEIGHT)
    }

    @Test
    fun `a layer left between anchors with no settle running settles by position`() =
        runTest(frameClock) {
            val state = openQueue()
            dragDownAtTop(state, events = 5, step = 57f)

            // Only the post-fling pass runs (no pre-fling settle started).
            state.queueNestedScrollConnection.onPostFling(Velocity.Zero, Velocity.Zero)
            advanceUntilIdle()

            assertThat(state.queueShown).isTrue()
            assertThat(state.queueOffsetPx.value).isEqualTo(0f)
        }

    private companion object {
        const val HEIGHT = 2000f
        const val VELOCITY_THRESHOLD = 400f
        const val FRAME_MS = 16L
    }
}
