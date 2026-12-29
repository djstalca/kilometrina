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
        } ?: "Lokacija ni na voljo"
        val startAddress = when (active.gpsQuality) {
            GpsQuality.WAITING -> "Lokacija ni na voljo"
            GpsQuality.RESOLVING -> smartLocationLabel(active.startLat, active.startLon)
            else -> active.startAddress
        }
        // A clock correction during the trip must not create a record that backups reject.
        val endTime = System.currentTimeMillis().coerceAtLeast(active.startTime)
        val genericPurpose = active.purpose.trim().equals("Službena pot", ignoreCase = true)
        val savedPlacePurpose = matchedPlace?.defaultPurpose?.takeIf { it.isNotBlank() && genericPurpose }
        val settings = settingsRepository.settings.first()
        val calendarSuggestion = if (settings.calendarIntegrationEnabled && genericPurpose && savedPlacePurpose == null) {
            calendarSuggestionRepository.findBestSuggestion(active.startTime, endTime)
        } else {
            null
        }
        val smartPurpose = savedPlacePurpose ?: calendarSuggestion?.title ?: active.purpose
        val points = dao.getPointsForTrip(active.id)
        val automaticStops = automaticStopLabels(points, startAddress, endAddress)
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

    private suspend fun automaticStopLabels(
        points: List<LocationPointEntity>,
        startAddress: String,
        endAddress: String,
    ): List<String> {
        val candidates = AutomaticRouteDetector.detect(points)
        if (candidates.isEmpty()) return emptyList()

        val normalizedEndpoints = setOf(startAddress.trim().lowercase(), endAddress.trim().lowercase())
        val labels = mutableListOf<String>()
        for (candidate in candidates) {
            val label = savedPlaceRepository.displayNameFor(candidate.lat, candidate.lon)
                ?: reverseGeocodeStop(candidate.lat, candidate.lon)
                ?: continue
            val clean = label.trim().take(TripRouteCodec.MAX_ADDRESS_LENGTH)
            if (clean.isBlank() || clean.lowercase() in normalizedEndpoints) continue
            if (labels.lastOrNull()?.equals(clean, ignoreCase = true) == true) continue
            labels += clean
        }
        return labels.take(TripRouteCodec.MAX_STOPS)
    }

    private suspend fun reverseGeocodeStop(lat: Double, lon: Double): String? = resolveLocationLabel(lat, lon)

    private suspend fun resolveLocationLabel(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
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
