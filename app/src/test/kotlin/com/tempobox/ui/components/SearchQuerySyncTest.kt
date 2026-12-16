package com.tempobox.ui.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SearchQuerySyncTest {

    private val sync = SearchQuerySync()

    @Test
    fun `the echo of an edit leaves the field alone`() {
        sync.onEdit("a")

        assertThat(sync.onQuery("a", fieldText = "a")).isNull()
    }

    @Test
    fun `a lagging echo does not overwrite newer typing`() {
        sync.onEdit("a")
        sync.onEdit("ab")

        assertThat(sync.onQuery("a", fieldText = "ab")).isNull()
        assertThat(sync.onQuery("ab", fieldText = "ab")).isNull()
    }

    @Test
    fun `skipped echoes are dropped with the one that arrives`() {
        sync.onEdit("a")
        sync.onEdit("ab")
        sync.onEdit("abc")

        // The caller's StateFlow conflated "a" and "ab" away.
        assertThat(sync.onQuery("abc", fieldText = "abc")).isNull()
        // So a later outside change to an old value is not mistaken for one.
        assertThat(sync.onQuery("ab", fieldText = "abc")).isEqualTo("ab")
    }

    @Test
    fun `a query cleared elsewhere clears the field`() {
        sync.onEdit("abc")
        assertThat(sync.onQuery("abc", fieldText = "abc")).isNull()

        // The other queue panel left the screen and cleared the shared query.
        assertThat(sync.onQuery("", fieldText = "abc")).isEqualTo("")
    }

    @Test
    fun `an outside change while edits are in flight wins and forgets them`() {
        sync.onEdit("ab")

        assertThat(sync.onQuery("", fieldText = "ab")).isEqualTo("")
        // The late echo of "ab" now counts as an outside change too.
        assertThat(sync.onQuery("ab", fieldText = "")).isEqualTo("ab")
    }

    @Test
    fun `a typed-back value matches its own echo, not an older one`() {
        sync.onEdit("a")
        sync.onEdit("ab")
        sync.onEdit("a")

        assertThat(sync.onQuery("a", fieldText = "a")).isNull()
        assertThat(sync.onQuery("ab", fieldText = "a")).isNull()
        assertThat(sync.onQuery("a", fieldText = "a")).isNull()
    }

    @Test
    fun `a query that already matches the field changes nothing`() {
        assertThat(sync.onQuery("abc", fieldText = "abc")).isNull()
    }
}
