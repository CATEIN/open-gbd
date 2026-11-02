package app.opengbd.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import androidx.datastore.dataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.InputStream
import java.io.OutputStream

private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

private object AppStateSerializer : Serializer<AppState> {
    override val defaultValue = AppState()

    override suspend fun readFrom(input: InputStream): AppState =
        try {
            json.decodeFromString(AppState.serializer(), input.readBytes().decodeToString())
        } catch (e: SerializationException) {
            throw CorruptionException("Cannot read settings", e)
        }

    override suspend fun writeTo(t: AppState, output: OutputStream) {
        output.write(json.encodeToString(AppState.serializer(), t).encodeToByteArray())
    }
}

private val Context.appStateStore: DataStore<AppState> by dataStore(
    fileName = "open_gbd_settings.json",
    serializer = AppStateSerializer,
)

class SettingsStore(context: Context, scope: CoroutineScope) {
    private val store = context.applicationContext.appStateStore

    /** Settings as stored. Unlike [state], this never emits placeholder defaults before the file loads. */
    val data: Flow<AppState> = store.data.catch { e ->
        Timber.e(e, "Settings read failed; using defaults")
        emit(AppState())
    }

    /**
     * Always holds the latest settings, so the notification listener can read them synchronously.
     * Holds defaults for the first few milliseconds after process start.
     */
    val state: StateFlow<AppState> = data.stateIn(scope, SharingStarted.Eagerly, AppState())

    suspend fun awaitLoaded(): AppState = data.first()

    suspend fun update(transform: (AppState) -> AppState) {
        store.updateData(transform)
    }

    suspend fun updateNotifications(transform: (NotificationSettings) -> NotificationSettings) =
        update { it.copy(notifications = transform(it.notifications)) }

    suspend fun updateApp(packageName: String, transform: (AppRule) -> AppRule) = update { state ->
        val current = state.apps[packageName] ?: newRule(packageName, state.notifications)
        state.copy(apps = state.apps + (packageName to transform(current)))
    }

    companion object {
        fun newRule(packageName: String, settings: NotificationSettings) = AppRule(
            packageName = packageName,
            muteState = if (settings.muteNewApps) MuteState.Always else MuteState.Never,
        )
    }
}
