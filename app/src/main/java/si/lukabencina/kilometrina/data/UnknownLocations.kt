package si.lukabencina.kilometrina.data

import org.json.JSONArray
import org.json.JSONObject

enum class TripPoint { START, STOP, END }

/** A visited point outside all saved places. It waits until the user names or skips it. */
data class UnknownLocation(
    val tripId: Long,
    val point: TripPoint,
    /** Text written into the trip when the point was recorded. */
    val label: String,
    val lat: Double,
    val lon: Double,
    val time: Long,
    /** Position among the trip's stops; not used for the start and end. */
    val stopIndex: Int = 0,
)

/** Put the place's name where the trip still has the original text; text changed by hand stays. */
internal fun TripEntity.withPlace(location: UnknownLocation, place: SavedPlace): TripEntity = when (location.point) {
    TripPoint.START -> if (startAddress == location.label) copy(startAddress = place.name) else this
    TripPoint.END -> if (endAddress != location.label) this else copy(
        endAddress = place.name,
        purpose = if (hasGenericPurpose() && place.defaultPurpose.isNotBlank()) place.defaultPurpose else purpose,
    )
    TripPoint.STOP -> {
        val stops = routeStops()
        val index = location.stopIndex.takeIf { stops.getOrNull(it) == location.label }
            ?: stops.indices.singleOrNull { stops[it] == location.label }
        if (index == null) this else {
            val before = stops.getOrNull(index - 1) ?: startAddress
            val after = stops.getOrNull(index + 1) ?: endAddress
            // The same place twice in a row is one visit, as in automatic stop detection.
            val repeated = place.name.equals(before, true) || place.name.equals(after, true)
            copy(routeStopsJson = TripRouteCodec.encode(
                if (repeated) stops.filterIndexed { i, _ -> i != index }
                else stops.mapIndexed { i, stop -> if (i == index) place.name else stop },
            ))
        }
    }
}

/** The name the user has already typed into the trip for this point, if any. */
internal fun TripEntity.correctedName(location: UnknownLocation): String? = when (location.point) {
    TripPoint.START -> startAddress
    TripPoint.END -> endAddress
    TripPoint.STOP -> routeStops().takeIf { location.label !in it }?.getOrNull(location.stopIndex)
}?.trim()?.takeIf { it.isNotBlank() && it != location.label && it != NO_LOCATION }

internal fun TripEntity.hasGenericPurpose() = purpose.trim().equals("Službena pot", ignoreCase = true)

internal const val NO_LOCATION = "Lokacija ni na voljo"

internal object UnknownLocationCodec {
    fun encode(values: List<UnknownLocation>): String = JSONArray().apply {
        values.forEach {
            put(JSONObject().put("tripId", it.tripId).put("point", it.point.name).put("label", it.label)
                .put("lat", it.lat).put("lon", it.lon).put("time", it.time).put("stopIndex", it.stopIndex))
        }
    }.toString()

    /** A damaged record only loses its question, never a trip. */
    fun decode(raw: String?): List<UnknownLocation> {
        val array = runCatching { JSONArray(raw.orEmpty().ifBlank { "[]" }) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            runCatching {
                val item = array.getJSONObject(index)
                UnknownLocation(item.getLong("tripId"), TripPoint.valueOf(item.getString("point")), item.getString("label"),
                    item.getDouble("lat"), item.getDouble("lon"), item.getLong("time"), item.getInt("stopIndex"))
            }.getOrNull()
        }
    }
}
