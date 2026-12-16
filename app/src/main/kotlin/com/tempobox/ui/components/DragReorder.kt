package com.tempobox.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tempobox.common.moved
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * Local order of a list while a row is dragged. The list follows the finger
 * here and is committed once, on drop, so a drag costs one write (one
 * timeline move for the queue, one playlist rewrite) however far it travels.
 *
 * After the drop the dragged order stays on screen until the upstream list
 * changes, so the row does not jump back while the commit is in flight.
 */
@Stable
class DragOrder<T> internal constructor(private val key: (T) -> Any) {
    /**
     * The latest list from the ViewModel, for the drag callbacks, which run
     * outside composition. A plain field set on every composition: the list
     * composables read [itemsFor] instead, so that a new upstream list reaches
     * them as a new value (a remembered LazyColumn content lambda would not
     * see a change to this field).
     */
    internal var upstream: List<T> = emptyList()

    /** A dragged order and the upstream list it was built from. */
    private class Pending<T>(val basis: List<T>, val order: List<T>)

    private var pending: Pending<T>? by mutableStateOf(null)
    private var dragging by mutableStateOf(false)
    private var startIndex = -1

    /** What a list fed [upstream] shows: the dragged order while it is current, else [upstream]. */
    fun itemsFor(upstream: List<T>): List<T> =
        pending?.takeIf { dragging || it.basis == upstream }?.order ?: upstream

    /** [itemsFor] the latest upstream list. */
    val items: List<T> get() = itemsFor(upstream)

    internal fun move(fromKey: Any?, toKey: Any?) {
        val base = items
        val from = base.indexOfFirst { key(it) == fromKey }
        val to = base.indexOfFirst { key(it) == toKey }
        if (from >= 0 && to >= 0) pending = Pending(upstream, base.moved(from, to))
    }

    /** Call from the drag handle's onDragStarted. */
    fun start(item: T) {
        // A dragged order still waiting for its commit stays the base, so a
        // quick second drag does not snap the list back first.
        if (pending?.basis != upstream) pending = null
        dragging = true
        startIndex = items.indexOfFirst { key(it) == key(item) }
    }

    /**
     * Call from the drag handle's onDragStopped. Hands [commit] the dragged
     * item, its index when the drag started, its index now, and the whole
     * order as displayed; skipped when the row ended where it started.
     */
    fun stop(item: T, commit: (item: T, from: Int, to: Int, order: List<T>) -> Unit) {
        val order = items
        dragging = false
        val to = order.indexOfFirst { key(it) == key(item) }
        if (startIndex >= 0 && to >= 0 && to != startIndex) commit(item, startIndex, to, order)
        startIndex = -1
    }
}

/**
 * What a reorderable list composes from: [items] to show, the [order] the
 * drag handles report to, and the library [state] that drives the drag.
 */
data class DragReorder<T>(
    val items: List<T>,
    val order: DragOrder<T>,
    val state: ReorderableLazyListState,
)

/** A [DragOrder] fed from [items], plus the library state that drives the drag. */
@Composable
fun <T> rememberDragOrder(
    items: List<T>,
    listState: LazyListState,
    key: (T) -> Any,
): DragReorder<T> {
    val order = remember { DragOrder(key) }
    order.upstream = items
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        order.move(from.key, to.key)
    }
    // Read here, in composition, so a new upstream list or a drag step
    // recomposes the caller and hands the LazyColumn a new list.
    return DragReorder(order.itemsFor(items), order, reorderState)
}

/** The grip a row is dragged by; long-press on the row stays free for multi-select. */
@Composable
fun ReorderableCollectionItemScope.DragHandle(
    onDragStarted: () -> Unit,
    onDragStopped: () -> Unit,
) {
    Icon(
        Icons.Filled.DragHandle,
        contentDescription = "Drag to reorder",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .draggableHandle(
                onDragStarted = { onDragStarted() },
                onDragStopped = onDragStopped,
            )
            .minimumInteractiveComponentSize()
            .padding(4.dp),
    )
}
