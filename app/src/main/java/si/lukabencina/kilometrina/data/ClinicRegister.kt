package si.lukabencina.kilometrina.data

import java.text.Normalizer
import kotlin.math.abs

/** A dental clinic from the public registers. It only suggests a name; the user always confirms it. */
data class Clinic(val name: String, val street: String, val post: String, val town: String, val municipality: String = town,
    val lat: Double? = null, val lon: Double? = null) {
    /** Full enough for the phone's geocoder. */
    val address: String get() = "$street, $post $town"

    /** Text for a trip entered by hand. */
    val tripLabel: String get() = if (name.contains(town, ignoreCase = true)) name else "$name, $town"

    fun distanceTo(lat: Double, lon: Double): Double? =
        if (this.lat == null || this.lon == null) null else SavedPlaceRepository.distanceMeters(this.lat, this.lon, lat, lon)
}

/**
 * Clinics bundled with the app, so suggestions work offline and no visited place leaves the phone.
 * A few addresses have no coordinates; those are compared with the address that the phone gave to the point.
 */
class ClinicRegister(val clinics: List<Clinic>) {
    private class Entry(val clinic: Clinic) {
        val address = StreetAddress.parse(clinic.street)
        val towns = setOf(searchable(clinic.town), searchable(clinic.municipality))
        val name = searchable(clinic.name)
        val text = " $name ${searchable(clinic.address)} ${searchable(clinic.municipality)}"
    }

    data class Match(val clinic: Clinic, val sameAddress: Boolean, val distance: Double?)

    private val entries = clinics.map(::Entry)

    /** Clinics at the address in [label] first, then the closest ones. */
    fun near(label: String, lat: Double, lon: Double, limit: Int = 8): List<Match> {
        val place = TownAddress.parse(label)
        return entries.mapNotNull { entry ->
            val gap = place?.takeIf { it.isIn(entry.clinic.post, entry.towns) }?.address?.gapTo(entry.address)
            val distance = entry.clinic.distanceTo(lat, lon)
            // The phone may name a neighbouring building or another village, so a known position decides.
            val close = if (distance != null) distance <= NEARBY_METERS else gap != null && gap <= MAX_GAP
            if (close) Match(entry.clinic, gap == 0, distance) to (gap ?: Int.MAX_VALUE) else null
        }.sortedWith(compareByDescending<Pair<Match, Int>> { it.first.sameAddress }
            .thenBy(nullsLast()) { it.first.distance }.thenBy { it.second }).take(limit).map { it.first }
    }

    /**
     * Every typed word must start a word of the clinic's name or address; accents and case do not matter.
     * With a position the closest come first, otherwise the names that begin with the query.
     */
    fun search(query: String, lat: Double? = null, lon: Double? = null, limit: Int = 20): List<Clinic> {
        val wanted = searchable(query)
        if (wanted.length < MIN_QUERY) return emptyList()
        val words = wanted.split(' ')
        return entries.filter { entry -> words.all { " $it" in entry.text } }
            .sortedWith(compareBy<Entry, Double?>(nullsLast()) { if (lat == null || lon == null) null else it.clinic.distanceTo(lat, lon) }
                .thenByDescending { it.name.startsWith(wanted) }.thenBy { it.name.length })
            .take(limit).map { it.clinic }
    }

    companion object {
        const val ASSET = "clinics.tsv"
        private const val MAX_GAP = 20
        private const val NEARBY_METERS = 1_000.0
        private const val AT_CLINIC_METERS = 100.0
        private const val MIN_QUERY = 3
        val EMPTY = ClinicRegister(emptyList())

        /** The one clinic that this visit must have been to, or null when the user has to choose. */
        fun onlyLikely(matches: List<Match>): Clinic? {
            val atAddress = matches.filter { it.sameAddress }
            val candidates = atAddress.ifEmpty { matches.filter { it.distance != null && it.distance <= AT_CLINIC_METERS } }
            return candidates.singleOrNull()?.clinic
        }

        fun parse(text: String): ClinicRegister = ClinicRegister(text.lineSequence().mapNotNull { line ->
            val fields = line.split('\t')
            if (fields.size < 4) null else Clinic(fields[0], fields[1], fields[2], fields[3], fields.getOrNull(4).orEmpty().ifEmpty { fields[3] },
                fields.getOrNull(5)?.toDoubleOrNull(), fields.getOrNull(6)?.toDoubleOrNull())
        }.toList())
    }
}

private val accents = Regex("\\p{M}+")
private val separators = Regex("[^\\p{L}\\p{N}]+")

internal fun searchable(text: String): String = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
    .replace(accents, "").replace('đ', 'd').replace(separators, " ").trim()

/** Street and house number in a form that can be compared between the register and the phone's geocoder. */
internal data class StreetAddress(val type: String?, val name: List<String>, val number: Int?, val suffix: String) {
    /** 0 for the same address, null for another street; an unknown house number counts as far within the street. */
    fun gapTo(other: StreetAddress): Int? = when {
        name != other.name || (type != null && other.type != null && type != other.type) -> null
        number == null || other.number == null -> UNKNOWN_NUMBER
        else -> abs(number - other.number) * 2 + if (suffix == other.suffix) 0 else 1
    }

    companion object {
        private const val UNKNOWN_NUMBER = 19
        private val short = mapOf("ul" to "ulica", "c" to "cesta", "pl" to "ploscad", "nab" to "nabrezje")
        private val types = setOf("ulica", "cesta", "trg", "pot", "ploscad", "nabrezje")
        private val range = Regex("""([0-9]+)\s*[-/]\s*[0-9]+\s*\p{L}?\s*$""")
        private val house = Regex("""^(.*\S)\s+([0-9]{1,4})\s*(\p{L}?)$""")

        fun parse(text: String): StreetAddress {
            val parts = text.split(',').map { searchable(it.replace(range, "$1")) }.filter { it.isNotEmpty() }
            val match = parts.firstNotNullOfOrNull(house::matchEntire)
            val words = (match?.groupValues?.get(1) ?: parts.firstOrNull().orEmpty()).split(' ').map { short[it] ?: it }
            val type = words.firstOrNull { it in types }
            return StreetAddress(type, words.filterNot { it in types }.ifEmpty { words },
                match?.groupValues?.get(2)?.toIntOrNull(), match?.groupValues?.get(3).orEmpty())
        }
    }
}

/** "Dunajska cesta 154, Ljubljana" or "Dunajska cesta 154, 1000 Ljubljana", as written into trips. */
private class TownAddress(val address: StreetAddress, private val post: String?, private val town: String) {
    fun isIn(otherPost: String, towns: Set<String>): Boolean = when {
        post != null -> post == otherPost
        else -> towns.any { it == town || it.startsWith("$town ") || town.startsWith("$it ") }
    }

    companion object {
        private val postal = Regex("""([0-9]{4})\s+(\p{L}.*)""")

        fun parse(label: String): TownAddress? {
            val parts = label.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size < 2) return null
            val postal = parts.drop(1).firstNotNullOfOrNull(postal::matchEntire)
            val street = parts.takeWhile { !TownAddress.postal.matches(it) }.joinToString(",").ifEmpty { parts.first() }
            return TownAddress(StreetAddress.parse(street), postal?.groupValues?.get(1), searchable(postal?.groupValues?.get(2) ?: parts[1]))
        }
    }
}
