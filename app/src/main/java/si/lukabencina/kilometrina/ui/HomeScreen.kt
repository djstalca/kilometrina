package si.lukabencina.kilometrina.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.GpsNotFixed
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.time.YearMonth
import java.util.Locale
import kotlinx.coroutines.delay
import si.lukabencina.kilometrina.data.GpsQuality
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.VehicleState
import si.lukabencina.kilometrina.location.GpsSignalEvaluator
import si.lukabencina.kilometrina.location.GpsSignalQuality
import si.lukabencina.kilometrina.location.SegmentRejectionReason
import si.lukabencina.kilometrina.location.TrackingDiagnosticsState

private enum class PendingLocationAction {
    Start,
    Resume,
}

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    onStart: (String, String, (StartState) -> Unit) -> Unit,
    onStop: () -> Unit,
    onResumeRecovered: ((StartState) -> Unit) -> Unit,
    onFinishRecovered: () -> Unit,
    onOpenTrips: () -> Unit,
    onConfirmRouteReview: (Long) -> Unit,
    onEditRouteReview: (Long) -> Unit,
    onOpenExpenses: (Long) -> Unit = {},
    onSelectVehicle: (String) -> Unit = {},
    onOpenCurrentMonth: () -> Unit = onOpenTrips,
) {
    val context = LocalContext.current
    var purpose by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var lastAppliedDefaultPurpose by rememberSaveable { mutableStateOf("") }
    var startState by remember { mutableStateOf<StartState>(StartState.Idle) }
    var pendingAction by rememberSaveable { mutableStateOf<PendingLocationAction?>(null) }
    var pendingDisclosureAction by remember { mutableStateOf<PendingLocationAction?>(null) }
    var showStopDialog by remember { mutableStateOf(false) }

    val purposeSuggestions = remember(uiState.savedPlaces, uiState.recentPurposes) {
        buildList {
            uiState.savedPlaces
                .filter { it.defaultPurpose.isNotBlank() }
                .forEach { add(it.name to it.defaultPurpose) }
            uiState.recentPurposes.forEach { add(it to it) }
        }.distinctBy { it.second.lowercase() }.take(6)
    }

    LaunchedEffect(uiState.settings.defaultPurpose) {
        if (purpose.isBlank() || purpose == lastAppliedDefaultPurpose) {
            purpose = uiState.settings.defaultPurpose
        }
        lastAppliedDefaultPurpose = uiState.settings.defaultPurpose
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val locationGranted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val action = pendingAction
        pendingAction = null
        if (!locationGranted) {
            startState = StartState.Error("Za zanesljivo kilometrino izberi natančno lokacijo.")
            return@rememberLauncherForActivityResult
        }
        when (action) {
            PendingLocationAction.Start -> onStart(purpose, description) {
                startState = it
                if (it is StartState.Idle) description = ""
            }
            PendingLocationAction.Resume -> onResumeRecovered { startState = it }
            null -> Unit
        }
    }

    fun launchPermissions(action: PendingLocationAction) {
        pendingAction = action
        val permissions = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
        permissionLauncher.launch(permissions)
    }

    fun requestLocation(action: PendingLocationAction) {
        val fineGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) {
            pendingDisclosureAction = action
        } else {
            launchPermissions(action)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            title = "Kilometrina",
            subtitle = when {
                uiState.recoveryRequired -> "Nedokončana vožnja potrebuje potrditev."
                uiState.activeTrip == null -> null
                uiState.activeTrip.gpsQuality == GpsQuality.WAITING -> "Čakam na signal GPS"
                else -> "Vožnja se trenutno beleži."
            },
        )

        if (uiState.activeTrip == null) {
            uiState.routeReviewTrip?.let { trip ->
                RouteReviewCard(
                    trip = trip,
                    onConfirm = { onConfirmRouteReview(trip.id) },
                    onEdit = { onEditRouteReview(trip.id) },
                )
            }
        }

        AnimatedContent(targetState = uiState.activeTrip, contentKey = { it?.id }, label = "trip-state") { activeTrip ->
            if (activeTrip == null) {
                ReadyCard(
                    purpose = purpose,
                    onPurposeChange = { purpose = it },
                    description = description,
                    onDescriptionChange = { description = it },
                    purposeSuggestions = purposeSuggestions,
                    ratePerKm = uiState.settings.ratePerKm,
                    vehicleState = uiState.vehicleState,
                    onSelectVehicle = onSelectVehicle,
                    startState = startState,
                    onStart = { requestLocation(PendingLocationAction.Start) },
                )
            } else {
                ActiveTripCard(
                    trip = activeTrip,
                    expenseCount = uiState.expenses.count { it.tripId == activeTrip.id },
                    onExpenses = { onOpenExpenses(activeTrip.id) },
                    diagnostics = uiState.trackingDiagnostics,
                    recoveryRequired = uiState.recoveryRequired,
                    recoveryState = startState,
                    onResume = { requestLocation(PendingLocationAction.Resume) },
                    onFinishRecovered = onFinishRecovered,
                    onStop = { showStopDialog = true },
                )
            }
        }

        if (uiState.recentTrip != null) MonthSummaryCard(uiState.trips, onOpenCurrentMonth)
        uiState.recentTrip?.let { recent ->
            RecentTripCard(recent, onOpenTrips)
        }
    }

    pendingDisclosureAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingDisclosureAction = null },
            title = { Text("Lokacija med vožnjo") },
            text = {
                Text(
                    "Kilometrina uporablja natančno lokacijo za merjenje dejansko prevožene poti. Ko začneš vožnjo, lokacijo beleži tudi, ko je zaslon ugasnjen ali aplikacija ni v ospredju. Med sledenjem je vedno prikazano trajno Android obvestilo. GPS podatki ostanejo lokalno na tvoji napravi in se ne uporabljajo za oglase ali analitiko.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingDisclosureAction = null
                    launchPermissions(action)
                }) {
                    Text("Nadaljuj")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDisclosureAction = null }) {
                    Text("Ne zdaj")
                }
            },
        )
    }

    if (showStopDialog) {
        AlertDialog(
            onDismissRequest = { showStopDialog = false },
            title = { Text("Končam vožnjo?") },
            text = {
                Text(if (uiState.activeTrip?.gpsQuality == GpsQuality.WAITING)
                    "GPS še ni določil lokacije. Vožnja se bo shranila z 0 km. Relacijo in razdaljo lahko dopolniš ročno."
                else "Shranim trenutno lokacijo kot cilj in zaključim beleženje kilometrov.")
            },
            confirmButton = {
                Button(onClick = {
                    showStopDialog = false
                    onStop()
                }) { Text("Končaj vožnjo") }
            },
            dismissButton = {
                TextButton(onClick = { showStopDialog = false }) { Text("Prekliči") }
            },
        )
    }
}

@Composable
private fun RouteReviewCard(trip: TripEntity, onConfirm: () -> Unit, onEdit: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.extraLarge) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Je zaznana relacija pravilna?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("${formatShortDay(trip.startTime)} • ${formatTripRoute(trip)}", style = MaterialTheme.typography.bodyMedium)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onEdit) { Text("Uredi") }
                Spacer(Modifier.size(8.dp))
                Button(onClick = onConfirm) { Text("Potrdi") }
            }
        }
    }
}

@Composable
private fun MonthSummaryCard(trips: List<TripEntity>, onOpenTrips: () -> Unit) {
    val month = YearMonth.now()
    val summary = remember(trips, month) {
        ReportCalculator.summarize(trips.filter { it.endTime != null && tripMonth(it) == month })
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, onClick = onOpenTrips) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(formatMonth(month), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(modifier = Modifier.fillMaxWidth()) {
                MetricText("Službene", summary.tripCount.toString(), Modifier.weight(1f))
                MetricText("Kilometri", formatKm(summary.distanceKm * 1000.0), Modifier.weight(1f))
                MetricText("Skupaj", formatMoney(summary.totalAmount), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ReadyCard(
    purpose: String,
    onPurposeChange: (String) -> Unit,
    description: String,
    onDescriptionChange: (String) -> Unit,
    purposeSuggestions: List<Pair<String, String>>,
    ratePerKm: Double,
    vehicleState: VehicleState,
    onSelectVehicle: (String) -> Unit,
    startState: StartState,
    onStart: () -> Unit,
) {
    var showDescription by rememberSaveable { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Pripravljen", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

            OutlinedTextField(
                value = purpose,
                onValueChange = { onPurposeChange(it.take(200)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Namen poti") },
                singleLine = true,
            )

            if (purposeSuggestions.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(purposeSuggestions, key = { "${it.first}|${it.second}" }) { suggestion ->
                        SuggestionChip(
                            onClick = { onPurposeChange(suggestion.second) },
                            label = { Text(suggestion.second) },
                        )
                    }
                }
            }

            if (showDescription || description.isNotEmpty()) {
                OutlinedTextField(
                    value = description,
                    onValueChange = { onDescriptionChange(it.take(500)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Opis vožnje") },
                    placeholder = { Text("Kaj boš na tej vožnji opravil") },
                    maxLines = 3,
                )
            } else {
                TextButton(onClick = { showDescription = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Dodaj opis")
                }
            }

            Button(
                onClick = onStart,
                enabled = startState !is StartState.Locating,
                modifier = Modifier.fillMaxWidth().height(60.dp),
                shape = MaterialTheme.shapes.large,
            ) {
                if (startState is StartState.Locating) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(10.dp))
                    Text("Začenjam vožnjo …")
                } else {
                    Icon(Icons.Outlined.LocationOn, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text("Začni vožnjo", style = MaterialTheme.typography.titleMedium)
                }
            }

            Text("Začneš lahko tudi v garaži. Razdalja se meri od prve zanesljive lokacije GPS.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (startState is StartState.Error) {
                Text(
                    startState.message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            // The vehicle and rate are stored with the trip, so show them before it starts.
            val rate = String.format(Locale.forLanguageTag("sl-SI"), "%.2f €/km", ratePerKm)
            if (vehicleState.vehicles.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vehicleState.vehicles, key = { it.id }) { vehicle ->
                        FilterChip(
                            selected = vehicle.id == vehicleState.defaultVehicle?.id,
                            onClick = { onSelectVehicle(vehicle.id) },
                            label = { Text(vehicle.name) },
                        )
                    }
                }
            }
            Text(
                listOfNotNull(
                    vehicleState.defaultVehicle?.let {
                        if (vehicleState.vehicles.size > 1) it.registrationPlate else "${it.name} • ${it.registrationPlate}"
                    },
                    rate,
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActiveTripCard(
    trip: TripEntity,
    expenseCount: Int,
    onExpenses: () -> Unit,
    diagnostics: TrackingDiagnosticsState,
    recoveryRequired: Boolean,
    recoveryState: StartState,
    onResume: () -> Unit,
    onFinishRecovered: () -> Unit,
    onStop: () -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var elapsedRealtimeNow by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(trip.id, recoveryRequired) {
        while (!recoveryRequired) {
            now = System.currentTimeMillis()
            elapsedRealtimeNow = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Icon(
                        Icons.Outlined.Navigation,
                        contentDescription = null,
                        modifier = Modifier.padding(11.dp).size(26.dp),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Spacer(Modifier.size(12.dp))
                Column {
                    Text(
                        if (recoveryRequired) "Nedokončana vožnja" else "Vožnja v teku",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(trip.purpose, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f))
                    if (trip.description.isNotBlank()) {
                        Text(
                            trip.description,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            val waiting = trip.gpsQuality == GpsQuality.WAITING
            if (!recoveryRequired && !waiting) {
                GpsHealthRow(diagnostics, elapsedRealtimeNow)
            }

            Text(
                formatKm(trip.distanceMeters),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.SemiBold,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Metric("Začetek", formatTime(trip.startTime), Modifier.weight(1f))
                Metric("Čas", formatDuration(now - trip.startTime), Modifier.weight(1f))
                Metric("Kilometrina", formatMoney(tripCompensation(trip)), Modifier.weight(1f))
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Odhod", style = MaterialTheme.typography.labelLarge)
                Text(if (waiting) "Ko bo signal dovolj natančen, se bo merjenje razdalje začelo samodejno."
                    else shortLocation(trip.startAddress), color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
            }

            if (recoveryRequired) {
                Text(
                    if (waiting) "Sledenje se je prekinilo pred prvo lokacijo. Nadaljuj čakanje na GPS ali zaključi vožnjo z 0 km."
                    else "Sledenje se je prekinilo. Nadaljuješ lahko od trenutne lokacije ali pot zaključiš z zadnjo shranjeno lokacijo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                )
                Button(
                    onClick = onResume,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text("Nadaljuj sledenje")
                }
                OutlinedButton(
                    onClick = onFinishRecovered,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text("Zaključi zdaj")
                }
                if (recoveryState is StartState.Error) {
                    Text(
                        recoveryState.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            } else {
                Button(
                    onClick = onStop,
                    modifier = Modifier.fillMaxWidth().height(60.dp),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text("Končaj vožnjo", style = MaterialTheme.typography.titleMedium)
                }
            }

            OutlinedButton(onClick = onExpenses, modifier = Modifier.fillMaxWidth()) {
                Text(if (expenseCount == 0) "Dodaj strošek" else "Stroški ${formatMoney(tripAdditionalCosts(trip))} · ${expenseCountLabel(expenseCount)}")
            }
            if (expenseCount > 0) Text("Skupaj ${formatMoney(tripTotalCost(trip))}", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun GpsHealthRow(
    diagnostics: TrackingDiagnosticsState,
    elapsedRealtimeNow: Long,
) {
    val ageSeconds = diagnostics.lastFixElapsedRealtimeMs?.let {
        ((elapsedRealtimeNow - it).coerceAtLeast(0L)) / 1000.0
    }
    val quality = GpsSignalEvaluator.quality(
        isTracking = diagnostics.isTracking,
        locationAvailable = diagnostics.locationAvailable,
        lastFixAgeSeconds = ageSeconds,
        accuracyMeters = diagnostics.lastAccuracyMeters,
    )
    val accuracy = diagnostics.lastAccuracyMeters?.toInt()
    val (title, detail) = when (quality) {
        GpsSignalQuality.Good -> "GPS dober" to accuracy?.let { "±$it m" }
        GpsSignalQuality.Fair -> "GPS srednji" to accuracy?.let { "±$it m" }
        GpsSignalQuality.Poor -> {
            if (ageSeconds != null && ageSeconds > 15.0) {
                "GPS zamuja" to "zadnja meritev ${ageSeconds.toInt()} s"
            } else {
                "GPS šibek" to accuracy?.let { "±$it m" }
            }
        }
        GpsSignalQuality.Lost -> "GPS signal izgubljen" to ageSeconds?.let { "zadnja meritev ${it.toInt()} s" }
        GpsSignalQuality.Unavailable -> "Lokacija ni na voljo" to "preveri GPS v telefonu"
        GpsSignalQuality.Waiting -> "Čakam na GPS" to null
    }
    val icon = when (quality) {
        GpsSignalQuality.Good, GpsSignalQuality.Fair -> Icons.Outlined.GpsFixed
        GpsSignalQuality.Poor, GpsSignalQuality.Lost, GpsSignalQuality.Waiting -> Icons.Outlined.GpsNotFixed
        GpsSignalQuality.Unavailable -> Icons.Outlined.LocationOff
    }

    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(title, fontWeight = FontWeight.SemiBold)
                }
                detail?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (diagnostics.rejectedSegments > 0) {
                val lastReason = diagnostics.lastRejectionReason?.let(::rejectionReasonLabel)
                Text(
                    buildString {
                        append("Filtrirano ${diagnostics.rejectedSegments} slabih meritev")
                        if (lastReason != null) append(" • nazadnje: $lastReason")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun rejectionReasonLabel(reason: SegmentRejectionReason): String = when (reason) {
    SegmentRejectionReason.InvalidMeasurement -> "neveljavna meritev"
    SegmentRejectionReason.StaleFix -> "stara GPS meritev"
    SegmentRejectionReason.LowAccuracy -> "slaba natančnost"
    SegmentRejectionReason.GpsJitter -> "GPS odmik"
    SegmentRejectionReason.ImpossibleSpeed -> "GPS skok"
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
    }
}
