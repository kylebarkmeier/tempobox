package com.tempobox.common

/**
 * A copy of this list with the element at [from] taken out and inserted so
 * that it ends up at index [to] of the result (the same meaning as Media3's
 * `moveMediaItem(from, to)`). Out-of-range indices leave the list unchanged:
 * a drag can report a position the list no longer has once it changed
 * underneath.
 */
fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    val result = toMutableList()
    result.add(to, result.removeAt(from))
    return result
}
