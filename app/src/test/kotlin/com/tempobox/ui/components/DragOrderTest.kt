package com.tempobox.ui.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DragOrderTest {

    private val order = DragOrder<String> { it }

    private fun feed(list: List<String>): List<String> {
        order.upstream = list
        return order.itemsFor(list)
    }

    @Test
    fun `a new upstream list is shown as is when nothing was dragged`() {
        assertThat(feed(listOf("a", "b"))).containsExactly("a", "b").inOrder()
        // A removal (or any other change) upstream must reach the list.
        assertThat(feed(listOf("a"))).containsExactly("a")
    }

    @Test
    fun `the dragged order shows while dragging and until upstream changes`() {
        feed(listOf("a", "b", "c"))
        order.start("a")
        order.move("a", "c")
        assertThat(order.items).containsExactly("b", "c", "a").inOrder()

        var committed: Triple<String, Int, Int>? = null
        order.stop("a") { item, from, to, _ -> committed = Triple(item, from, to) }
        assertThat(committed).isEqualTo(Triple("a", 0, 2))
        // Commit in flight: the same upstream still shows the dragged order.
        assertThat(feed(listOf("a", "b", "c"))).containsExactly("b", "c", "a").inOrder()

        // The committed order arrives.
        assertThat(feed(listOf("b", "c", "a"))).containsExactly("b", "c", "a").inOrder()
        // Later changes show as they are.
        assertThat(feed(listOf("b", "a"))).containsExactly("b", "a").inOrder()
    }

    @Test
    fun `a drop back in place commits nothing`() {
        feed(listOf("a", "b"))
        order.start("a")
        order.move("a", "b")
        order.move("a", "b")

        var commits = 0
        order.stop("a") { _, _, _, _ -> commits++ }

        assertThat(commits).isEqualTo(0)
    }

    @Test
    fun `an upstream change while dragging keeps the drag's order until the drop`() {
        feed(listOf("a", "b", "c"))
        order.start("c")
        order.move("c", "a")
        assertThat(feed(listOf("a", "b", "c", "d"))).containsExactly("c", "a", "b").inOrder()

        order.stop("c") { _, _, _, _ -> }
        // Dropped: the newer upstream wins.
        assertThat(feed(listOf("a", "b", "c", "d"))).containsExactly("a", "b", "c", "d").inOrder()
    }
}
