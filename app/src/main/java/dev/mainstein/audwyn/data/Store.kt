package dev.mainstein.audwyn.data

import android.content.Context
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** All settings, in state.json. Read before the first frame, so the theme and its colours never flash. */
class Store private constructor(context: Context) {
    private val store = JsonStore(
        File(context.filesDir, "state.json"), AppState.serializer(), "Store",
        empty = { AppState(schema = AppState.SCHEMA) }, clean = { it.upgraded() },
    )
    val state: StateFlow<AppState> = store.state

    fun update(transform: (AppState) -> AppState) = store.update(transform)

    fun updateDevice(address: String, transform: (DeviceProfile) -> DeviceProfile) = update { s ->
        s.copy(devices = s.devices + (address to transform(s.devices[address] ?: DeviceProfile())))
    }

    companion object {
        @Volatile private var instance: Store? = null
        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }
}
