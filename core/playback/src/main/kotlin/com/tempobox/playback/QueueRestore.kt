package com.tempobox.playback

import androidx.media3.common.Player
import com.tempobox.model.RepeatMode

/**
 * Pure helpers for rebuilding the persisted queue after process death, when
 * some stored rows may no longer exist in the library.
 */
object QueueRestore {

    /**
     * Where the stored current item sits after rows with missing ids were
     * dropped from [storedIds]: the count of surviving entries before
     * [storedIndex]. When the current item itself vanished, this lands on the
     * next surviving entry, which is what auto-advance would have reached.
     * Positional, so duplicate ids in the stored queue stay correct. Callers
     * still clamp to the rebuilt list's bounds.
     */
    fun remapIndex(storedIds: List<Long>, existingIds: Collection<Long>, storedIndex: Int): Int {
        val existing = existingIds.toHashSet()
        return storedIds.take(storedIndex.coerceAtLeast(0)).count { it in existing }
    }

    /**
     * The player repeat mode to set when the stored queue is handed out, or
     * null to leave the player alone. Media3 also asks for the queue with
     * [isForPlayback] false, when System UI only wants the resume card at
     * boot. Changing the mode then fires onRepeatModeChanged, whose snapshot
     * save would write the still-empty player over the stored queue.
     */
    fun repeatModeToApply(stored: RepeatMode, isForPlayback: Boolean): Int? {
        if (!isForPlayback) return null
        return when (stored) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
    }
}
