package com.prochainpassage.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

class Prefs(context: Context, name: String) {
    private val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    /** Stored as [[stationId, lineId, [destination, ...]], ...] */
    var favourites: List<Favourite>
        get() = runCatching {
            Json.parseToJsonElement(sp.getString("favourites", null) ?: "[]").jsonArray.map { e ->
                val (station, line, destinations) = e.jsonArray
                Favourite(
                    station.jsonPrimitive.content,
                    line.jsonPrimitive.content,
                    destinations.jsonArray.map { it.jsonPrimitive.content }.toSet(),
                )
            }
        }.getOrDefault(emptyList())
        set(value) = sp.edit {
            putString("favourites", JsonArray(value.map { f ->
                JsonArray(listOf(
                    JsonPrimitive(f.stationId),
                    JsonPrimitive(f.lineId),
                    JsonArray(f.destinations.map { JsonPrimitive(it) }),
                ))
            }).toString())
        }

    /** Last estimated walk including the margin, for the widget. Null when unknown or too far. */
    fun walk(stationId: String): Int? = sp.getInt("auto_walk_$stationId", -1).takeIf { it >= 0 }

    fun setWalk(stationId: String, minutes: Int?) = sp.edit {
        if (minutes == null) remove("auto_walk_$stationId") else putInt("auto_walk_$stationId", minutes)
    }
}
