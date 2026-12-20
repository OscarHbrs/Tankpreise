package de.oscarhbrs.tankpreise

import java.util.Locale
import kotlin.math.roundToInt

enum class Fuel(val apiName: String, val label: String) {
    E5("e5", "Super E5"),
    E10("e10", "Super E10"),
    DIESEL("diesel", "Diesel")
}

data class Station(
    val id: String,
    val name: String,
    val brand: String,
    val street: String,
    val houseNumber: String,
    val postCode: String,
    val place: String,
    val lat: Double,
    val lng: Double,
    val isOpen: Boolean,
    val e5: Double?,
    val e10: Double?,
    val diesel: Double?
) {
    fun price(fuel: Fuel): Double? = when (fuel) {
        Fuel.E5 -> e5
        Fuel.E10 -> e10
        Fuel.DIESEL -> diesel
    }

    val title: String
        get() = brand.ifBlank { name }.prettify()

    val address: String
        get() {
            val streetPart = "${street.prettify()} $houseNumber".trim()
            val placePart = "$postCode ${place.prettify()}".trim()
            return listOf(streetPart, placePart).filter { it.isNotEmpty() }.joinToString(", ")
        }
}

/** Macht aus "ARAL TANKSTELLE" ein lesbares "Aral Tankstelle". */
fun String.prettify(): String {
    val hasLetters = any { it.isLetter() }
    if (!hasLetters || this != uppercase() || length <= 3) return this
    return lowercase(Locale.GERMANY)
        .split(" ")
        .joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(Locale.GERMANY) } }
}

object Format {
    fun price(p: Double?): String = if (p == null) "–" else "%.3f".format(Locale.GERMANY, p)

    fun distance(meters: Double): String =
        if (meters < 1000) "${meters.roundToInt()} m"
        else "%.1f km".format(Locale.GERMANY, meters / 1000.0)
}
