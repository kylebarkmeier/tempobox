package com.tempobox.ui.nowplaying

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class QueueSwipeGateTest {

    private val gate = QueueSwipeGate()

    /** One finger drag event: the list consumed [listConsumedY] of it. */
    private fun drag(listConsumedY: Float): Boolean {
        gate.onDragEvent()
        return gate.drawerOwnsGesture(listConsumedY)
    }

    @Test
    fun `a swipe down from mid-list stays with the list after it reaches the top`() {
        assertThat(drag(listConsumedY = 40f)).isFalse() // scrolling toward the top
        assertThat(drag(listConsumedY = 12f)).isFalse() // reaches the top
        assertThat(drag(listConsumedY = 0f)).isFalse() // finger keeps going: still the list's
        assertThat(gate.onRelease()).isFalse()
    }

    @Test
    fun `a new swipe that starts at the top owns the drawer`() {
        drag(listConsumedY = 40f)
        gate.onRelease()

        assertThat(drag(listConsumedY = 0f)).isTrue()
        assertThat(drag(listConsumedY = 0f)).isTrue()
        assertThat(gate.onRelease()).isTrue()
    }

    @Test
    fun `a swipe that starts by scrolling the list up never owns the drawer`() {
        assertThat(drag(listConsumedY = -30f)).isFalse()
        // Reverses back past the starting point: still the list's gesture.
        assertThat(drag(listConsumedY = 30f)).isFalse()
        assertThat(drag(listConsumedY = 0f)).isFalse()
    }

    @Test
    fun `the decision lasts until release and then resets`() {
        assertThat(drag(listConsumedY = 0f)).isTrue()
        // Later events in the same gesture keep the drawer even if the list moves.
        assertThat(drag(listConsumedY = 25f)).isTrue()
        assertThat(gate.onRelease()).isTrue()

        assertThat(drag(listConsumedY = 25f)).isFalse()
        assertThat(gate.onRelease()).isFalse()
    }

    @Test
    fun `a release without a gesture owns nothing`() {
        assertThat(gate.onRelease()).isFalse()
    }
}
