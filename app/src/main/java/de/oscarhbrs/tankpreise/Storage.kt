package de.oscarhbrs.tankpreise

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("tankpreise", Context.MODE_PRIVATE)

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(value) = sp.edit().putString("api_key", value).apply()

    var fuel: Fuel
        get() = Fuel.values().firstOrNull { it.name == sp.getString("fuel", null) } ?: Fuel.E5
        set(value) = sp.edit().putString("fuel", value.name).apply()

    var onlyOpen: Boolean
        get() = sp.getBoolean("only_open", false)
        set(value) = sp.edit().putBoolean("only_open", value).apply()

    /** Zeitpunkt der letzten API-Abfrage (für max. 1 Abfrage pro Minute, auch über Neustarts). */
    var lastRequestTime: Long
        get() = sp.getLong("last_request", 0L)
        set(value) = sp.edit().putLong("last_request", value).apply()

    val hasSavedCamera: Boolean get() = sp.contains("cam_lat")

    // Standard: Mitte von Deutschland
    val cameraLat: Double get() = Double.fromBits(sp.getLong("cam_lat", 51.1657.toRawBits()))
    val cameraLng: Double get() = Double.fromBits(sp.getLong("cam_lng", 10.4515.toRawBits()))
    val cameraZoom: Double get() = Double.fromBits(sp.getLong("cam_zoom", 6.0.toRawBits()))

    fun saveCamera(lat: Double, lng: Double, zoom: Double) {
        sp.edit()
            .putLong("cam_lat", lat.toRawBits())
            .putLong("cam_lng", lng.toRawBits())
            .putLong("cam_zoom", zoom.toRawBits())
            .apply()
    }
}

class Favorites(context: Context) {
    private val sp = context.getSharedPreferences("favorites", Context.MODE_PRIVATE)
    private val items = LinkedHashMap<String, Station>()

    init {
        load()
    }

    fun isFavorite(id: String): Boolean = items.containsKey(id)

    fun all(): List<Station> = items.values.toList()

    /** @return true, wenn die Tankstelle jetzt Favorit ist */
    fun toggle(station: Station): Boolean {
        val nowFavorite = if (items.remove(station.id) != null) {
            false
        } else {
            items[station.id] = station
            true
        }
        save()
        return nowFavorite
    }

    private fun load() {
        val raw = sp.getString("items", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val s = Station(
                    id = o.getString("id"),
                    name = o.optString("name"),
                    brand = o.optString("brand"),
                    street = o.optString("street"),
                    houseNumber = o.optString("houseNumber"),
                    postCode = o.optString("postCode"),
                    place = o.optString("place"),
                    lat = o.getDouble("lat"),
                    lng = o.getDouble("lng"),
                    isOpen = false,
                    e5 = null,
                    e10 = null,
                    diesel = null
                )
                items[s.id] = s
            }
        } catch (e: JSONException) {
            // kaputte Daten ignorieren
        }
    }

    private fun save() {
        val arr = JSONArray()
        for (s in items.values) {
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("brand", s.brand)
                    .put("street", s.street)
                    .put("houseNumber", s.houseNumber)
                    .put("postCode", s.postCode)
                    .put("place", s.place)
                    .put("lat", s.lat)
                    .put("lng", s.lng)
            )
        }
        sp.edit().putString("items", arr.toString()).apply()
    }
}

/** Ein bereits geladener Umkreis (Mittelpunkt, Radius, Ladezeitpunkt). */
data class LoadedArea(val lat: Double, val lng: Double, val radiusKm: Double, val time: Long)

fun Station.toJson(): JSONObject {
    val o = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("brand", brand)
        .put("street", street)
        .put("houseNumber", houseNumber)
        .put("postCode", postCode)
        .put("place", place)
        .put("lat", lat)
        .put("lng", lng)
        .put("isOpen", isOpen)
    e5?.let { o.put("e5", it) }
    e10?.let { o.put("e10", it) }
    diesel?.let { o.put("diesel", it) }
    return o
}

fun stationFromJson(o: JSONObject): Station = Station(
    id = o.getString("id"),
    name = o.optString("name"),
    brand = o.optString("brand"),
    street = o.optString("street"),
    houseNumber = o.optString("houseNumber"),
    postCode = o.optString("postCode"),
    place = o.optString("place"),
    lat = o.getDouble("lat"),
    lng = o.getDouble("lng"),
    isOpen = o.optBoolean("isOpen", false),
    e5 = if (o.has("e5")) o.getDouble("e5") else null,
    e10 = if (o.has("e10")) o.getDouble("e10") else null,
    diesel = if (o.has("diesel")) o.getDouble("diesel") else null
)

/** Speichert geladene Tankstellen und Bereiche, damit ein App-Neustart keine neue Abfrage braucht. */
class StationCache(context: Context) {
    private val file = File(context.filesDir, "station_cache.json")

    fun load(): Pair<List<Station>, List<LoadedArea>> {
        if (!file.exists()) return Pair(emptyList(), emptyList())
        return try {
            val root = JSONObject(file.readText())
            val st = root.getJSONArray("stations")
            val ar = root.getJSONArray("areas")
            val stations = (0 until st.length()).map { stationFromJson(st.getJSONObject(it)) }
            val areas = (0 until ar.length()).map {
                val a = ar.getJSONObject(it)
                LoadedArea(a.getDouble("lat"), a.getDouble("lng"), a.getDouble("radiusKm"), a.getLong("time"))
            }
            stations to areas
        } catch (e: Exception) {
            Pair(emptyList(), emptyList())
        }
    }

    fun save(stations: Collection<Station>, areas: List<LoadedArea>) {
        try {
            val st = JSONArray()
            stations.forEach { st.put(it.toJson()) }
            val ar = JSONArray()
            areas.forEach {
                ar.put(JSONObject().put("lat", it.lat).put("lng", it.lng).put("radiusKm", it.radiusKm).put("time", it.time))
            }
            file.writeText(JSONObject().put("stations", st).put("areas", ar).toString())
        } catch (e: Exception) {
            // Cache ist optional
        }
    }
}
