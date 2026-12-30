package si.lukabencina.kilometrina.data

import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import si.lukabencina.kilometrina.location.SegmentRejectionReason
import si.lukabencina.kilometrina.location.SegmentEvaluation
import si.lukabencina.kilometrina.location.TrackingMath
import java.io.IOException
import java.util.Locale

data class LocationAppendResult(
    val addedMeters: Double,
    val evaluation: SegmentEvaluation? = null,
    val firstFix: Boolean = false,
    val resolveDeparture: Boolean = false,
)

class TripRepository(
    private val context: Context,
    private val dao: TripDao,
    private val savedPlaceRepository: SavedPlaceRepository,
    private val settingsRepository: SettingsRepository,
    private val calendarSuggestionRepository: CalendarSuggestionRepository,
    private val restoring: () -> Boolean = { false },
    /** Replaces the phone's address service in tests. */
    private val addressLookup: (suspend (Double, Double) -> String?)? = null,
) {
    val trips: Flow<List<TripEntity>> = dao.observeTrips()
    val activeTrip: Flow<TripEntity?> = dao.observeActiveTrip()
    val attachments: Flow<List<AttachmentSummary>> = dao.observeAttachments()
    val expenses: Flow<List<ExpenseEntity>> = dao.observeExpenses()
    suspend fun getExportSnapshot(): ReportExportSnapshot = dao.getExportSnapshot()
    suspend fun saveExpense(expense: ExpenseEntity) = dao.saveExpense(expense)
    suspend fun deleteExpense(id: String) = dao.deleteExpense(id)
    suspend fun addExpenseReceipt(id: String, tripId: Long, name: String, mime: String, bytes: ByteArray) {
        require(bytes.isNotEmpty() && bytes.size <= 10 * 1024 * 1024) { "Račun je prazen ali večji od 10 MB." }
        require(mime == "application/pdf" || mime.startsWith("image/")) { "Podprte so slike in PDF dokumenti." }
        dao.attachExpenseReceipt(id, AttachmentEntity(tripId = tripId, displayName = name.trim().ifBlank { "Račun" }.take(180),
            mimeType = mime.take(120), data = bytes))
    }

    suspend fun getActiveTrip(): TripEntity? = dao.getActiveTrip()
    suspend fun getRoutePoints(tripId: Long): List<LocationPointEntity> = dao.getPointsForTrip(tripId)
    suspend fun getAttachments(tripId: Long): List<AttachmentSummary> = dao.getAttachmentsForTrip(tripId)

    suspend fun copyAttachment(attachment: AttachmentSummary, output: java.io.OutputStream) = dao.copyAttachment(attachment, output)

    suspend fun addAttachment(tripId: Long, displayName: String, mimeType: String, data: ByteArray): Long {
        require(data.isNotEmpty()) { "Priloga je prazna." }
        require(data.size <= 10 * 1024 * 1024) { "Priloga je večja od 10 MB." }
        val cleanMime = mimeType.trim().ifBlank { "application/octet-stream" }.take(120)
        require(cleanMime == "application/pdf" || cleanMime.startsWith("image/")) { "Podprte so slike in PDF dokumenti." }
        return dao.insertAttachment(
            AttachmentEntity(
                tripId = tripId,
                displayName = displayName.trim().ifBlank { "Priloga" }.take(180),
                mimeType = cleanMime,
                data = data,
            ),
        )
    }

    suspend fun deleteAttachment(id: Long) = dao.deleteAttachment(id)

    suspend fun startTrip(
        location: Location?,
        purpose: String,
        description: String,
        ratePerKm: Double,
        vehicle: Vehicle?,
        tripKind: String = TripKinds.BUSINESS,
    ): Long {
        require(TripRules.isValidRate(ratePerKm)) { "Neveljavna postavka kilometrine." }
        check(!restoring()) { "Počakaj na konec obnovitve." }
        val startedAt = System.currentTimeMillis()
        val address = location?.let { smartLocationLabel(it.latitude, it.longitude) }
        check(!restoring()) { "Počakaj na konec obnovitve." }
        return dao.startWithPoint(
            TripEntity(
                startTime = startedAt,
                // The non-null start fields use the same empty coordinates as manual trips.
                // No point is stored or distance measured until a real fix is accepted.
                startLat = location?.latitude ?: 0.0,
                startLon = location?.longitude ?: 0.0,
                startAddress = address.orEmpty(),
                gpsQuality = if (location == null) GpsQuality.WAITING else GpsQuality.UNKNOWN,
                purpose = purpose.trim().ifBlank { "Službena pot" }.take(200),
                description = description.trim().take(500),
                ratePerKm = ratePerKm,
                vehicleId = vehicle?.id.orEmpty(),
                vehicleName = vehicle?.name.orEmpty(),
                registrationPlate = vehicle?.registrationPlate.orEmpty(),
                tripKind = normalizeTripKind(tripKind),
            ),
            location?.let {
                LocationPointEntity(tripId = 0, timestamp = it.time.takeIf { time -> time > 0 } ?: startedAt,
                    lat = it.latitude, lon = it.longitude, accuracyMeters = it.accuracy, segmentMeters = 0.0)
            },
        )
    }

    suspend fun addManualTrip(trip: TripEntity): Long {
        val endTime = requireNotNull(trip.endTime) { "Ročna vožnja mora imeti čas prihoda." }
        require(endTime > trip.startTime) { "Čas prihoda mora biti po času odhoda." }
        TripRules.requireValidTripNumbers(trip)

        return dao.insertManualWithExpenses(
            trip.copy(
                id = 0,
                startLat = 0.0,
                startLon = 0.0,
                endLat = null,
                endLon = null,
                startAddress = trip.startAddress.trim().ifBlank { "Lokacija ni na voljo" },
                endAddress = trip.endAddress?.trim()?.ifBlank { "Lokacija ni na voljo" },
                purpose = trip.purpose.trim().ifBlank { "Službena pot" }.take(200),
                description = trip.description.trim().take(500),
                routeStopsJson = TripRouteCodec.normalize(trip.routeStopsJson),
                routeDetectionVersion = 1,
                routeReviewPending = false,
                distanceMeters = trip.distanceMeters.coerceAtLeast(0.0),
                ratePerKm = trip.ratePerKm.coerceAtLeast(0.0),
                tollsCents = trip.tollsCents.coerceAtLeast(0),
                parkingCents = trip.parkingCents.coerceAtLeast(0),
                vehicleName = trip.vehicleName.trim().take(100),
                registrationPlate = trip.registrationPlate.trim().uppercase().take(24),
                tripKind = normalizeTripKind(trip.tripKind),
            ),
        )
    }

    suspend fun appendLocation(tripId: Long, location: Location): LocationAppendResult {
        fun reject(reason: SegmentRejectionReason) = LocationAppendResult(0.0, SegmentEvaluation(false, reason))
        val timestamp = location.time.takeIf { it > 0 } ?: System.currentTimeMillis()
        val fixAgeSec = if (location.elapsedRealtimeNanos > 0L) {
            (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos).coerceAtLeast(0L) / 1_000_000_000.0
        } else 0.0
        if (!location.hasAccuracy() || !location.accuracy.isFinite() || location.accuracy < 0f ||
            location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) {
            return reject(SegmentRejectionReason.InvalidMeasurement)
        }
        val last = dao.getLastPoint(tripId)
        if (last == null) {
            val trip = dao.getActiveTrip()?.takeIf { it.id == tripId }
                ?: return reject(SegmentRejectionReason.InvalidMeasurement)
            if (timestamp < trip.startTime || fixAgeSec > 30.0) return reject(SegmentRejectionReason.StaleFix)
            if (location.accuracy > 50f) return reject(SegmentRejectionReason.LowAccuracy)
            val point = LocationPointEntity(tripId = tripId, timestamp = timestamp, lat = location.latitude,
                lon = location.longitude, accuracyMeters = location.accuracy, segmentMeters = 0.0)
            if (trip.gpsQuality != GpsQuality.WAITING) {
                // Older interrupted trips may already have a departure label.
                dao.insertPoint(point)
                return LocationAppendResult(0.0, firstFix = true)
            }
            val saved = savedPlaceRepository.displayNameFor(point.lat, point.lon)
            val label = saved ?: String.format(Locale.US, "%.5f, %.5f", point.lat, point.lon)
            if (!dao.recordDeparture(point, label, saved == null)) return reject(SegmentRejectionReason.StaleFix)
            return LocationAppendResult(0.0, firstFix = true, resolveDeparture = saved == null)
        }
        if (timestamp <= last.timestamp) return reject(SegmentRejectionReason.StaleFix)
        val results = FloatArray(1)
        Location.distanceBetween(last.lat, last.lon, location.latitude, location.longitude, results)
        val segment = results[0].toDouble()
        val elapsedSec = (timestamp - last.timestamp) / 1000.0
        val evaluation = TrackingMath.evaluateSegment(
            distanceMeters = segment,
            elapsedSeconds = elapsedSec,
            accuracyMeters = location.accuracy,
            previousAccuracyMeters = last.accuracyMeters,
            fixAgeSeconds = fixAgeSec,
        )
        if (!evaluation.accepted) {
            return LocationAppendResult(addedMeters = 0.0, evaluation = evaluation)
        }

        dao.appendPointAndDistance(
            LocationPointEntity(
                tripId = tripId,
                timestamp = timestamp,
                lat = location.latitude,
                lon = location.longitude,
                accuracyMeters = location.accuracy,
                segmentMeters = segment,
            ),
        )
        return LocationAppendResult(addedMeters = segment, evaluation = evaluation)
    }

    suspend fun resolveDepartureLabel(tripId: Long, lat: Double, lon: Double) {
        dao.setDepartureLabel(tripId, lat, lon, smartLocationLabel(lat, lon))
    }

    suspend fun finishTrip(location: Location?) {
        val active = dao.getActiveTrip() ?: return
        val finalLocation = location ?: dao.getLastPoint(active.id)?.let { point ->
            Location("stored").apply {
                latitude = point.lat
                longitude = point.lon
            }
        }

        val matchedPlace = finalLocation?.let {
            savedPlaceRepository.nearestPlace(it.latitude, it.longitude)?.place
        }
        val endAddress = finalLocation?.let {
            matchedPlace?.name ?: reverseGeocode(it.latitude, it.longitude)
        } ?: NO_LOCATION
        val startAddress = when (active.gpsQuality) {
            GpsQuality.WAITING -> NO_LOCATION
            GpsQuality.RESOLVING -> smartLocationLabel(active.startLat, active.startLon)
            else -> active.startAddress
        }
        // A clock correction during the trip must not create a record that backups reject.
        val endTime = System.currentTimeMillis().coerceAtLeast(active.startTime)
        val genericPurpose = active.hasGenericPurpose()
        val savedPlacePurpose = matchedPlace?.defaultPurpose?.takeIf { it.isNotBlank() && genericPurpose }
        val settings = settingsRepository.settings.first()
        val calendarSuggestion = if (settings.calendarIntegrationEnabled && genericPurpose && savedPlacePurpose == null) {
            calendarSuggestionRepository.findBestSuggestion(active.startTime, endTime)
        } else {
            null
        }
        val smartPurpose = savedPlacePurpose ?: calendarSuggestion?.title ?: active.purpose
        val points = dao.getPointsForTrip(active.id)
        val detectedStops = detectStops(points, startAddress, endAddress)
        val automaticStops = detectedStops.map { it.label }
        val gpsAssessment = when {
            points.isEmpty() && active.gpsQuality == GpsQuality.WAITING ->
                GpsAssessment(GpsQuality.POOR, "Brez signala GPS. Ročno dopolni relacijo in razdaljo.")
            else -> assessGps(points)
        }

        dao.completeTrip(
            active.copy(
                endTime = endTime,
                startAddress = startAddress,
                endLat = finalLocation?.latitude,
                endLon = finalLocation?.longitude,
                endAddress = endAddress,
                purpose = smartPurpose,
                routeStopsJson = TripRouteCodec.encode(automaticStops),
                routeDetectionVersion = 1,
                routeReviewPending = automaticStops.isNotEmpty(),
                gpsQuality = gpsAssessment.quality,
                gpsWarning = gpsAssessment.warning,
                calendarEventId = calendarSuggestion?.eventId,
                calendarTitle = calendarSuggestion?.title.orEmpty(),
            ),
        )
        if (active.tripKind == TripKinds.PRIVATE) return
        val unknown = buildList {
            val hasStart = active.gpsQuality != GpsQuality.WAITING && (active.startLat != 0.0 || active.startLon != 0.0)
            if (hasStart && savedPlaceRepository.nearestPlace(active.startLat, active.startLon) == null) {
                add(UnknownLocation(active.id, TripPoint.START, startAddress, active.startLat, active.startLon, active.startTime))
            }
            detectedStops.forEachIndexed { index, stop ->
                if (!stop.known) add(UnknownLocation(active.id, TripPoint.STOP, stop.label, stop.candidate.lat, stop.candidate.lon,
                    stop.candidate.timestamp, index))
            }
            if (finalLocation != null && matchedPlace == null) {
                add(UnknownLocation(active.id, TripPoint.END, endAddress, finalLocation.latitude, finalLocation.longitude, endTime))
            }
        }
        // The trip is already saved. A full disk may lose the questions, but must not keep tracking alive.
        try {
            savedPlaceRepository.addUnknownLocations(unknown)
        } catch (_: IOException) {
        }
    }

    /** Remember a visited point as a place and write its name into the trips that stopped there. */
    suspend fun nameLocation(location: UnknownLocation, name: String, placeId: String?) {
        check(!restoring()) { "Počakaj na konec obnovitve." }
        savedPlaceRepository.learnPlace(location, name, placeId)
        applySavedPlaces()
    }

    /** Answer the open questions that a saved place now covers. */
    suspend fun applySavedPlaces() {
        if (restoring()) return
        val answered = savedPlaceRepository.unknownLocations.first().filter { location ->
            val place = savedPlaceRepository.nearestPlace(location.lat, location.lon)?.place
            if (place != null) dao.namePoint(location, place)
            place != null || dao.getTrip(location.tripId) == null
        }
        savedPlaceRepository.removeUnknownLocations(answered)
    }

    suspend fun updateCompletedTrip(trip: TripEntity) {
        val endTime = trip.endTime ?: return
        if (endTime <= trip.startTime) return
        TripRules.requireValidTripNumbers(trip)
        dao.updateCompletedDetails(
            trip.copy(
                startAddress = trip.startAddress.trim().ifBlank { "Lokacija ni na voljo" },
                endAddress = trip.endAddress?.trim()?.ifBlank { "Lokacija ni na voljo" },
                purpose = trip.purpose.trim().ifBlank { "Službena pot" }.take(200),
                description = trip.description.trim().take(500),
                routeStopsJson = TripRouteCodec.normalize(trip.routeStopsJson),
                routeDetectionVersion = 1,
                routeReviewPending = false,
                distanceMeters = trip.distanceMeters.coerceAtLeast(0.0),
                ratePerKm = trip.ratePerKm.coerceAtLeast(0.0),
                tollsCents = trip.tollsCents.coerceAtLeast(0),
                parkingCents = trip.parkingCents.coerceAtLeast(0),
                vehicleName = trip.vehicleName.trim().take(100),
                registrationPlate = trip.registrationPlate.trim().uppercase().take(24),
                tripKind = normalizeTripKind(trip.tripKind),
            ),
        )
    }

    suspend fun confirmRouteReview(id: Long) = dao.confirmRouteReview(id)

    suspend fun deleteTrip(id: Long) = dao.deleteTrip(id)

    private data class GpsAssessment(val quality: String, val warning: String)

    private fun assessGps(points: List<LocationPointEntity>): GpsAssessment {
        if (points.size < 2) return GpsAssessment(GpsQuality.POOR, "GPS trasa nima dovolj točk.")
        val sorted = points.sortedBy { it.timestamp }
        val averageAccuracy = sorted.map { it.accuracyMeters.toDouble() }.average()
        val maxMovingGapSeconds = sorted.zipWithNext()
            .filter { (a, b) ->
                SavedPlaceRepository.distanceMeters(a.lat, a.lon, b.lat, b.lon) > 250.0
            }
            .maxOfOrNull { (a, b) -> ((b.timestamp - a.timestamp).coerceAtLeast(0L) / 1000L) }
            ?: 0L
        return when {
            maxMovingGapSeconds > 120L || averageAccuracy > 35.0 ->
                GpsAssessment(GpsQuality.POOR, "Preveri traso: zaznan je daljši GPS izpad ali slabša natančnost.")
            maxMovingGapSeconds > 45L || averageAccuracy > 20.0 ->
                GpsAssessment(GpsQuality.FAIR, "GPS zapis je uporaben, vendar ni povsem enakomeren.")
            else -> GpsAssessment(GpsQuality.GOOD, "")
        }
    }

    private data class DetectedStop(val label: String, val candidate: AutomaticRouteDetector.Candidate, val known: Boolean)

    private suspend fun detectStops(
        points: List<LocationPointEntity>,
        startAddress: String,
        endAddress: String,
    ): List<DetectedStop> {
        val candidates = AutomaticRouteDetector.detect(points)
        if (candidates.isEmpty()) return emptyList()

        val normalizedEndpoints = setOf(startAddress.trim().lowercase(), endAddress.trim().lowercase())
        val stops = mutableListOf<DetectedStop>()
        for (candidate in candidates) {
            val saved = savedPlaceRepository.displayNameFor(candidate.lat, candidate.lon)
            val label = saved ?: reverseGeocodeStop(candidate.lat, candidate.lon) ?: continue
            // The same cleaning as in the stored trip, so the text can be found again when the stop gets a name.
            val clean = TripRouteCodec.sanitize(listOf(label)).firstOrNull() ?: continue
            if (clean.lowercase() in normalizedEndpoints) continue
            if (stops.lastOrNull()?.label.equals(clean, ignoreCase = true)) continue
            stops += DetectedStop(clean, candidate, saved != null)
        }
        return stops.take(TripRouteCodec.MAX_STOPS)
    }

    private suspend fun reverseGeocodeStop(lat: Double, lon: Double): String? = resolveLocationLabel(lat, lon)

    private suspend fun resolveLocationLabel(lat: Double, lon: Double): String? = if (addressLookup != null) addressLookup(lat, lon) else withContext(Dispatchers.IO) {
        runCatching {
            @Suppress("DEPRECATION")
            Geocoder(context, Locale.forLanguageTag("sl-SI")).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { address ->
                preciseLocationLabel(address.thoroughfare, address.subThoroughfare, address.locality,
                    address.subLocality, address.getAddressLine(0), address.countryCode, address.countryName)
            }
        }.getOrNull()
    }

    private fun normalizeTripKind(value: String): String =
        if (value == TripKinds.PRIVATE) TripKinds.PRIVATE else TripKinds.BUSINESS

    private suspend fun smartLocationLabel(lat: Double, lon: Double): String =
        savedPlaceRepository.displayNameFor(lat, lon) ?: reverseGeocode(lat, lon)

    private suspend fun reverseGeocode(lat: Double, lon: Double): String =
        resolveLocationLabel(lat, lon) ?: String.format(Locale.US, "%.5f, %.5f", lat, lon)
}
