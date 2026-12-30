package si.lukabencina.kilometrina

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import si.lukabencina.kilometrina.data.*

class UnknownLocationTest {
    private val home = SavedPlace(id = "home", name = "Dom", address = "Srednje Gameljne", lat = 46.1200, lon = 14.5000, matchRadiusMeters = 150)
    private val clinic = SavedPlace(id = "clinic", name = "Modri zob", address = "Rudnik", defaultPurpose = "Servis")
    private val trip = TripEntity(id = 7, startTime = 1_000, endTime = 9_000, startLat = 46.12, startLon = 14.5,
        startAddress = "Dom", endLat = 46.05, endLon = 14.51, endAddress = "Dunajska cesta 154",
        routeStopsJson = TripRouteCodec.encode(listOf("Jurčkova cesta 1", "Zvezna ulica 2")), routeReviewPending = true)
    private fun visit(point: TripPoint, label: String, index: Int = 0) =
        UnknownLocation(7, point, label, 46.03, 14.53, 5_000, index)

    @Test fun newNameBecomesAPlaceAtTheVisitedPoint() {
        val learned = SavedPlaceRepository.learn(listOf(home), visit(TripPoint.STOP, "Jurčkova cesta 1"), "Orthos", null)
        assertEquals("Orthos", learned.name)
        assertEquals("Jurčkova cesta 1", learned.address)
        assertEquals(learned, SavedPlaceRepository.nearestPlace(listOf(home, learned), 46.0301, 14.5301)?.place)
    }

    @Test fun existingPlaceIsExtendedWithoutLosingItsOldPoint() {
        val location = visit(TripPoint.STOP, "Jurčkova cesta 1")
        // The first visit supplies missing coordinates; a visit elsewhere adds another point.
        val located = SavedPlaceRepository.learn(listOf(home, clinic), location, "modri ZOB ", null)
        assertEquals(clinic.copy(lat = 46.03, lon = 14.53), located)
        val both = SavedPlaceRepository.learn(listOf(located), location.copy(lat = 46.04), "ni pomembno", "clinic")
        assertEquals(listOf(PlacePoint(46.04, 14.53)), both.extraPoints)
        for (lat in listOf(46.03, 46.04)) assertEquals("clinic", SavedPlaceRepository.nearestPlace(listOf(home, both), lat, 14.53)?.place?.id)
        assertNull(SavedPlaceRepository.nearestPlace(listOf(home, both), 46.035, 14.53))
        assertSame(both, SavedPlaceRepository.learn(listOf(both), location, "Modri zob", null))
        assertEquals(both, SavedPlaceCodec.decode(SavedPlaceCodec.encode(both)))
        // Places without extra points keep the stored form of earlier versions.
        assertEquals(7, SavedPlaceCodec.encode(home).split('|').size)
    }

    @Test fun nameReplacesOnlyTheOriginalText() {
        val stop = trip.withPlace(visit(TripPoint.STOP, "Zvezna ulica 2", 1), clinic)
        assertEquals(listOf("Jurčkova cesta 1", "Modri zob"), stop.routeStops())
        assertEquals(trip.copy(routeStopsJson = stop.routeStopsJson), stop)
        val end = trip.withPlace(visit(TripPoint.END, "Dunajska cesta 154"), clinic)
        assertEquals(trip.copy(endAddress = "Modri zob", purpose = "Servis"), end)
        assertEquals("Kalibracija", trip.copy(purpose = "Kalibracija").withPlace(visit(TripPoint.END, "Dunajska cesta 154"), clinic).purpose)

        val edited = trip.copy(endAddress = "Orthos", routeStopsJson = TripRouteCodec.encode(listOf("Diamant", "Zvezna ulica 2")))
        assertSame(edited, edited.withPlace(visit(TripPoint.END, "Dunajska cesta 154"), clinic))
        assertSame(edited, edited.withPlace(visit(TripPoint.STOP, "Jurčkova cesta 1"), clinic))
        assertEquals("Orthos", edited.correctedName(visit(TripPoint.END, "Dunajska cesta 154")))
        assertEquals("Diamant", edited.correctedName(visit(TripPoint.STOP, "Jurčkova cesta 1")))
        assertNull(trip.correctedName(visit(TripPoint.END, "Dunajska cesta 154")))
    }

    @Test fun stopAtTheNeighbouringPlaceIsNotListedTwice() {
        val end = trip.copy(endAddress = "Modri zob")
        assertEquals(listOf("Jurčkova cesta 1"), end.withPlace(visit(TripPoint.STOP, "Zvezna ulica 2", 1), clinic).routeStops())
        // The first answer shortened the list, so the second stop is found by its text.
        val shorter = trip.copy(routeStopsJson = TripRouteCodec.encode(listOf("Zvezna ulica 2")))
        assertEquals(listOf("Modri zob"), shorter.withPlace(visit(TripPoint.STOP, "Zvezna ulica 2", 1), clinic).routeStops())
    }

    @Test fun questionsSurviveStorageAndDamage() {
        val values = listOf(visit(TripPoint.START, "Cesta »A« | 1"), visit(TripPoint.STOP, "B", 2))
        assertEquals(values, UnknownLocationCodec.decode(UnknownLocationCodec.encode(values)))
        assertEquals(emptyList<UnknownLocation>(), UnknownLocationCodec.decode("{broken"))
        assertEquals(values, UnknownLocationCodec.decode(UnknownLocationCodec.encode(values).replace("]", ",{\"tripId\":1}]")))
        assertEquals(emptyList<UnknownLocation>(), UnknownLocationCodec.decode(null))
    }

    @Test fun backupKeepsExtraPointsAndRejectsInvalidOnes() {
        fun data(place: SavedPlace) = BackupData(generatedAt = 1, settings = AppSettings(), savedPlaces = listOf(home, place),
            vehicles = VehicleState(), trips = emptyList(), points = emptyList())
        val place = clinic.copy(lat = 46.03, lon = 14.53, extraPoints = listOf(PlacePoint(46.04, 14.53)))
        val json = BackupCodec.encode(data(place))
        assertEquals(listOf(home, place), BackupCodec.decode(json).savedPlaces)
        assertEquals(1, Regex("extraPoints").findAll(json).count())
        assertEquals(true, runCatching { BackupCodec.validateData(data(place.copy(extraPoints = listOf(PlacePoint(95.0, 14.0))))) }.isFailure)
    }
}
