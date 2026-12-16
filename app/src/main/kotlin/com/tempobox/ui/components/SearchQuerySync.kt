package com.tempobox.ui.components

/**
 * Keeps a search field's own text in step with the query its caller holds.
 *
 * Each edit goes out to the caller at once and is remembered here. A query
 * that comes back later is either the echo of one of those edits, possibly
 * behind newer typing, or a change made somewhere else (the queue clears its
 * query when one of its two hosts leaves the screen). Echoes are ignored, so
 * a lagging query never overwrites what was just typed; other changes are
 * adopted, so the field never shows text that isn't filtering the list.
 */
internal class SearchQuerySync {
    private val sent = ArrayDeque<String>()

    /** Records [text] as sent to the caller. */
    fun onEdit(text: String) {
        sent.addLast(text)
    }

    /**
     * Called when the caller's [query] changes while the field shows
     * [fieldText]. Returns the text the field should switch to, or null to
     * leave it as it is.
     */
    fun onQuery(query: String, fieldText: String): String? {
        val echo = sent.indexOf(query)
        if (echo >= 0) {
            // Older edits can be skipped: a StateFlow drops values it was
            // given faster than they were collected.
            repeat(echo + 1) { sent.removeFirst() }
            return null
        }
        sent.clear()
        return query.takeIf { it != fieldText }
    }
}
