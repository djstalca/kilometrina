package si.lukabencina.kilometrina

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import si.lukabencina.kilometrina.data.GpsQuality
import org.junit.Rule
import org.junit.Test
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.ui.HomeScreen
import si.lukabencina.kilometrina.ui.HomeUiState

class HomeTransitionSafetyTest {
    @get:Rule val compose=createComposeRule()
    @Test fun waitingForGpsExplainsStopAndUpdatesForSameTrip() {
        val trip = TripEntity(id = 5, startTime = System.currentTimeMillis(), startLat = 0.0, startLon = 0.0,
            startAddress = "", gpsQuality = GpsQuality.WAITING)
        val state = mutableStateOf(HomeUiState(activeTrip = trip))
        compose.setContent { MaterialTheme {
            HomeScreen(state.value, { _, _, _ -> }, {}, {}, {}, {}, {}, {})
        } }
        compose.onNodeWithText("Čakam na signal GPS").assertExists()
        compose.onNodeWithText("Končaj vožnjo").performScrollTo().performClick()
        compose.onNodeWithText("GPS še ni določil lokacije", substring = true).assertExists()
        compose.onNodeWithText("Prekliči").performClick()
        compose.runOnIdle {
            state.value = HomeUiState(activeTrip = trip.copy(gpsQuality = GpsQuality.UNKNOWN,
                startLat = 46.0, startLon = 14.0, startAddress = "Testna garaža"))
        }
        compose.onNodeWithText("Čakam na signal GPS").assertDoesNotExist()
        compose.onNodeWithText("Testna garaža").assertExists()
    }

    @Test fun finishingRecoveredTripKeepsOutgoingAnimatedContentValid() {
        val trip=TripEntity(id=1,startTime=1000,startLat=46.0,startLon=14.0,startAddress="Dom")
        val state=mutableStateOf(HomeUiState(activeTrip=trip,recoveryRequired=true))
        compose.setContent { MaterialTheme {
            HomeScreen(state.value,{_,_,_->},{},{},{},{},{},{})
        } }
        compose.onNodeWithText("Nedokončana vožnja").assertExists()
        compose.runOnIdle { state.value=HomeUiState(trips=listOf(trip.copy(endTime=2000))) }
        compose.onNodeWithText("Začni vožnjo").assertExists()
        // Exercise both directions, including another completion while animations run.
        repeat(3) {
            compose.runOnIdle { state.value=HomeUiState(activeTrip=trip) }
            compose.onNodeWithText("Vožnja v teku").assertExists()
            compose.runOnIdle { state.value=HomeUiState() }
            compose.onNodeWithText("Začni vožnjo").assertExists()
        }
    }
}
