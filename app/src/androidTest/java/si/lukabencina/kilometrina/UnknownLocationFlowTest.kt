package si.lukabencina.kilometrina

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import si.lukabencina.kilometrina.data.*
import si.lukabencina.kilometrina.ui.HomeScreen
import si.lukabencina.kilometrina.ui.HomeUiState
import si.lukabencina.kilometrina.ui.UnknownLocationSheet

class UnknownLocationFlowTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val places by lazy { SavedPlaceRepository(context) }
    private val db by lazy { Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build() }
    private val repo by lazy {
        TripRepository(context, db.tripDao(), places, SettingsRepository(context), CalendarSuggestionRepository(context),
            addressLookup = { lat, _ -> "Cesta %.2f".format(java.util.Locale.US, lat) })
    }
    private val home = SavedPlace(id = "home", name = "Dom", address = "Gameljne", lat = 46.12, lon = 14.50, matchRadiusMeters = 150)
    private var before = emptyList<SavedPlace>()

    // The place store belongs to the installed test app; leave it as it was.
    @Before fun prepare() = runBlocking { before = places.places.first(); places.replaceAll(listOf(home)) }
    @After fun restore() = runBlocking { places.replaceAll(before); places.forgetIgnoredPoints(); db.close() }

    /** Home, 20 minutes at [stop], then [end]. */
    private suspend fun drive(stop: Double, end: Double, kind: String = TripKinds.BUSINESS): Long {
        val dao = db.tripDao()
        val now = System.currentTimeMillis()
        val id = dao.insertTrip(TripEntity(startTime = now - 3_600_000, startLat = 46.12, startLon = 14.50, startAddress = "Dom", tripKind = kind))
        listOf(46.12 to 60, stop to 40, stop + 0.0002 to 20, end to 1).forEach { (lat, minutes) ->
            dao.insertPoint(LocationPointEntity(tripId = id, timestamp = now - minutes * 60_000L, lat = lat, lon = 14.50,
                accuracyMeters = 8f, segmentMeters = 0.0))
        }
        repo.finishTrip(null)
        return id
    }

    @Test fun namedClinicIsWrittenToBothTripsAndRecognisedNextTime() = runBlocking<Unit> {
        val first = drive(46.05, 46.12)
        val second = drive(46.05, 46.00)
        val asked = places.unknownLocations.first()
        assertEquals(listOf(TripPoint.STOP, TripPoint.STOP, TripPoint.END), asked.map { it.point })
        assertEquals("Cesta 46.05", asked.first().label)
        repo.nameLocation(asked.first(), " Modri zob ", null)

        val dao = db.tripDao()
        for (id in listOf(first, second)) {
            val trip = requireNotNull(dao.getTrip(id))
            assertEquals(listOf("Modri zob"), trip.routeStops())
            assertTrue(trip.routeReviewPending)
        }
        assertEquals("Cesta 46.00", dao.getTrip(second)?.endAddress)
        assertEquals(listOf(TripPoint.END), places.unknownLocations.first().map { it.point })

        // The other car park of the same clinic extends it instead of adding a second place.
        val clinic = places.places.first().single { it.name == "Modri zob" }
        repo.nameLocation(places.unknownLocations.first().single(), "Modri zob", clinic.id)
        assertEquals("Modri zob", dao.getTrip(second)?.endAddress)
        assertEquals(2, places.places.first().size)
        val third = drive(46.05, 46.00)
        assertTrue(places.unknownLocations.first().isEmpty())
        assertEquals("Modri zob", dao.getTrip(third)?.endAddress)
    }

    @Test fun skippedPointCanStaySilentAndPrivateTripsNeverAsk() = runBlocking<Unit> {
        drive(46.05, 46.12, TripKinds.PRIVATE)
        assertTrue(places.unknownLocations.first().isEmpty())
        val id = drive(46.05, 46.12)
        places.skipUnknownLocation(places.unknownLocations.first().single(), false)
        assertTrue(places.unknownLocations.first().isEmpty())
        drive(46.05, 46.12)
        places.skipUnknownLocation(places.unknownLocations.first().single(), true)
        drive(46.05, 46.12)
        assertTrue(places.unknownLocations.first().isEmpty())
        assertEquals(listOf("Cesta 46.05"), db.tripDao().getTrip(id)?.routeStops())
        assertEquals(listOf(home), places.places.first())
    }

    private val trip = TripEntity(id = 7, startTime = 1790841600000, endTime = 1790845200000, startLat = 46.12, startLon = 14.5,
        startAddress = "Dom", endAddress = "Dom", routeStopsJson = "[\"Cesta 1\"]", routeReviewPending = true)
    private val question = UnknownLocation(7, TripPoint.STOP, "Cesta 1", 46.05, 14.5, 1790843400000)

    @Test fun questionComesBeforeRouteReviewAndOffersExistingAndNewNames() {
        val saved = mutableListOf<Pair<String, String?>>()
        val clinic = SavedPlace(id = "c", name = "Orthos", address = "Rudnik", lat = 46.053, lon = 14.5)
        compose.setContent { MaterialTheme {
            HomeScreen(HomeUiState(trips = listOf(trip), savedPlaces = listOf(home, clinic), unknownLocations = listOf(question)),
                { _, _, _ -> }, {}, {}, {}, {}, {}, {}, onNameLocation = { _, name, id -> saved += name to id })
        } }
        assertEquals(0, compose.onAllNodesWithText("Je zaznana relacija pravilna?").fetchSemanticsNodes().size)
        compose.onNodeWithText("Izberi").performClick()
        compose.onNodeWithText("Shrani").assertIsNotEnabled()
        compose.onNodeWithText("333 m").performScrollTo()
        compose.onNodeWithText("Orthos").performScrollTo().performClick()
        compose.onNodeWithText("Shrani").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf<Pair<String, String?>>("Orthos" to "c"), saved) }

        compose.onNodeWithText("Izberi").performClick()
        compose.onNodeWithText("Ime ordinacije ali lokacije").performScrollTo().performTextInput("Diamant")
        compose.onNodeWithText("Shrani se kot nova lokacija.").assertExists()
        compose.onNodeWithText("Shrani").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Diamant" to null, saved.last()) }
    }

    @Test fun clinicFromTheRegisterIsOfferedForItsAddressAndFoundByName() {
        val saved = mutableListOf<Pair<String, String?>>()
        var location by mutableStateOf(question.copy(label = "Putrihova ulica 1, Ljubljana", lat = 46.1152, lon = 14.4654))
        compose.setContent { MaterialTheme {
            UnknownLocationSheet(location, trip.copy(routeStopsJson = TripRouteCodec.encode(listOf(location.label))), listOf(home), { name, id -> saved += name to id }, {}, {})
        } }
        // The only clinic at the address is filled in; the user just confirms it.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Shrani se kot nova lokacija.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Shrani").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("ZOBKI d.o.o., Putrihova ulica 1" to null, saved.last()) }

        // Several clinics share this address, so nothing is chosen in advance.
        location = question.copy(label = "Savska cesta 10, Ljubljana", lat = 46.0645, lon = 14.5260)
        compose.waitForIdle()
        compose.onNodeWithText("Shrani").assertIsNotEnabled()
        compose.onNodeWithText("Ime ordinacije ali lokacije").performScrollTo().performTextInput("densana")
        compose.onNodeWithText("Iz seznama ordinacij").assertDoesNotExist()
        compose.onNodeWithText("Ime ordinacije ali lokacije").performTextReplacement("denssana")
        compose.onNodeWithText("Ime ordinacije ali lokacije").assertIsFocused()
        compose.onNodeWithText("Savska cesta 10, 1000 Ljubljana").performScrollTo().performClick()
        // The keyboard makes way for the button that confirms the choice.
        compose.onNodeWithText("Ime ordinacije ali lokacije").assertIsNotFocused()
        compose.onNodeWithText("Shrani").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("DENSSANA d.o.o." to null, saved.last()) }
    }

    @Test fun deletedTripAndActiveTripDoNotShowTheQuestion() {
        compose.setContent { MaterialTheme {
            HomeScreen(HomeUiState(trips = listOf(trip.copy(id = 8)), unknownLocations = listOf(question)),
                { _, _, _ -> }, {}, {}, {}, {}, {}, {})
        } }
        assertEquals(0, compose.onAllNodesWithText("Katera ordinacija je to?").fetchSemanticsNodes().size)
        compose.onNodeWithText("Je zaznana relacija pravilna?").assertExists()
    }
}
