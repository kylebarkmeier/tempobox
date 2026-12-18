package com.tempobox.playback

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import com.tempobox.common.ApplicationScope
import com.tempobox.common.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Debug builds only: a timestamped record of what the player saw around
 * audio problems, kept on the device so a "the sound dipped at about 9:50"
 * report can be matched to events after logcat has rolled over.
 * [AudioEventRecorder] feeds it; its event names are listed in
 * docs/ARCHITECTURE.md. Ducking is not here: Media3 does not report it, but
 * `adb shell dumpsys audio` lists which app asked to duck and when.
 *
 * Pull from a debug build with
 * `adb exec-out run-as com.tempobox.debug cat no_backup/audio/events.log`
 * (the previous rotation is `events.log.1`).
 */
@Singleton
class AudioEventLog internal constructor(
    file: File,
    dispatcher: CoroutineDispatcher,
    scope: CoroutineScope,
    /** False in release builds: nothing is recorded or written. */
    val enabled: Boolean,
    maxBytes: Long = MAX_BYTES,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @IoDispatcher dispatcher: CoroutineDispatcher,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        File(context.noBackupFilesDir, "audio/events.log"),
        dispatcher,
        scope,
        enabled = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
    )

    /** Created on first use, so a release build starts no writer. */
    private val out by lazy { RotatingLineFile(file, dispatcher, scope, maxBytes, TAG) }

    /**
     * Records [event] with its [fields] as `key=value` pairs; null values are
     * left out. The timestamp is taken now, not at write time.
     */
    fun record(event: String, vararg fields: Pair<String, Any?>) {
        if (!enabled) return
        val line = TIMESTAMP.format(Instant.now().atZone(ZoneId.systemDefault())) + " " + format(event, *fields)
        Log.i(TAG, line)
        out.append(line)
    }

    companion object {
        private const val TAG = "AudioEventLog"
        internal const val MAX_BYTES = 512L * 1024
        private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

        /**
         * One line without the timestamp. Values come partly from audio tags
         * (untrusted): control characters become spaces so nothing can break
         * the line or drive the terminal of whoever `cat`s the file, and
         * values with whitespace, quotes or `=` are quoted.
         */
        internal fun format(event: String, vararg fields: Pair<String, Any?>): String = buildString {
            append(event)
            for ((key, value) in fields) {
                if (value == null) continue
                append(' ').append(key).append('=').append(quoted(value.toString()))
            }
        }

        private fun quoted(raw: String): String {
            val flat = buildString(raw.length) {
                for (c in raw) append(if (c.isISOControl() || c == '\u2028' || c == '\u2029') ' ' else c)
            }
            if (flat.isNotEmpty() && flat.none { it.isWhitespace() || it == '"' || it == '=' }) return flat
            return "\"" + flat.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }
    }
}
