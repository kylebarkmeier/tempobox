package com.tempobox.playback

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The file side of the on-device logs ([VoiceLog], [AudioEventLog]): lines
 * are appended by one writer coroutine draining a channel, so they land in
 * the order they were sent, and the file rotates to `<name>.1` once it
 * reaches [maxBytes]. Failures are logged under [tag] once per cause (the
 * writer runs per line, and a full disk would otherwise warn on every
 * event) and never end the writer. If rotation keeps failing, lines are
 * dropped once the file reaches twice [maxBytes].
 */
internal class RotatingLineFile(
    private val file: File,
    private val dispatcher: CoroutineDispatcher,
    scope: CoroutineScope,
    private val maxBytes: Long,
    private val tag: String,
) {

    private val pending = Channel<String>(Channel.UNLIMITED)

    /**
     * Failure causes already logged. Only the writer coroutine touches it,
     * one line at a time. A cause is forgotten once the step it names works
     * again, so a later episode is logged anew.
     */
    private val reported = HashSet<String>()

    init {
        scope.launch { for (line in pending) write(line) }
    }

    /** Queues [line] for the writer; never blocks. */
    fun append(line: String) {
        pending.trySend(line) // unlimited buffer: never fails while the channel is open
    }

    private suspend fun write(line: String) = withContext(dispatcher) {
        try {
            if (!rotateIfFull() && file.length() >= 2 * maxBytes) {
                warnOnce(CAUSE_FULL, "${file.path} cannot rotate and is twice its size limit; dropping lines")
                return@withContext
            }
            val dir = file.parentFile
            if (dir != null && !dir.isDirectory && !dir.mkdirs()) {
                warnOnce(CAUSE_MKDIRS, "Could not create ${dir.path}; dropping lines")
                return@withContext
            }
            file.appendText(line + "\n")
            reported.remove(CAUSE_MKDIRS)
            reported.removeAll { it.startsWith(CAUSE_WRITE) }
        } catch (e: Exception) {
            // One writer serves every line: a SecurityException or the like
            // must not end it, so anything but cancellation is logged here.
            if (e is CancellationException) throw e
            warnOnce(CAUSE_WRITE + e.javaClass.name, "Could not write ${file.path}", e)
        }
    }

    /**
     * Keeps one previous generation so a pull right after rotation loses
     * nothing recent. Returns false when the file is over the limit and
     * could not be rotated.
     */
    private fun rotateIfFull(): Boolean {
        if (!file.isFile || file.length() < maxBytes) return true
        val previous = File(file.path + ".1")
        if (previous.exists() && !previous.delete()) {
            warnOnce(CAUSE_ROTATE, "Could not delete ${previous.path}; keeping the oversized log")
            return false
        }
        if (!file.renameTo(previous)) {
            warnOnce(CAUSE_ROTATE, "Could not rotate ${file.path}; keeping the oversized log")
            return false
        }
        reported.remove(CAUSE_ROTATE)
        reported.remove(CAUSE_FULL)
        return true
    }

    private fun warnOnce(cause: String, message: String, e: Throwable? = null) {
        if (reported.add(cause)) Log.w(tag, "$message (logged once until it works again)", e)
    }

    private companion object {
        const val CAUSE_MKDIRS = "mkdirs"
        const val CAUSE_WRITE = "write:"
        const val CAUSE_ROTATE = "rotate"
        const val CAUSE_FULL = "full"
    }
}
