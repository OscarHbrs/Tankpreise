package de.oscarhbrs.tankpreise

import android.content.Context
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
