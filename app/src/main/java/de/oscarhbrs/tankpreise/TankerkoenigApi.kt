package de.oscarhbrs.tankpreise

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

class ApiException(message: String) : Exception(message)

data class PriceInfo(val isOpen: Boolean, val e5: Double?, val e10: Double?, val diesel: Double?)

/**
 * Zugriff auf die freie Tankerkönig-API (Daten der Markttransparenzstelle für Kraftstoffe).
 * Doku: https://creativecommons.tankerkoenig.de
 */
class TankerkoenigApi {

    /** Alle Tankstellen im Umkreis (max. 25 km) mit E5-, E10- und Dieselpreis. */
    suspend fun list(lat: Double, lng: Double, radiusKm: Double, apiKey: String): List<Station> =
        withContext(Dispatchers.IO) {
            val url = String.format(
                Locale.US,
                "%s/list.php?lat=%.5f&lng=%.5f&rad=%.1f&sort=dist&type=all&apikey=%s",
                BASE, lat, lng, radiusKm.coerceIn(1.0, 25.0), enc(apiKey)
            )
            val json = getWithRetry(url)
            val arr = json.optJSONArray("stations") ?: return@withContext emptyList()
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { parseStation(it) } }
        }

    /** Aktuelle Preise für bestimmte Tankstellen (z. B. Favoriten). */
    suspend fun prices(ids: List<String>, apiKey: String): Map<String, PriceInfo> =
        withContext(Dispatchers.IO) {
            val result = HashMap<String, PriceInfo>()
            for (chunk in ids.chunked(10)) {
                val url = "$BASE/prices.php?ids=${chunk.joinToString(",") { enc(it) }}&apikey=${enc(apiKey)}"
                val prices = getWithRetry(url).optJSONObject("prices") ?: continue
                for (id in chunk) {
                    val o = prices.optJSONObject(id) ?: continue
                    result[id] = PriceInfo(
                        isOpen = o.optString("status") == "open",
                        e5 = o.priceOrNull("e5"),
                        e10 = o.priceOrNull("e10"),
                        diesel = o.priceOrNull("diesel")
                    )
                }
            }
            result
        }

    private fun parseStation(o: JSONObject): Station? {
        val id = o.str("id")
        if (id.isEmpty() || o.isNull("lat") || o.isNull("lng")) return null
        return Station(
            id = id,
            name = o.str("name"),
            brand = o.str("brand"),
            street = o.str("street"),
            houseNumber = o.str("houseNumber"),
            postCode = o.str("postCode"),
            place = o.str("place"),
            lat = o.optDouble("lat"),
            lng = o.optDouble("lng"),
            isOpen = o.optBoolean("isOpen", false),
            e5 = o.priceOrNull("e5"),
            e10 = o.priceOrNull("e10"),
            diesel = o.priceOrNull("diesel")
        )
    }

    /** Bis zu 3 Versuche bei Netzwerkfehlern (der Tankerkönig-Server ist manchmal kurz nicht erreichbar). */
    private suspend fun getWithRetry(url: String): JSONObject {
        var lastError: IOException? = null
        repeat(3) { attempt ->
            try {
                return get(url)
            } catch (e: ApiException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt < 2) delay(1500L * (attempt + 1))
            }
        }
        val e = lastError
        throw ApiException(
            when (e) {
                is UnknownHostException -> "Server nicht gefunden – Internet/DNS prüfen"
                is SocketTimeoutException -> "Tankerkönig antwortet nicht (Zeitüberschreitung)"
                else -> "Tankerkönig nicht erreichbar (${e?.javaClass?.simpleName}: ${e?.cause?.javaClass?.simpleName ?: e?.message})"
            }
        )
    }

    private fun get(url: String): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "Tankpreise-Android")
            val code = conn.responseCode
            val stream = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?: throw ApiException("Server antwortet nicht (HTTP $code)")
            val text = stream.bufferedReader().use { it.readText() }
            val json = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw ApiException("Ungültige Antwort vom Server (HTTP $code)")
            }
            if (!json.optBoolean("ok", false)) {
                throw ApiException(json.optString("message").ifBlank { "Unbekannter Fehler (HTTP $code)" })
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    companion object {
        private const val BASE = "https://creativecommons.tankerkoenig.de/json"
    }
}

private fun JSONObject.str(name: String): String =
    if (isNull(name)) "" else optString(name, "").trim()

private fun JSONObject.priceOrNull(name: String): Double? {
    val v = opt(name)
    return if (v is Number && v.toDouble() > 0.0) v.toDouble() else null
}
