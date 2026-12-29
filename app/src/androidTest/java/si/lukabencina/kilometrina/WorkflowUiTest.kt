package si.lukabencina.kilometrina

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import si.lukabencina.kilometrina.data.AttachmentSummary
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.Vehicle
import si.lukabencina.kilometrina.data.VehicleState
import si.lukabencina.kilometrina.ui.EditTripDialog
import si.lukabencina.kilometrina.ui.HomeScreen
import si.lukabencina.kilometrina.ui.HomeUiState
import si.lukabencina.kilometrina.ui.ManualTripDialog
import si.lukabencina.kilometrina.ui.TripDetailDialog
import si.lukabencina.kilometrina.ui.TripRouteUiState

class WorkflowUiTest {
    @get:Rule val compose = createComposeRule()
    private val trip = TripEntity(id = 7, startTime = 1790841600000, endTime = 1790845200000, startLat = 0.0, startLon = 0.0,
        startAddress = "Dom", endAddress = "Prodent", distanceMeters = 12000.0, routeStopsJson = "[\"Postaja\"]", routeReviewPending = true)

    @Test fun routeReviewDoesNotBlockStartingAndVehicleIsChosenBeforeTheTrip() {
        val cars = listOf(Vehicle("a", "Prvo", "LJ-1"), Vehicle("b", "Drugo", "LJ-2"))
        var confirmed: Long? = null
        var chosen: String? = null
        compose.setContent { MaterialTheme {
            HomeScreen(HomeUiState(trips = listOf(trip), vehicleState = VehicleState(cars, "a")), { _, _, _ -> }, {}, {}, {}, {},
                { confirmed = it }, {}, onSelectVehicle = { chosen = it })
        } }
        // Both actions stay reachable without answering the review first.
        compose.onNodeWithText("Začni vožnjo").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Prvo").performScrollTo().performClick()
        compose.onNodeWithText("Drugo").performClick()
        compose.onNodeWithText("Potrdi").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("b", chosen); assertEquals(7L, confirmed) }
    }

    @Test fun unsavedTripEditsSurviveRecreationAndAreNotDiscardedSilently() {
        var dismissed = false
        val restoration = StateRestorationTester(compose)
        restoration.setContent { MaterialTheme {
            EditTripDialog(trip, emptyList(), emptyList(), VehicleState(), { dismissed = true }, {})
        } }
        compose.onNodeWithText("Prodent").performScrollTo().performTextReplacement("Nova stranka")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Nova stranka").performScrollTo().assertTextContains("Nova stranka")
        compose.onNodeWithText("Prekliči").performClick()
        compose.onNodeWithText("Zavržem spremembe?").assertIsDisplayed()
        compose.runOnIdle { assertFalse(dismissed) }
        compose.onNodeWithText("Zavrzi").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test fun unchangedTripClosesImmediately() {
        var dismissed = false
        compose.setContent { MaterialTheme { EditTripDialog(trip, emptyList(), emptyList(), VehicleState(), { dismissed = true }, {}) } }
        compose.onNodeWithText("Prekliči").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test fun deletingAnAttachmentNeedsConfirmation() {
        val deleted = mutableStateOf<Long?>(null)
        val receipt = AttachmentSummary(3, trip.id, "racun.pdf", "application/pdf", 1, 10)
        compose.setContent { MaterialTheme {
            TripDetailDialog(trip, TripRouteUiState(trip.id, attachments = listOf(receipt)), { deleted.value = it }, {}, {}, {}, {}, {})
        } }
        compose.onNodeWithText("racun.pdf").performScrollTo()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Izbriši prilogo")).performClick()
        compose.runOnIdle { assertEquals(null, deleted.value) }
        compose.onNodeWithText("Izbriši").performClick()
        compose.runOnIdle { assertEquals(3L, deleted.value) }
    }

    @Test fun manualTripNamesTheMissingFieldNextToTheButtonsAndThenSaves() {
        var saved: TripEntity? = null
        compose.setContent { MaterialTheme {
            ManualTripDialog(0.43, emptyList(), emptyList(), VehicleState(), {}, { saved = it })
        } }
        compose.onNodeWithText("Dodaj").performClick()
        // Visible without scrolling the form, although the distance field is below the fold.
        compose.onNodeWithText("Vnesi prevožene kilometre, npr. 12,5.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(null, saved) }
        compose.onNodeWithText("Kilometri").performScrollTo().performTextReplacement("12,5")
        compose.onNodeWithText("Dodaj").performClick()
        compose.runOnIdle { assertEquals(12500.0, requireNotNull(saved).distanceMeters, 0.001) }
    }
}
