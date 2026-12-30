package si.lukabencina.kilometrina.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.GpsNotFixed
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import si.lukabencina.kilometrina.data.GpsQuality
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.UnknownLocation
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
    onOpenReports: () -> Unit = {},
    onNameLocation: (UnknownLocation, String, String?) -> Unit = { _, _, _ -> },
    onSkipLocation: (UnknownLocation, Boolean) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    var purpose by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var lastAppliedDefaultPurpose by rememberSaveable { mutableStateOf("") }
    var startState by remember { mutableStateOf<StartState>(StartState.Idle) }
    var pendingAction by rememberSaveable { mutableStateOf<PendingLocationAction?>(null) }
    var pendingDisclosureAction by remember { mutableStateOf<PendingLocationAction?>(null) }
    var showStopDialog by remember { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var namingLocation by rememberSaveable { mutableStateOf(false) }
    val unknownVisit = uiState.unknownVisit.takeIf { uiState.activeTrip == null }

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

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val visibleHeight = maxHeight - 24.dp
        Box(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp)) {
            StretchColumn(visibleHeight, 10.dp, before = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ScreenHeader(
                        title = formatToday(),
                        subtitle = when {
                            uiState.recoveryRequired -> "Nedokončana vožnja potrebuje potrditev."
                            uiState.activeTrip == null -> null
                            uiState.activeTrip.gpsQuality == GpsQuality.WAITING -> "Čakam na signal GPS"
                            else -> "Vožnja se trenutno beleži."
                        },
                    )
                    // One question at a time. The route is confirmed after its places have names.
                    if (unknownVisit != null) UnknownLocationCard(
                        location = unknownVisit.first,
                        onName = { namingLocation = true },
                        onSkip = { onSkipLocation(unknownVisit.first, false) },
                    ) else if (uiState.activeTrip == null) uiState.routeReviewTrip?.let { trip ->
                        RouteReviewCard(
                            trip = trip,
                            onConfirm = { onConfirmRouteReview(trip.id) },
                            onEdit = { onEditRouteReview(trip.id) },
                        )
                    }
                }
            }, main = {
                AnimatedContent(targetState = uiState.activeTrip, contentKey = { it?.id }, label = "trip-state") { activeTrip ->
                    if (activeTrip == null) {
                        ReadyTile(
                            purpose = purpose,
                            description = description,
                            ratePerKm = uiState.settings.ratePerKm,
                            vehicleState = uiState.vehicleState,
                            onSelectVehicle = onSelectVehicle,
                            locating = startState is StartState.Locating,
                            onEditDetails = { showDetails = true },
                            onStart = { requestLocation(PendingLocationAction.Start) },
                        )
                    } else {
                        ActiveTripCard(
                            trip = activeTrip,
                            expenseCount = uiState.expenses.count { it.tripId == activeTrip.id },
                            onExpenses = { onOpenExpenses(activeTrip.id) },
                            diagnostics = uiState.trackingDiagnostics,
                            recoveryRequired = uiState.recoveryRequired,
                            onResume = { requestLocation(PendingLocationAction.Resume) },
                            onFinishRecovered = onFinishRecovered,
                            onStop = { showStopDialog = true },
                        )
                    }
                }
            }, after = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    (startState as? StartState.Error)?.takeIf { uiState.activeTrip == null || uiState.recoveryRequired }?.let {
                        Tile(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer) { Text(it.message) }
                    }
                    uiState.recentTrip?.let { recent ->
                        MonthTiles(uiState.trips, onOpenCurrentMonth)
                        LastTripTile(recent, uiState.recentRoute, onOpenTrips)
                        if (uiState.activeTrip == null) ActionTiles(onOpenReports) { onOpenExpenses(recent.id) }
                    }
                }
            })
        }
    }

    if (showDetails && uiState.activeTrip == null) TripDetailsSheet(
        purpose = purpose,
        onPurposeChange = { purpose = it },
        description = description,
        onDescriptionChange = { description = it },
        purposeSuggestions = purposeSuggestions,
        ratePerKm = uiState.settings.ratePerKm,
        vehicleState = uiState.vehicleState,
        onSelectVehicle = onSelectVehicle,
        onDismiss = { showDetails = false },
    )

    if (namingLocation && unknownVisit != null) UnknownLocationSheet(
        location = unknownVisit.first,
        trip = unknownVisit.second,
        savedPlaces = uiState.savedPlaces,
        onSave = { name, placeId ->
            namingLocation = false
            onNameLocation(unknownVisit.first, name, placeId)
        },
        onIgnore = {
            namingLocation = false
            onSkipLocation(unknownVisit.first, true)
        },
        onDismiss = { namingLocation = false },
    )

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
            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 16.dp, end = 14.dp, bottom = 10.dp),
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
private fun ActiveTripCard(
    trip: TripEntity,
    expenseCount: Int,
    onExpenses: () -> Unit,
    diagnostics: TrackingDiagnosticsState,
    recoveryRequired: Boolean,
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

    val onBlue = MaterialTheme.colorScheme.onPrimary
    val waiting = trip.gpsQuality == GpsQuality.WAITING
    Tile(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary,
        padding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column {
                Text(if (recoveryRequired) "Nedokončana vožnja" else "Vožnja v teku", style = MaterialTheme.typography.titleLarge)
                Text(trip.purpose)
                if (trip.description.isNotBlank()) Text(trip.description, style = MaterialTheme.typography.bodyMedium)
            }

            FitText(formatKm(trip.distanceMeters), MaterialTheme.typography.displayLarge)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Metric("Začetek", formatTime(trip.startTime), Modifier.weight(1f))
                Metric("Čas", formatDuration(now - trip.startTime), Modifier.weight(1f))
                Metric("Kilometrina", formatMoney(tripCompensation(trip)), Modifier.weight(1f))
            }

            if (!recoveryRequired && !waiting) GpsHealthRow(diagnostics, elapsedRealtimeNow)

            Column {
                Text("Odhod", style = MaterialTheme.typography.labelMedium)
                Text(if (waiting) "Ko bo signal dovolj natančen, se bo merjenje razdalje začelo samodejno."
                    else shortLocation(trip.startAddress))
            }
            if (recoveryRequired) Text(
                if (waiting) "Sledenje se je prekinilo pred prvo lokacijo. Nadaljuj čakanje na GPS ali zaključi vožnjo z 0 km."
                else "Sledenje se je prekinilo. Nadaljuješ lahko od trenutne lokacije ali pot zaključiš z zadnjo shranjeno lokacijo.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val solid = ButtonDefaults.buttonColors(containerColor = onBlue, contentColor = MaterialTheme.colorScheme.primary)
            val soft = ButtonDefaults.buttonColors(containerColor = onBlue.copy(alpha = 0.14f), contentColor = onBlue)
            if (expenseCount > 0) Text("Skupaj ${formatMoney(tripTotalCost(trip))}", style = MaterialTheme.typography.titleMedium)
            // The decision comes first after an interruption, so it is visible without scrolling.
            if (recoveryRequired) {
                Button(onClick = onResume, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp), colors = solid, shape = MaterialTheme.shapes.large) {
                    Text("Nadaljuj sledenje", style = MaterialTheme.typography.titleMedium)
                }
                Button(onClick = onFinishRecovered, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = soft, shape = MaterialTheme.shapes.medium) {
                    Text("Zaključi zdaj")
                }
            }
            Button(onClick = onExpenses, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = soft, shape = MaterialTheme.shapes.medium) {
                Text(if (expenseCount == 0) "Dodaj strošek" else "Stroški ${formatMoney(tripAdditionalCosts(trip))} · ${expenseCountLabel(expenseCount)}")
            }
            if (!recoveryRequired) {
                Button(onClick = onStop, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp), colors = solid, shape = MaterialTheme.shapes.large) {
                    Text("Končaj vožnjo", style = MaterialTheme.typography.titleMedium)
                }
            }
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
        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.14f),
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = MaterialTheme.shapes.medium,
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
        FitText(label, MaterialTheme.typography.labelMedium, minSize = 9.sp)
        FitText(value, MaterialTheme.typography.titleMedium, minSize = 10.sp)
    }
}
