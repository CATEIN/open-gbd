package app.opengbd.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The settings file's format, including what's needed to read files from older versions. */
object AppStateJson {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(state: AppState): String = json.encodeToString(AppState.serializer(), state)

    fun decode(text: String): AppState =
        json.decodeFromJsonElement(AppState.serializer(), migrateMuteStates(json.parseToJsonElement(text)))

    /** Apps used to have a fixed "muteState" rather than a set of days. */
    private fun migrateMuteStates(root: JsonElement): JsonElement {
        val apps = (root as? JsonObject)?.get("apps") as? JsonObject ?: return root
        val migrated = apps.mapValues { (_, value) ->
            val app = value.jsonObject
            val old = app["muteState"]?.jsonPrimitive?.content
            if (old == null || "mutedDays" in app) return@mapValues value
            val days = when (old) {
                "Always" -> 1..7
                "Weekdays" -> 1..5
                "Weekends" -> 6..7
                else -> IntRange.EMPTY
            }
            JsonObject(app + ("mutedDays" to buildJsonArray { days.forEach { add(JsonPrimitive(it)) } }))
        }
        return JsonObject(root.jsonObject + ("apps" to JsonObject(migrated)))
    }
}
