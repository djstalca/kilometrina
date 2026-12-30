package si.lukabencina.kilometrina.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

private const val BACKUP_FORMAT = "kilometrina-backup"
private const val BACKUP_SCHEMA_VERSION = 7
private const val MIN_SUPPORTED_SCHEMA_VERSION = 1
internal const val MAX_TRIPS = 50_000
internal const val MAX_POINTS = 750_000
internal const val MAX_PLACES = 2_000
internal const val MAX_VEHICLES = 100
internal const val MAX_ATTACHMENTS = 5_000
internal const val MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024

data class BackupData(
    val generatedAt: Long,
    val settings: AppSettings,
    val savedPlaces: List<SavedPlace>,
    val vehicles: VehicleState = VehicleState(),
    val trips: List<TripEntity>,
    val points: List<LocationPointEntity>,
    val attachments: List<AttachmentEntity> = emptyList(),
    val expenses: List<ExpenseEntity> = ExpenseRules.legacy(trips),
)

object BackupCodec {
    fun encode(data: BackupData): String = toJson(data).toString(2)

    internal fun toJson(data: BackupData): JSONObject = JSONObject()
            .put("format", BACKUP_FORMAT)
            .put("schemaVersion", BACKUP_SCHEMA_VERSION)
            .put("generatedAt", data.generatedAt)
            .put("settings", settingsToJson(data.settings))
            .put("savedPlaces", JSONArray().apply { data.savedPlaces.forEach { put(placeToJson(it)) } })
            .put("vehicles", vehicleStateToJson(data.vehicles))
            .put("trips", JSONArray().apply { data.trips.forEach { put(tripToJson(it)) } })
            .put("points", JSONArray().apply { data.points.forEach { put(pointToJson(it)) } })
            .put("attachments", JSONArray().apply { data.attachments.forEach { put(attachmentToJson(it)) } })
            .put("expenses", JSONArray().apply { data.expenses.forEach { put(expenseToJson(it)) } })

    fun decode(raw: String): BackupData = decode(JSONObject(raw))

    internal fun decode(root: JSONObject): BackupData {
        require(root.optString("format") == BACKUP_FORMAT) { "Datoteka ni varnostna kopija aplikacije Kilometrina." }
        val schema = root.optInt("schemaVersion", -1)
        require(schema in MIN_SUPPORTED_SCHEMA_VERSION..BACKUP_SCHEMA_VERSION) { "Ta verzija varnostne kopije ni podprta." }

        val tripsArray = root.getJSONArray("trips")
        val pointsArray = root.getJSONArray("points")
        val placesArray = root.getJSONArray("savedPlaces")
        val attachmentsArray = if (schema >= 3) root.optionalArray("attachments") else JSONArray()
        require(tripsArray.length() <= MAX_TRIPS) { "Varnostna kopija vsebuje preveč voženj." }
        require(pointsArray.length() <= MAX_POINTS) { "Varnostna kopija vsebuje preveč GPS točk." }
        require(placesArray.length() <= MAX_PLACES) { "Varnostna kopija vsebuje preveč priljubljenih lokacij." }
        require(attachmentsArray.length() <= MAX_ATTACHMENTS) { "Varnostna kopija vsebuje preveč prilog." }

        val settings = settingsFromJson(root.getJSONObject("settings"))
        val vehicles = if (schema >= 2 && root.has("vehicles")) {
            vehicleStateFromJson(root.getJSONObject("vehicles"))
        } else {
            legacyVehicleState(settings)
        }
        require(vehicles.vehicles.size <= MAX_VEHICLES) { "Varnostna kopija vsebuje preveč vozil." }

        val fallbackVehicle = vehicles.defaultVehicle
        val trips = List(tripsArray.length()) { tripFromJson(tripsArray.getJSONObject(it)) }
            .map { trip ->
                if (schema < 2 && trip.vehicleName.isBlank() && fallbackVehicle != null) {
                    trip.copy(
                        vehicleId = fallbackVehicle.id,
                        vehicleName = fallbackVehicle.name,
                        registrationPlate = fallbackVehicle.registrationPlate,
                    )
                } else trip
            }
        val points = List(pointsArray.length()) { pointFromJson(pointsArray.getJSONObject(it)) }
        val places = repairProdentPair(List(placesArray.length()) { placeFromJson(placesArray.getJSONObject(it)) })
        val attachments = List(attachmentsArray.length()) { attachmentFromJson(attachmentsArray.getJSONObject(it)) }
        val expenses = if (schema >= 7) {
            val array = root.getJSONArray("expenses")
            require(array.length() <= 100_000) { "Preveč stroškov v varnostni kopiji." }
            List(array.length()) { expenseFromJson(array.getJSONObject(it)) }
        } else ExpenseRules.legacy(trips)

        return BackupData(
            generatedAt = root.optLong("generatedAt", 0L),
            settings = settings,
            savedPlaces = places,
            vehicles = vehicles,
            trips = trips,
            points = points,
            attachments = attachments,
            expenses = expenses,
        ).also(::validateData)
    }

    internal fun validateData(data: BackupData) = with(data) {
        require(trips.size <= MAX_TRIPS && points.size <= MAX_POINTS && savedPlaces.size <= MAX_PLACES &&
            vehicles.vehicles.size <= MAX_VEHICLES && attachments.size <= MAX_ATTACHMENTS && expenses.size <= 100_000) {
            "Preveč zapisov za varnostno kopijo."
        }
        validate(settings, trips, points, savedPlaces, vehicles, attachments)
        validateExpenses(trips, attachments, expenses)
    }

    private fun expenseToJson(value: ExpenseEntity) = JSONObject()
        .put("id", value.id).put("tripId", value.tripId).put("kind", value.kind)
        .put("amountCents", value.amountCents).put("note", value.note).put("createdAt", value.createdAt)
        .put("attachmentId", value.attachmentId ?: JSONObject.NULL)

    private fun expenseFromJson(obj: JSONObject): ExpenseEntity {
        val amount = java.math.BigDecimal(obj.get("amountCents").toString()).longValueExact()
        require(amount in 1..Int.MAX_VALUE.toLong()) { "Neveljaven znesek stroška." }
        return ExpenseEntity(obj.getString("id"), obj.getLong("tripId"), obj.getString("kind"), amount.toInt(),
            obj.getString("note"), obj.getLong("createdAt"), if (obj.isNull("attachmentId")) null else obj.getLong("attachmentId"))
    }

    private fun validateExpenses(trips: List<TripEntity>, attachments: List<AttachmentEntity>, expenses: List<ExpenseEntity>) {
        require(expenses.map { it.id }.toSet().size == expenses.size) { "Podvojeni stroški." }
        val tripsById = trips.associateBy { it.id }
        val files = attachments.associateBy { it.id }
        val linked = expenses.mapNotNull { it.attachmentId }
        require(linked.toSet().size == linked.size) { "Račun je povezan z več stroški." }
        expenses.forEach {
            ExpenseRules.validate(it)
            require(it.tripId in tripsById) { "Strošek nima pripadajoče vožnje." }
            require(it.attachmentId == null || files[it.attachmentId]?.tripId == it.tripId) { "Neveljavna povezava računa in stroška." }
        }
        val byTrip = expenses.groupBy { it.tripId }
        trips.forEach { trip ->
            val entries = byTrip[trip.id].orEmpty()
            require(entries.filter { it.kind == ExpenseKinds.PARKING }.sumOf { it.amountCents.toLong() } == trip.parkingCents.toLong() &&
                entries.filter { it.kind == ExpenseKinds.TOLL }.sumOf { it.amountCents.toLong() } == trip.tollsCents.toLong()) { "Seštevek stroškov se ne ujema z vožnjo." }
        }
    }

    private fun validate(
        settings: AppSettings,
        trips: List<TripEntity>,
        points: List<LocationPointEntity>,
        places: List<SavedPlace>,
        vehicles: VehicleState,
        attachments: List<AttachmentEntity>,
    ) {
        require(settings.ratePerKm.isFinite() && settings.ratePerKm in 0.0..10.0) { "Neveljavna postavka v backupu." }
        val vehicleIds = vehicles.vehicles.map { it.id }
        require(vehicleIds.all { it.isNotBlank() } && vehicleIds.toSet().size == vehicleIds.size) { "Neveljavni ID-ji vozil." }
        vehicles.vehicles.forEach { vehicle ->
            require(vehicle.name.isNotBlank() && vehicle.name.length <= 100) { "Neveljavno ime vozila." }
            require(vehicle.registrationPlate.isNotBlank() && vehicle.registrationPlate.length <= 24) { "Neveljavna registracija vozila." }
        }
        require(vehicles.defaultVehicleId.isBlank() || vehicles.defaultVehicleId in vehicleIds) { "Privzeto vozilo v backupu ne obstaja." }

        val tripIds = trips.map { it.id }
        require(tripIds.all { it > 0L } && tripIds.toSet().size == tripIds.size) { "Neveljavni ID-ji voženj." }
        trips.forEach { trip ->
            require(trip.endTime != null && trip.endTime >= trip.startTime) { "Backup vsebuje nedokončano ali časovno neveljavno vožnjo." }
            require(validLat(trip.startLat) && validLon(trip.startLon)) { "Neveljavna začetna GPS lokacija." }
            require(trip.endLat == null || validLat(trip.endLat)) { "Neveljavna končna GPS lokacija." }
            require(trip.endLon == null || validLon(trip.endLon)) { "Neveljavna končna GPS lokacija." }
            require(trip.distanceMeters.isFinite() && trip.distanceMeters >= 0.0) { "Neveljavna razdalja v backupu." }
            // Preserve finite nonnegative rates saved by older manual-trip editors.
            require(trip.ratePerKm.isFinite() && trip.ratePerKm >= 0.0 && (trip.distanceMeters / 1000.0 * trip.ratePerKm).isFinite()) { "Neveljavna postavka vožnje." }
            require(trip.parkingCents >= 0 && trip.tollsCents >= 0) { "Neveljavni dodatni stroški." }
            // Addresses were not limited when saved. Do not reject our own backups
            // or truncate historical addresses; the full JSON size is bounded above.
            require(trip.purpose.length <= 200) { "Predolgo besedilo v vožnji." }
            require(trip.description.length <= 500) { "Predolg opis vožnje." }
            val routeStops = TripRouteCodec.decode(trip.routeStopsJson)
            require(routeStops.size <= TripRouteCodec.MAX_STOPS && routeStops.all { it.length <= TripRouteCodec.MAX_ADDRESS_LENGTH }) { "Neveljavni postanki v vožnji." }
            require(trip.routeDetectionVersion in 0..1) { "Neveljavna verzija zaznave relacije." }
            require(trip.vehicleId.length <= 100 && trip.vehicleName.length <= 100 && trip.registrationPlate.length <= 24) { "Neveljavni podatki vozila v vožnji." }
            require(trip.tripKind == TripKinds.BUSINESS || trip.tripKind == TripKinds.PRIVATE) { "Neveljavna vrsta vožnje." }
            require(trip.gpsQuality.length <= 20 && trip.gpsWarning.length <= 300 && trip.calendarTitle.length <= 120) { "Neveljavni dodatni podatki vožnje." }
        }

        val validTripIds = tripIds.toSet()
        val pointIds = points.map { it.id }
        require(pointIds.all { it > 0L } && pointIds.toSet().size == pointIds.size) { "Neveljavni ID-ji GPS točk." }
        points.forEach { validatePoint(it, validTripIds) }

        val placeIds = places.map { it.id }
        require(placeIds.all { it.isNotBlank() } && placeIds.toSet().size == placeIds.size) { "Neveljavni ID-ji lokacij." }
        val attachmentIds = attachments.map { it.id }
        require(attachmentIds.all { it > 0L } && attachmentIds.toSet().size == attachmentIds.size) { "Neveljavni ID-ji prilog." }
        attachments.forEach { attachment ->
            require(attachment.tripId in validTripIds) { "Priloga nima pripadajoče vožnje." }
            require(attachment.displayName.isNotBlank() && attachment.displayName.length <= 180) { "Neveljavno ime priloge." }
            require(attachment.mimeType.length <= 120) { "Neveljaven tip priloge." }
            require(attachment.data.size <= MAX_ATTACHMENT_BYTES) { "Priloga je prevelika." }
        }

        places.forEach { place ->
            require(place.name.isNotBlank() && place.name.length <= 60) { "Neveljavno ime priljubljene lokacije." }
            require(place.address.isNotBlank() && place.address.length <= 160) { "Neveljaven naslov priljubljene lokacije." }
            require(place.defaultPurpose.length <= 80) { "Predolg privzeti namen poti." }
            require(place.lat == null || validLat(place.lat)) { "Neveljavna širina priljubljene lokacije." }
            require(place.lon == null || validLon(place.lon)) { "Neveljavna dolžina priljubljene lokacije." }
            require(place.matchRadiusMeters in 100..1500) { "Neveljaven radij priljubljene lokacije." }
            require(place.extraPoints.size <= SavedPlaceRepository.MAX_EXTRA_POINTS &&
                place.extraPoints.all { validLat(it.lat) && validLon(it.lon) }) { "Neveljavne dodatne točke priljubljene lokacije." }
        }
    }

    internal fun validatePoint(point: LocationPointEntity, validTripIds: Set<Long>? = null) {
        require(point.id > 0 && point.tripId > 0 && (validTripIds == null || point.tripId in validTripIds)) { "Neveljavna povezava GPS točke." }
        require(validLat(point.lat) && validLon(point.lon)) { "Neveljavna GPS točka." }
        require(point.accuracyMeters.isFinite() && point.accuracyMeters >= 0f) { "Neveljavna natančnost GPS točke." }
        require(point.segmentMeters.isFinite() && point.segmentMeters >= 0.0) { "Neveljaven GPS odsek." }
    }

    private fun legacyVehicleState(settings: AppSettings): VehicleState {
        if (settings.vehicleName.isBlank() || settings.registrationPlate.isBlank()) return VehicleState()
        val vehicle = Vehicle(
            id = "legacy-default",
            name = settings.vehicleName,
            registrationPlate = settings.registrationPlate,
        )
        return VehicleState(listOf(vehicle), vehicle.id)
    }

    private fun settingsToJson(value: AppSettings) = JSONObject()
        .put("ratePerKm", value.ratePerKm)
        .put("defaultPurpose", value.defaultPurpose)
        .put("driverName", value.driverName)
        .put("companyName", value.companyName)
        .put("vehicleName", value.vehicleName)
        .put("registrationPlate", value.registrationPlate)
        .put("autoDetectionEnabled", value.autoDetectionEnabled)
        .put("calendarIntegrationEnabled", value.calendarIntegrationEnabled)

    private fun settingsFromJson(obj: JSONObject) = AppSettings(
        ratePerKm = obj.getDouble("ratePerKm"),
        defaultPurpose = obj.optString("defaultPurpose", "Službena pot"),
        driverName = obj.optString("driverName", ""),
        companyName = obj.optString("companyName", ""),
        vehicleName = obj.optString("vehicleName", ""),
        registrationPlate = obj.optString("registrationPlate", ""),
        autoDetectionEnabled = obj.optBoolean("autoDetectionEnabled", false),
        calendarIntegrationEnabled = obj.optBoolean("calendarIntegrationEnabled", false),
    )

    private fun vehicleStateToJson(value: VehicleState) = JSONObject()
        .put("defaultVehicleId", value.defaultVehicleId)
        .put("items", JSONArray().apply { value.vehicles.forEach { put(vehicleToJson(it)) } })

    private fun vehicleStateFromJson(obj: JSONObject): VehicleState {
        val array = obj.optionalArray("items")
        val vehicles = List(array.length()) { vehicleFromJson(array.getJSONObject(it)) }
        val requested = obj.optString("defaultVehicleId", "")
        return VehicleState(
            vehicles = vehicles,
            defaultVehicleId = requested.takeIf { id -> vehicles.any { it.id == id } } ?: vehicles.firstOrNull()?.id.orEmpty(),
        )
    }

    private fun vehicleToJson(value: Vehicle) = JSONObject()
        .put("id", value.id)
        .put("name", value.name)
        .put("registrationPlate", value.registrationPlate)

    private fun vehicleFromJson(obj: JSONObject) = Vehicle(
        id = obj.getString("id"),
        name = obj.getString("name"),
        registrationPlate = obj.getString("registrationPlate"),
    )

    private fun placeToJson(value: SavedPlace) = JSONObject()
        .put("id", value.id)
        .put("name", value.name)
        .put("address", value.address)
        .put("defaultPurpose", value.defaultPurpose)
        .putNullable("lat", value.lat)
        .putNullable("lon", value.lon)
        .put("matchRadiusMeters", value.matchRadiusMeters)
        .apply {
            // Optional, so copies without extra points stay the same and older versions can still read the rest.
            if (value.extraPoints.isNotEmpty()) put("extraPoints", JSONArray().apply {
                value.extraPoints.forEach { put(JSONObject().put("lat", it.lat).put("lon", it.lon)) }
            })
        }

    private fun placeFromJson(obj: JSONObject) = SavedPlace(
        id = obj.getString("id"),
        name = obj.getString("name"),
        address = obj.getString("address"),
        defaultPurpose = obj.optString("defaultPurpose", ""),
        lat = obj.nullableDouble("lat"),
        lon = obj.nullableDouble("lon"),
        matchRadiusMeters = obj.optInt("matchRadiusMeters", 250).coerceIn(100, 1500),
        extraPoints = obj.optJSONArray("extraPoints")?.let { points ->
            (0 until points.length()).map { index ->
                points.getJSONObject(index).let { PlacePoint(it.getDouble("lat"), it.getDouble("lon")) }
            }
        }.orEmpty(),
    )

    private fun tripToJson(value: TripEntity) = JSONObject()
        .put("id", value.id)
        .put("startTime", value.startTime)
        .putNullable("endTime", value.endTime)
        .put("startLat", value.startLat)
        .put("startLon", value.startLon)
        .put("startAddress", value.startAddress)
        .putNullable("endLat", value.endLat)
        .putNullable("endLon", value.endLon)
        .putNullable("endAddress", value.endAddress)
        .put("distanceMeters", value.distanceMeters)
        .put("purpose", value.purpose)
        .put("description", value.description)
        .put("routeStops", JSONArray().apply { value.routeStops().forEach { put(it) } })
        .put("routeDetectionVersion", value.routeDetectionVersion)
        .put("routeReviewPending", value.routeReviewPending)
        .put("ratePerKm", value.ratePerKm)
        .put("tollsCents", value.tollsCents)
        .put("parkingCents", value.parkingCents)
        .put("vehicleId", value.vehicleId)
        .put("vehicleName", value.vehicleName)
        .put("registrationPlate", value.registrationPlate)
        .put("tripKind", value.tripKind)
        .put("gpsQuality", value.gpsQuality)
        .put("gpsWarning", value.gpsWarning)
        .putNullable("calendarEventId", value.calendarEventId)
        .put("calendarTitle", value.calendarTitle)

    private fun tripFromJson(obj: JSONObject) = TripEntity(
        id = obj.getLong("id"),
        startTime = obj.getLong("startTime"),
        endTime = obj.nullableLong("endTime"),
        startLat = obj.getDouble("startLat"),
        startLon = obj.getDouble("startLon"),
        startAddress = obj.getString("startAddress"),
        endLat = obj.nullableDouble("endLat"),
        endLon = obj.nullableDouble("endLon"),
        endAddress = obj.nullableString("endAddress"),
        distanceMeters = obj.getDouble("distanceMeters"),
        purpose = obj.getString("purpose"),
        description = obj.optString("description", ""),
        routeStopsJson = routeStopsFromJson(obj),
        routeDetectionVersion = obj.optInt("routeDetectionVersion", 0).coerceIn(0, 1),
        routeReviewPending = obj.optBoolean("routeReviewPending", false),
        ratePerKm = obj.getDouble("ratePerKm"),
        tollsCents = obj.optInt("tollsCents", 0),
        parkingCents = obj.optInt("parkingCents", 0),
        vehicleId = obj.optString("vehicleId", ""),
        vehicleName = obj.optString("vehicleName", ""),
        registrationPlate = obj.optString("registrationPlate", ""),
        tripKind = if (obj.has("tripKind")) obj.getString("tripKind").uppercase() else TripKinds.BUSINESS,
        gpsQuality = obj.optString("gpsQuality", GpsQuality.UNKNOWN),
        gpsWarning = obj.optString("gpsWarning", ""),
        calendarEventId = obj.nullableLong("calendarEventId"),
        calendarTitle = obj.optString("calendarTitle", ""),
    )

    private fun routeStopsFromJson(obj: JSONObject): String {
        if (!obj.has("routeStops")) return "[]"
        val array = obj.optJSONArray("routeStops") ?: throw IllegalArgumentException("Neveljavni postanki v vožnji.")
        require(array.length() <= TripRouteCodec.MAX_STOPS) { "Backup vsebuje preveč postankov v eni vožnji." }
        val stops = List(array.length()) { index ->
            array.getString(index).trim().also {
                require(it.isNotBlank() && it.length <= TripRouteCodec.MAX_ADDRESS_LENGTH) { "Neveljaven postanek v vožnji." }
            }
        }
        return TripRouteCodec.encode(stops)
    }

    private fun JSONObject.optionalArray(key: String): JSONArray =
        if (!has(key)) JSONArray() else optJSONArray(key) ?: throw IllegalArgumentException("Neveljavno polje v backupu: $key")

    private fun attachmentToJson(value: AttachmentEntity) = JSONObject()
        .put("id", value.id)
        .put("tripId", value.tripId)
        .put("displayName", value.displayName)
        .put("mimeType", value.mimeType)
        .put("dataBase64", Base64.getEncoder().encodeToString(value.data))
        .put("createdAt", value.createdAt)

    private fun attachmentFromJson(obj: JSONObject): AttachmentEntity {
        val data = Base64.getDecoder().decode(obj.getString("dataBase64"))
        require(data.size <= MAX_ATTACHMENT_BYTES) { "Priloga je prevelika." }
        return AttachmentEntity(
            id = obj.getLong("id"),
            tripId = obj.getLong("tripId"),
            displayName = obj.getString("displayName"),
            mimeType = obj.optString("mimeType", "application/octet-stream"),
            data = data,
            createdAt = obj.optLong("createdAt", 0L),
        )
    }

    internal fun pointToJson(value: LocationPointEntity) = JSONObject()
        .put("id", value.id)
        .put("tripId", value.tripId)
        .put("timestamp", value.timestamp)
        .put("lat", value.lat)
        .put("lon", value.lon)
        .put("accuracyMeters", value.accuracyMeters.toDouble())
        .put("segmentMeters", value.segmentMeters)

    internal fun pointFromJson(obj: JSONObject) = LocationPointEntity(
        id = obj.getLong("id"),
        tripId = obj.getLong("tripId"),
        timestamp = obj.getLong("timestamp"),
        lat = obj.getDouble("lat"),
        lon = obj.getDouble("lon"),
        accuracyMeters = obj.getDouble("accuracyMeters").toFloat(),
        segmentMeters = obj.getDouble("segmentMeters"),
    )

    private fun JSONObject.putNullable(key: String, value: Any?): JSONObject = put(key, value ?: JSONObject.NULL)
    private fun JSONObject.nullableLong(key: String): Long? = if (!has(key) || isNull(key)) null else getLong(key)
    private fun JSONObject.nullableDouble(key: String): Double? = if (!has(key) || isNull(key)) null else getDouble(key)
    private fun JSONObject.nullableString(key: String): String? = if (!has(key) || isNull(key)) null else getString(key)
    private fun validLat(value: Double): Boolean = value.isFinite() && value in -90.0..90.0
    private fun validLon(value: Double): Boolean = value.isFinite() && value in -180.0..180.0
}
