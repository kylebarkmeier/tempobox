package com.tempobox.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ListsTest {

    private val list = listOf("a", "b", "c", "d")

    @Test
    fun `moving down lands the element at the target index`() {
        assertThat(list.moved(0, 2)).containsExactly("b", "c", "a", "d").inOrder()
    }

    @Test
    fun `moving up lands the element at the target index`() {
        assertThat(list.moved(3, 1)).containsExactly("a", "d", "b", "c").inOrder()
    }

    @Test
    fun `moving to the last index appends`() {
        assertThat(list.moved(1, 3)).containsExactly("a", "c", "d", "b").inOrder()
    }

    @Test
    fun `same index and out of range indices leave the list unchanged`() {
        assertThat(list.moved(2, 2)).isEqualTo(list)
        assertThat(list.moved(-1, 2)).isEqualTo(list)
        assertThat(list.moved(1, 4)).isEqualTo(list)
        assertThat(emptyList<String>().moved(0, 0)).isEmpty()
    }

    @Test
    fun `the source list is not modified`() {
        val source = mutableListOf(1, 2, 3)
        source.moved(0, 2)
        assertThat(source).containsExactly(1, 2, 3).inOrder()
    }
}
