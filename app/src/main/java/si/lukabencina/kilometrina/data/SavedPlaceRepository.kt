package si.lukabencina.kilometrina.data

import android.content.Context
import android.location.Geocoder
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.savedPlacesDataStore by preferencesDataStore(name = "saved_places")

data class PlacePoint(val lat: Double, val lon: Double)

data class SavedPlace(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val defaultPurpose: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val matchRadiusMeters: Int = 250,
    /** Other points the user confirmed as this place, such as a second car park. */
    val extraPoints: List<PlacePoint> = emptyList(),
) {
    val hasCoordinates: Boolean
        get() = lat != null && lon != null && lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

    /** Distance to the nearest known point of this place, or null while none is known. */
    fun distanceTo(lat: Double, lon: Double): Double? {
        val main = if (hasCoordinates) listOf(PlacePoint(requireNotNull(this.lat), requireNotNull(this.lon))) else emptyList()
        return (main + extraPoints).minOfOrNull { SavedPlaceRepository.distanceMeters(lat, lon, it.lat, it.lon) }
    }
}

data class SavedPlaceMatch(
    val place: SavedPlace,
    val distanceMeters: Double,
)

internal val defaultProdent = SavedPlace(
    id = "builtin-prodent", name = "Prodent", address = "Zvezna ulica 2A, 1000 Ljubljana", matchRadiusMeters = 150,
)

internal fun List<SavedPlace>.hasProdent() = any {
    it.id == defaultProdent.id || it.name.equals(defaultProdent.name, true) ||
        it.address.contains("Zvezna ulica 2A", true)
}

// Older restores could append the stock record after the owner changed its name and address.
// Keep both places. Repair only that known pair, leaving unrelated duplicate IDs for validation.
internal fun repairProdentPair(places: List<SavedPlace>): List<SavedPlace> {
    val pair = places.filter { it.id == defaultProdent.id }
    if (pair.size != 2) return places
    val stock = pair.singleOrNull { it.name == defaultProdent.name && it.address == defaultProdent.address &&
        it.defaultPurpose.isEmpty() && it.matchRadiusMeters == defaultProdent.matchRadiusMeters } ?: return places
    val id = generateSequence("prodent-restored") { it + "-" }.first { candidate -> places.none { it.id == candidate } }
    return places.map { if (it === stock) it.copy(id = id) else it }
}

class SavedPlaceRepository(private val context: Context) {
    private val placesKey = stringSetPreferencesKey("places")
    private val defaultsSeededKey = booleanPreferencesKey("defaults_seeded_v1")
    private val unknownKey = stringPreferencesKey("unknown_locations_v1")
    private val ignoredKey = stringPreferencesKey("ignored_points_v1")

    val places: Flow<List<SavedPlace>> = context.savedPlacesDataStore.data.map { prefs ->
        repairProdentPair(prefs[placesKey].orEmpty().mapNotNull(SavedPlaceCodec::decode))
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** Points from finished trips that still need a name, oldest first. */
    val unknownLocations: Flow<List<UnknownLocation>> =
        context.savedPlacesDataStore.data.map { UnknownLocationCodec.decode(it[unknownKey]) }

    val ignoredPointCount: Flow<Int> =
        context.savedPlacesDataStore.data.map { decodePoints(it[ignoredKey].orEmpty()).size }

    suspend fun addUnknownLocations(items: List<UnknownLocation>) {
        if (items.isEmpty()) return
        context.savedPlacesDataStore.edit { prefs ->
            val ignored = decodePoints(prefs[ignoredKey].orEmpty())
            val fresh = items.filterNot { item -> ignored.any { isSamePoint(item, it.lat, it.lon) } }
            prefs[unknownKey] = UnknownLocationCodec.encode((UnknownLocationCodec.decode(prefs[unknownKey]) + fresh).takeLast(MAX_UNKNOWN))
        }
    }

    suspend fun removeUnknownLocations(items: Collection<UnknownLocation>) {
        if (items.isEmpty()) return
        context.savedPlacesDataStore.edit { prefs ->
            prefs[unknownKey] = UnknownLocationCodec.encode(UnknownLocationCodec.decode(prefs[unknownKey]) - items.toSet())
        }
    }

    /** Drop the question for this point on all trips; with [forever] later visits do not ask either. */
    suspend fun skipUnknownLocation(location: UnknownLocation, forever: Boolean) {
        context.savedPlacesDataStore.edit { prefs ->
            prefs[unknownKey] = UnknownLocationCodec.encode(
                UnknownLocationCodec.decode(prefs[unknownKey]).filterNot { isSamePoint(it, location.lat, location.lon) },
            )
            if (forever) prefs[ignoredKey] = encodePoints(
                (decodePoints(prefs[ignoredKey].orEmpty()) + PlacePoint(location.lat, location.lon)).takeLast(MAX_IGNORED),
            )
        }
    }

    /** Ask again about every point silenced with "forever". */
    suspend fun forgetIgnoredPoints() {
        context.savedPlacesDataStore.edit { it.remove(ignoredKey) }
    }

    /** Save the point under a new name, or add it to the place that already has this id or name. */
    suspend fun learnPlace(location: UnknownLocation, name: String, placeId: String?) {
        context.savedPlacesDataStore.edit { prefs ->
            val current = repairProdentPair(prefs[placesKey].orEmpty().mapNotNull(SavedPlaceCodec::decode))
            val learned = requireNotNull(normalize(learn(current, location, name, placeId))) { "Vnesi ime lokacije." }
            require(current.size < MAX_PLACES || current.any { it.id == learned.id }) { "Shranjenih je preveč lokacij." }
            prefs[placesKey] = (current.filterNot { it.id == learned.id } + learned).map(SavedPlaceCodec::encode).toSet()
        }
    }

    suspend fun upsert(place: SavedPlace) {
        val normalized = normalize(place) ?: return
        val enriched = if (normalized.hasCoordinates) normalized else resolveCoordinates(normalized)
        context.savedPlacesDataStore.edit { prefs ->
            val current = prefs[placesKey].orEmpty()
                .mapNotNull(SavedPlaceCodec::decode)
                .filterNot { it.id == enriched.id }
                .toMutableList()
            current += enriched
            prefs[placesKey] = current.map(SavedPlaceCodec::encode).toSet()
        }
    }

    suspend fun delete(id: String) {
        context.savedPlacesDataStore.edit { prefs ->
            prefs[placesKey] = prefs[placesKey]
                .orEmpty()
                .mapNotNull(SavedPlaceCodec::decode)
                .filterNot { it.id == id }
                .map(SavedPlaceCodec::encode)
                .toSet()
        }
    }

    suspend fun replaceAll(places: List<SavedPlace>) {
        val normalized = places.mapNotNull(::normalize).distinctBy { it.id }
        context.savedPlacesDataStore.edit { prefs ->
            prefs[placesKey] = normalized.map(SavedPlaceCodec::encode).toSet()
            // The open questions belong to the trips that this restore has just replaced.
            prefs.remove(unknownKey)
        }
    }

    suspend fun resolveMissingCoordinates() {
        val resolved = places.first().filterNot { it.hasCoordinates }.mapNotNull { original ->
            resolveCoordinates(original).takeIf { it.hasCoordinates }?.let { original to it }
        }.toMap()
        if (resolved.isEmpty()) return
        context.savedPlacesDataStore.edit { prefs ->
            // Geocoding may finish after an edit or restore. Never replay a stale list.
            prefs[placesKey] = prefs[placesKey].orEmpty().map { encoded ->
                val place = SavedPlaceCodec.decode(encoded)
                resolved[place]?.let(SavedPlaceCodec::encode) ?: encoded
            }.toSet()
        }
    }

    suspend fun seedDefaultPlacesIfNeeded(force: Boolean = false) {
        context.savedPlacesDataStore.edit { prefs ->
            val old = prefs[placesKey].orEmpty().mapNotNull(SavedPlaceCodec::decode)
            val current = repairProdentPair(old)
            if (old != current) prefs[placesKey] = current.map(SavedPlaceCodec::encode).toSet()
            if (!force && prefs[defaultsSeededKey] == true) return@edit
            if (!current.hasProdent() && current.size < MAX_PLACES) {
                prefs[placesKey] = prefs[placesKey].orEmpty() + SavedPlaceCodec.encode(defaultProdent)
            }
            prefs[defaultsSeededKey] = true
        }
    }

    suspend fun nearestPlace(lat: Double, lon: Double): SavedPlaceMatch? {
        if (!validLat(lat) || !validLon(lon)) return null
        return nearestPlace(places.first(), lat, lon)
    }

    suspend fun displayNameFor(lat: Double, lon: Double): String? = nearestPlace(lat, lon)?.place?.name

    private suspend fun resolveCoordinates(place: SavedPlace): SavedPlace = withContext(Dispatchers.IO) {
        runCatching {
            @Suppress("DEPRECATION")
            Geocoder(context, Locale.getDefault())
                .getFromLocationName(place.address, 1)
                ?.firstOrNull()
                ?.let { result ->
                    if (validLat(result.latitude) && validLon(result.longitude)) {
                        place.copy(lat = result.latitude, lon = result.longitude)
                    } else place
                }
        }.getOrNull() ?: place
    }

    private fun normalize(place: SavedPlace): SavedPlace? {
        val normalized = place.copy(
            id = place.id.trim(),
            name = place.name.trim().take(60),
            address = place.address.trim().take(160),
            defaultPurpose = place.defaultPurpose.trim().take(80),
            lat = place.lat?.takeIf(::validLat),
            lon = place.lon?.takeIf(::validLon),
            matchRadiusMeters = place.matchRadiusMeters.coerceIn(100, 1500),
            extraPoints = place.extraPoints.filter { validLat(it.lat) && validLon(it.lon) }.takeLast(MAX_EXTRA_POINTS),
        )
        return normalized.takeIf { it.id.isNotBlank() && it.name.isNotBlank() && it.address.isNotBlank() }
    }

    companion object {
        private const val EARTH_RADIUS_METERS = 6_371_000.0
        private const val NEW_PLACE_RADIUS_METERS = 150
        private const val MAX_UNKNOWN = 60
        private const val MAX_IGNORED = 200
        const val MAX_EXTRA_POINTS = 20

        private fun isSamePoint(location: UnknownLocation, lat: Double, lon: Double) =
            distanceMeters(location.lat, location.lon, lat, lon) <= NEW_PLACE_RADIUS_METERS

        internal fun learn(places: List<SavedPlace>, location: UnknownLocation, name: String, placeId: String?): SavedPlace {
            val known = places.firstOrNull { it.id == placeId } ?: places.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
            val distance = known?.distanceTo(location.lat, location.lon)
            return when {
                known == null -> SavedPlace(name = name, address = location.label, lat = location.lat, lon = location.lon,
                    matchRadiusMeters = NEW_PLACE_RADIUS_METERS)
                distance == null -> known.copy(lat = location.lat, lon = location.lon)
                distance <= known.matchRadiusMeters -> known
                else -> known.copy(extraPoints = (known.extraPoints + PlacePoint(location.lat, location.lon)).takeLast(MAX_EXTRA_POINTS))
            }
        }

        internal fun encodePoints(points: List<PlacePoint>) = points.joinToString(";") { "${it.lat},${it.lon}" }

        internal fun decodePoints(value: String): List<PlacePoint> = value.split(';').mapNotNull { item ->
            val parts = item.split(',').mapNotNull(String::toDoubleOrNull)
            if (parts.size == 2 && validLat(parts[0]) && validLon(parts[1])) PlacePoint(parts[0], parts[1]) else null
        }

        fun nearestPlace(places: List<SavedPlace>, lat: Double, lon: Double): SavedPlaceMatch? {
            if (!validLat(lat) || !validLon(lon)) return null
            return places.asSequence()
                .mapNotNull { place -> place.distanceTo(lat, lon)?.let { SavedPlaceMatch(place, it) } }
                .filter { it.distanceMeters <= it.place.matchRadiusMeters }
                .minByOrNull { it.distanceMeters }
        }

        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val rLat1 = Math.toRadians(lat1)
            val rLat2 = Math.toRadians(lat2)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(rLat1) * cos(rLat2) * sin(dLon / 2) * sin(dLon / 2)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return EARTH_RADIUS_METERS * c
        }

        private fun validLat(value: Double): Boolean = value.isFinite() && value in -90.0..90.0
        private fun validLon(value: Double): Boolean = value.isFinite() && value in -180.0..180.0
    }
}

object SavedPlaceCodec {
    fun encode(place: SavedPlace): String = listOfNotNull(
        place.id,
        place.name,
        place.address,
        place.defaultPurpose,
        place.lat?.toString().orEmpty(),
        place.lon?.toString().orEmpty(),
        place.matchRadiusMeters.toString(),
        place.extraPoints.takeIf { it.isNotEmpty() }?.let { SavedPlaceRepository.encodePoints(it) },
    ).joinToString("|") { encodeField(it) }

    fun decode(value: String): SavedPlace? = runCatching {
        val fields = value.split('|')
        if (fields.size != 4 && fields.size != 7 && fields.size != 8) return null
        SavedPlace(
            id = decodeField(fields[0]),
            name = decodeField(fields[1]),
            address = decodeField(fields[2]),
            defaultPurpose = decodeField(fields[3]),
            lat = fields.getOrNull(4)?.let(::decodeField)?.toDoubleOrNull(),
            lon = fields.getOrNull(5)?.let(::decodeField)?.toDoubleOrNull(),
            matchRadiusMeters = fields.getOrNull(6)?.let(::decodeField)?.toIntOrNull()?.coerceIn(100, 1500) ?: 250,
            extraPoints = fields.getOrNull(7)?.let(::decodeField)?.let { SavedPlaceRepository.decodePoints(it) }.orEmpty(),
        ).takeIf { it.id.isNotBlank() && it.name.isNotBlank() && it.address.isNotBlank() }
    }.getOrNull()

    private fun encodeField(value: String): String {
        if (value.isEmpty()) return "e"
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(value.toByteArray(StandardCharsets.UTF_8))
        return "b$encoded"
    }

    private fun decodeField(value: String): String = when {
        value == "e" -> ""
        value.startsWith("b") -> String(
            Base64.getUrlDecoder().decode(value.drop(1)),
            StandardCharsets.UTF_8,
        )
        else -> error("Invalid saved-place field")
    }
}
