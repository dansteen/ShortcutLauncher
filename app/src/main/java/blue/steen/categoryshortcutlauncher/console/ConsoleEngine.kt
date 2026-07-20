package blue.steen.categoryshortcutlauncher.console

import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import net.objecthunter.exp4j.ExpressionBuilder

/** A non-app console result: a big answer line plus a small detail line. */
data class ConsoleAnswer(val title: String, val detail: String)

/**
 * Evaluates console queries into answers: unit conversions
 * ("3.5 kg to lb"), timezone lookups ("time in tokyo"), and math
 * expressions ("(9*9)/4^2", via exp4j). App matching is done by the UI —
 * this object is pure logic.
 */
object ConsoleEngine {

    fun evaluate(rawQuery: String): List<ConsoleAnswer> {
        val query = rawQuery.trim()
        if (query.isEmpty()) return emptyList()
        // Unit conversion first: its unit lookup is exact, so "12 km to mi"
        // can never be misread as a time query.
        convert(query)?.let { return listOf(it) }
        timeConversion(query)?.let { return listOf(it) }
        val zones = timezones(query)
        if (zones.isNotEmpty()) return zones
        return listOfNotNull(math(query))
    }

    // ---------------------------------------------------------------- math

    private fun math(query: String): ConsoleAnswer? {
        // Require an actual operation so plain text/numbers aren't echoed.
        if (!query.any { it in "+*/^%(" } && query.count { it == '-' } == 0) return null
        return try {
            val value = ExpressionBuilder(query).build().evaluate()
            ConsoleAnswer(formatNumber(value), "= $query")
        } catch (e: Exception) {
            null
        }
    }

    private fun formatNumber(value: Double): String = when {
        value.isNaN() || value.isInfinite() -> value.toString()
        value == Math.floor(value) && Math.abs(value) < 1e15 -> value.toLong().toString()
        Math.abs(value) in 1e-6..1e15 ->
            String.format(Locale.US, "%.8f", value).trimEnd('0').trimEnd('.')
        else -> String.format(Locale.US, "%.6e", value)
    }

    // ---------------------------------------------------- unit conversions

    private class Unit(
        val display: String,
        val toBase: (Double) -> Double,
        val fromBase: (Double) -> Double
    )

    private class Category(val name: String, val units: Map<String, Unit>)

    private fun linear(display: String, factor: Double, vararg names: String) =
        names.map { it to Unit(display, { v -> v * factor }, { v -> v / factor }) }

    private val categories: List<Category> = listOf(
        Category(
            "Length", (
                linear("mm", 0.001, "mm", "millimeter", "millimeters") +
                    linear("cm", 0.01, "cm", "centimeter", "centimeters") +
                    linear("m", 1.0, "m", "meter", "meters", "metre", "metres") +
                    linear("km", 1000.0, "km", "kilometer", "kilometers") +
                    linear("in", 0.0254, "in", "inch", "inches", "\"") +
                    linear("ft", 0.3048, "ft", "foot", "feet", "'") +
                    linear("yd", 0.9144, "yd", "yard", "yards") +
                    linear("mi", 1609.344, "mi", "mile", "miles") +
                    linear("nmi", 1852.0, "nmi", "nauticalmile")
                ).toMap()
        ),
        Category(
            "Mass", (
                linear("mg", 1e-6, "mg") +
                    linear("g", 0.001, "g", "gram", "grams") +
                    linear("kg", 1.0, "kg", "kilogram", "kilograms", "kilo", "kilos") +
                    linear("t", 1000.0, "t", "tonne", "tonnes") +
                    linear("oz", 0.028349523125, "oz", "ounce", "ounces") +
                    linear("lb", 0.45359237, "lb", "lbs", "pound", "pounds") +
                    linear("st", 6.35029318, "st", "stone")
                ).toMap()
        ),
        Category(
            "Volume", (
                linear("ml", 0.001, "ml", "milliliter", "milliliters") +
                    linear("l", 1.0, "l", "liter", "liters", "litre", "litres") +
                    linear("tsp", 0.00492892159375, "tsp", "teaspoon", "teaspoons") +
                    linear("tbsp", 0.01478676478125, "tbsp", "tablespoon", "tablespoons") +
                    linear("fl oz", 0.0295735295625, "floz") +
                    linear("cup", 0.2365882365, "cup", "cups") +
                    linear("pt", 0.473176473, "pt", "pint", "pints") +
                    linear("qt", 0.946352946, "qt", "quart", "quarts") +
                    linear("gal", 3.785411784, "gal", "gallon", "gallons")
                ).toMap()
        ),
        Category(
            "Temperature", mapOf(
                *listOf("c", "°c", "celsius").map {
                    it to Unit("°C", { v -> v }, { v -> v })
                }.toTypedArray(),
                *listOf("f", "°f", "fahrenheit").map {
                    it to Unit("°F", { v -> (v - 32) * 5 / 9 }, { v -> v * 9 / 5 + 32 })
                }.toTypedArray(),
                *listOf("k", "kelvin").map {
                    it to Unit("K", { v -> v - 273.15 }, { v -> v + 273.15 })
                }.toTypedArray()
            )
        ),
        Category(
            "Speed", (
                linear("m/s", 1.0, "m/s", "mps") +
                    linear("km/h", 1 / 3.6, "kmh", "kph", "km/h") +
                    linear("mph", 0.44704, "mph") +
                    linear("kn", 0.514444444, "kn", "knot", "knots")
                ).toMap()
        ),
        Category(
            "Data", (
                linear("bit", 1 / 8.0, "bit", "bits") +
                    linear("B", 1.0, "b", "byte", "bytes") +
                    linear("KB", 1024.0, "kb", "kib") +
                    linear("MB", 1048576.0, "mb", "mib") +
                    linear("GB", 1073741824.0, "gb", "gib") +
                    linear("TB", 1099511627776.0, "tb", "tib")
                ).toMap()
        ),
        Category(
            "Time", (
                linear("ms", 0.001, "ms", "millisecond", "milliseconds") +
                    linear("s", 1.0, "s", "sec", "secs", "second", "seconds") +
                    linear("min", 60.0, "min", "mins", "minute", "minutes") +
                    linear("h", 3600.0, "h", "hr", "hrs", "hour", "hours") +
                    linear("days", 86400.0, "day", "days") +
                    linear("weeks", 604800.0, "week", "weeks", "wk")
                ).toMap()
        ),
        Category(
            "Area", (
                linear("m²", 1.0, "m2", "sqm") +
                    linear("km²", 1e6, "km2", "sqkm") +
                    linear("ft²", 0.09290304, "ft2", "sqft") +
                    linear("acres", 4046.8564224, "acre", "acres") +
                    linear("ha", 10000.0, "ha", "hectare", "hectares") +
                    linear("mi²", 2589988.110336, "mi2", "sqmi")
                ).toMap()
        )
    )

    private val convertPattern = Regex(
        "^(-?\\d+(?:[.,]\\d+)?)\\s*([a-zA-Z°/²\"']+2?)\\s+(?:to|in|as|->|→)\\s+([a-zA-Z°/²\"']+2?)$",
        RegexOption.IGNORE_CASE
    )

    private fun convert(query: String): ConsoleAnswer? {
        val match = convertPattern.find(query) ?: return null
        val value = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val fromName = match.groupValues[2].lowercase(Locale.US)
        val toName = match.groupValues[3].lowercase(Locale.US)
        for (category in categories) {
            val from = category.units[fromName] ?: continue
            val to = category.units[toName] ?: continue
            val result = to.fromBase(from.toBase(value))
            return ConsoleAnswer(
                "${formatNumber(value)} ${from.display} = ${formatNumber(result)} ${to.display}",
                category.name
            )
        }
        return null
    }

    // ------------------------------------------------------------ timezones

    private val zoneAliases = mapOf(
        "utc" to "UTC", "gmt" to "UTC", "zulu" to "UTC",
        "est" to "America/New_York", "edt" to "America/New_York",
        "eastern" to "America/New_York",
        "cst" to "America/Chicago", "cdt" to "America/Chicago",
        "central" to "America/Chicago",
        "mst" to "America/Denver", "mdt" to "America/Denver",
        "mountain" to "America/Denver",
        "pst" to "America/Los_Angeles", "pdt" to "America/Los_Angeles",
        "pacific" to "America/Los_Angeles",
        "akst" to "America/Anchorage", "akdt" to "America/Anchorage",
        "hst" to "Pacific/Honolulu",
        "ast" to "America/Halifax", "nst" to "America/St_Johns",
        "brt" to "America/Sao_Paulo",
        "cet" to "Europe/Paris", "cest" to "Europe/Paris",
        "eet" to "Europe/Athens", "eest" to "Europe/Athens",
        "wet" to "Europe/Lisbon", "west" to "Europe/Lisbon",
        "bst" to "Europe/London", "uk" to "Europe/London",
        "msk" to "Europe/Moscow",
        "ist" to "Asia/Kolkata", "pkt" to "Asia/Karachi",
        "ict" to "Asia/Bangkok", "wib" to "Asia/Jakarta",
        "sgt" to "Asia/Singapore", "hkt" to "Asia/Hong_Kong",
        "pht" to "Asia/Manila",
        "jst" to "Asia/Tokyo", "kst" to "Asia/Seoul",
        "awst" to "Australia/Perth", "acst" to "Australia/Adelaide",
        "aest" to "Australia/Sydney", "aedt" to "Australia/Sydney",
        "nzst" to "Pacific/Auckland", "nzdt" to "Pacific/Auckland",
        "israel" to "Asia/Jerusalem", "idt" to "Asia/Jerusalem"
    )

    /** "2pm est to ict", "14:30 utc in tokyo", "9:15am pst -> asia/bangkok". */
    private val timeConvertPattern = Regex(
        "^(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\s+([a-zA-Z/_ ]+?)\\s+(?:to|in|as|->|→)\\s+([a-zA-Z/_ ]+)$",
        RegexOption.IGNORE_CASE
    )

    private fun timeConversion(query: String): ConsoleAnswer? {
        val match = timeConvertPattern.find(query) ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
        when (match.groupValues[3].lowercase(Locale.US)) {
            "pm" -> if (hour < 12) hour += 12
            "am" -> if (hour == 12) hour = 0
        }
        if (hour > 23 || minute > 59) return null
        val fromZone = resolveZones(match.groupValues[4].trim().lowercase(Locale.US))
            .firstOrNull() ?: return null
        val toZone = resolveZones(match.groupValues[5].trim().lowercase(Locale.US))
            .firstOrNull() ?: return null
        // Anchor on today's date in the source zone.
        val source = ZonedDateTime.now(fromZone)
            .withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        val target = source.withZoneSameInstant(toZone)
        val format = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
        val dayShift = target.toLocalDate().toEpochDay() - source.toLocalDate().toEpochDay()
        val dayNote = when {
            dayShift > 0 -> " (+${dayShift}d)"
            dayShift < 0 -> " (${dayShift}d)"
            else -> ""
        }
        return ConsoleAnswer(
            "${target.format(format)}$dayNote ${toZone.id}",
            "${source.format(format)} ${fromZone.id} → ${toZone.id}"
        )
    }

    private val timePattern = Regex(
        "^(?:time|now)(?:\\s+in)?\\s+(.+)$", RegexOption.IGNORE_CASE
    )

    private fun timezones(query: String): List<ConsoleAnswer> {
        val place = timePattern.find(query)?.groupValues?.get(1)?.trim()?.lowercase(Locale.US)
            ?: return emptyList()
        if (place.isEmpty()) return emptyList()
        val formatter = DateTimeFormatter.ofPattern("HH:mm EEE, MMM d", Locale.US)
        return resolveZones(place).take(3).map { zone ->
            ConsoleAnswer(ZonedDateTime.now(zone).format(formatter), zone.id)
        }
    }

    private fun resolveZones(place: String): List<ZoneId> {
        zoneAliases[place]?.let { return listOf(ZoneId.of(it)) }
        val needle = place.replace(' ', '_')
        return ZoneId.getAvailableZoneIds()
            .filter { it.lowercase(Locale.US).contains(needle) }
            .sorted()
            .map { ZoneId.of(it) }
    }
}
