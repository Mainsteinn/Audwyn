package dev.mainstein.tunelace.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File

/**
 * All settings live in one JSON file in app-private storage, written atomically on a background thread. Saves are
 * coalesced, so dragging a slider doesn't write the file sixty times a second.
 */
class Store private constructor(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "state.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    init {
        scope.launch { for (u in dirty) save(_state.value) }
    }

    fun update(transform: (AppState) -> AppState) {
        _state.update(transform)
        dirty.trySend(Unit)
    }

    fun updateDevice(address: String, transform: (DeviceProfile) -> DeviceProfile) = update { s ->
        s.copy(devices = s.devices + (address to transform(s.devices[address] ?: DeviceProfile())))
    }

    private fun load(): AppState = try {
        if (file.baseFile.exists()) json.decodeFromString(AppState.serializer(), file.readFully().decodeToString()).upgraded() else AppState(schema = AppState.SCHEMA)
    } catch (e: Exception) {
        Log.w(TAG, "Settings unreadable, starting fresh", e)
        AppState(schema = AppState.SCHEMA)
    }

    private fun save(state: AppState) {
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(AppState.serializer(), state).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            Log.w(TAG, "Saving settings failed", e)
        }
    }

    companion object {
        private const val TAG = "Store"
        @Volatile private var instance: Store? = null
        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }
}
