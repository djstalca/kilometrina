package si.lukabencina.kilometrina.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import si.lukabencina.kilometrina.data.ClinicRegister
import si.lukabencina.kilometrina.data.SavedPlace
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.TripPoint
import si.lukabencina.kilometrina.data.UnknownLocation
import si.lukabencina.kilometrina.data.correctedName

private const val MAX_SHOWN_PLACES = 20

private fun distanceLabel(meters: Double): String = if (meters < 1000.0) "${meters.toInt()} m" else formatKm(meters)

private fun visitLabel(location: UnknownLocation): String {
    val kind = when (location.point) {
        TripPoint.START -> "Začetek vožnje"
        TripPoint.STOP -> "Postanek"
        TripPoint.END -> "Konec vožnje"
    }
    return "$kind, ${formatShortDay(location.time).lowercase()} ob ${formatTime(location.time)}"
}

@Composable
internal fun UnknownLocationCard(location: UnknownLocation, onName: () -> Unit, onSkip: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.extraLarge) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 16.dp, end = 14.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Katera ordinacija je to?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(location.label)
            Text(visitLabel(location), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onSkip) { Text("Preskoči") }
                Button(onClick = onName) { Text("Izberi") }
            }
        }
    }
}

/** One field both finds a saved place and names a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnknownLocationSheet(
    location: UnknownLocation,
    trip: TripEntity,
    savedPlaces: List<SavedPlace>,
    onSave: (String, String?) -> Unit,
    onIgnore: () -> Unit,
    onDismiss: () -> Unit,
) {
    // A name already typed into the trip is the likely answer.
    var name by rememberSaveable(location) { mutableStateOf(trip.correctedName(location).orEmpty().take(60)) }
    var chosenId by rememberSaveable(location) { mutableStateOf<String?>(null) }
    // Only typing narrows the lists; picking an item leaves them in place.
    var typed by rememberSaveable(location) { mutableStateOf("") }
    val query = name.trim()
    val match = savedPlaces.firstOrNull { it.id == chosenId } ?: savedPlaces.firstOrNull { it.name.equals(query, ignoreCase = true) }
    val nearby = remember(savedPlaces, location) {
        savedPlaces.map { it to it.distanceTo(location.lat, location.lon) }
            .sortedWith(compareBy(nullsLast()) { it.second })
    }
    val filter = typed.trim()
    val shown = nearby.filter { (place, _) ->
        filter.isEmpty() || place.name.contains(filter, true) || place.address.contains(filter, true)
    }.take(MAX_SHOWN_PLACES)
    val register = rememberClinicRegister()
    val close = remember(register, location) { register.near(location.label, location.lat, location.lon) }
    val clinics = remember(register, location, filter, savedPlaces) {
        (if (filter.isEmpty()) close.map { it.clinic } else register.search(filter, location.lat, location.lon))
            .filterNot { clinic -> savedPlaces.any { it.name.equals(clinic.name, ignoreCase = true) } }
    }
    // With exactly one clinic here only the confirmation is left.
    LaunchedEffect(close) {
        val only = ClinicRegister.onlyLikely(close)
        if (only != null && name.isEmpty() && typed.isEmpty()) name = only.name
    }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var fieldTop by remember { mutableIntStateOf(0) }
    // While typing, make room for the results between the field and the keyboard.
    LaunchedEffect(filter.isEmpty()) { if (filter.isNotEmpty()) scroll.animateScrollTo(fieldTop) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // The sheet is a window of its own, with its own focus and keyboard.
        val focus = LocalFocusManager.current
        fun pick(newName: String, placeId: String?) {
            name = newName
            chosenId = placeId
            focus.clearFocus()
            // Back to the filled-in name and the button that confirms it.
            scope.launch { scroll.animateScrollTo(0) }
        }
        Column(
            Modifier.verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column {
                Text("Katera ordinacija je to?", style = MaterialTheme.typography.headlineSmall)
                Text(location.label, Modifier.padding(top = 4.dp))
                Text(visitLabel(location), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FormField(
                value = name,
                onValueChange = { name = it.take(60); typed = name; chosenId = null },
                label = "Ime ordinacije ali lokacije",
                modifier = Modifier.onPlaced { fieldTop = it.positionInParent().y.toInt() },
                supportingText = when {
                    query.isEmpty() -> "Izberi spodaj ali vpiši ime oziroma ulico."
                    match != null -> "Točka se doda k lokaciji ${match.name}."
                    else -> "Shrani se kot nova lokacija."
                },
                singleLine = true,
            )
            Button(
                onClick = { onSave(query, match?.id) },
                enabled = query.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text("Shrani") }
            if (clinics.isNotEmpty()) {
                Text(if (filter.isEmpty()) "Ordinacije v bližini" else "Iz seznama ordinacij",
                    style = MaterialTheme.typography.titleMedium)
                clinics.forEach { clinic ->
                    PlaceOption(clinic.name, clinic.address, selected = match == null && clinic.name.equals(query, true),
                        detail = clinic.distanceTo(location.lat, location.lon)?.let(::distanceLabel)) { pick(clinic.name, null) }
                }
            }
            if (shown.isNotEmpty()) {
                Text("Shranjene lokacije", style = MaterialTheme.typography.titleMedium)
                shown.forEach { (place, distance) ->
                    PlaceOption(place.name, place.address, selected = place.id == match?.id,
                        detail = distance?.let(::distanceLabel)) { pick(place.name, place.id) }
                }
            }
            Text(
                "Ime se vpiše v to vožnjo in v druge nedavne vožnje na isti točki. Naslednjič jo aplikacija prepozna sama.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onIgnore, modifier = Modifier.fillMaxWidth()) { Text("Za to lokacijo ne sprašuj več") }
        }
    }
}

@Composable
private fun PlaceOption(name: String, address: String, selected: Boolean, detail: String? = null, onClick: () -> Unit) {
    Surface(
        selected = selected,
        onClick = onClick,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else tileTint(),
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold)
                Text(address, style = MaterialTheme.typography.bodySmall)
            }
            detail?.let { Text(it, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
