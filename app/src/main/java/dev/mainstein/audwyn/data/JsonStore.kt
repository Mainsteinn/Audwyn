package dev.mainstein.audwyn.data

import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * One value kept in one JSON file in app-private storage, written atomically on a background thread. Saves are
 * coalesced, so dragging a slider doesn't write the file sixty times a second.
 *
 * With [async] the file is read in the background too. Changes made before it has been read show at once and are
 * then made again on what the file held, so neither side is lost.
 */
class JsonStore<T : Any>(
    file: File,
    private val serializer: KSerializer<T>,
    private val tag: String,
    /** The value when there is no file yet, or it can't be read. */
    private val empty: () -> T,
    /** Checks and upgrades what was read; it may throw for a damaged file. */
    private val clean: (T) -> T = { it },
    /** A value that needs no file: the file is deleted instead. */
    private val isEmpty: (T) -> Boolean = { false },
    async: Boolean = false,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val file = AtomicFile(file)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    /** Changes waiting for the file to be read; null once it has been. */
    private var early: MutableList<(T) -> T>? = if (async) ArrayList() else null
    private val _state = MutableStateFlow(if (async) empty() else load())
    val state: StateFlow<T> = _state.asStateFlow()

    init {
        scope.launch {
            if (async) loaded(load())
            for (u in dirty) save(_state.value)
        }
    }

    @Synchronized private fun loaded(value: T) {
        _state.value = early.orEmpty().fold(value) { v, change -> change(v) }
        early = null
    }

    /** Changes the value. [transform] can run twice when the file hasn't been read yet, so it must only compute. */
    @Synchronized fun update(transform: (T) -> T) {
        val before = _state.value
        val next = transform(before)
        val waiting = early
        if (waiting != null) waiting += transform else if (next === before) return
        _state.value = next
        dirty.trySend(Unit)
    }

    private fun load(): T = try {
        // Read without looking for the file first: after an interrupted write, Android 9 and 10 have only its backup copy.
        clean(JSON.decodeFromString(serializer, file.readFully().decodeToString()))
    } catch (e: java.io.FileNotFoundException) {
        empty()
    } catch (e: Exception) {
        Log.w(tag, "File unreadable, starting fresh", e)
        empty()
    }

    private fun save(value: T) {
        if (isEmpty(value)) { file.delete(); return }
        val out = try { file.startWrite() } catch (e: java.io.IOException) { Log.w(tag, "Saving failed", e); return }
        try {
            out.write(JSON.encodeToString(serializer, value).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            Log.w(tag, "Saving failed", e)
        }
    }

    /** A choice this version doesn't know becomes the default one instead of making the whole file unreadable. */
    private companion object { val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true } }
}
