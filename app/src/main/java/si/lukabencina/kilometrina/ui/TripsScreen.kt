package si.lukabencina.kilometrina.ui

import kotlinx.coroutines.delay
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import si.lukabencina.kilometrina.data.AttachmentSummary
import si.lukabencina.kilometrina.data.AppSettings
import si.lukabencina.kilometrina.data.AttachmentInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import si.lukabencina.kilometrina.data.SavedPlace
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.TripKinds
import si.lukabencina.kilometrina.data.TripRouteCodec
import si.lukabencina.kilometrina.data.routeStops
import si.lukabencina.kilometrina.data.TripRules
import si.lukabencina.kilometrina.data.Vehicle
import si.lukabencina.kilometrina.data.VehicleState

private val slLocale = Locale.forLanguageTag("sl-SI")
private val dateTimeFormatter = DateTimeFormatter.ofPattern("d. M. yyyy • HH:mm", slLocale)

@Composable
fun TripsScreen(
    trips: List<TripEntity>,
    defaultRatePerKm: Double,
    savedPlaces: List<SavedPlace>,
    recentLocations: List<String>,
    vehicleState: VehicleState,
    attachments: List<AttachmentSummary>,
    onDeleteTrip: (Long) -> Unit,
    onUpdateTrip: (TripEntity) -> Unit,
    onAddManualTrip: (TripEntity) -> Unit,
    onAddAttachment: suspend (Long, String, String, ByteArray) -> Unit,
    copyAttachment: suspend (AttachmentSummary, OutputStream) -> Unit,
    selectedMonth: YearMonth,
    onMonthChange: (YearMonth) -> Unit,
    settings: AppSettings,
    onOpenExpenses: (Long) -> Unit = {},
    initialEditTripId: Long? = null,
    onInitialEditConsumed: () -> Unit = {},
    detailViewModel: TripDetailViewModel = viewModel(),
) {
    val context = LocalContext.current
    val routeState by detailViewModel.state.collectAsStateWithLifecycle()
    val completedTrips = remember(trips) { trips.filter { it.endTime != null } }
    val monthTrips = remember(completedTrips, selectedMonth) {
        completedTrips.filter { tripMonth(it) == selectedMonth }
    }
    val businessMonthTrips = remember(monthTrips) { monthTrips.filter { it.tripKind != TripKinds.PRIVATE } }
    val summary = remember(businessMonthTrips) { ReportCalculator.summarize(businessMonthTrips) }
    var deleteCandidate by remember { mutableStateOf<TripEntity?>(null) }
    // Only ids are kept, so the dialogs survive rotation and always show the current record.
    var editTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    var detailTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    val editCandidate = completedTrips.firstOrNull { it.id == editTripId }
    val detailCandidate = completedTrips.firstOrNull { it.id == detailTripId }
    var showManualDialog by rememberSaveable { mutableStateOf(false) }
    var attachmentTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var errorTitle by remember { mutableStateOf("") }
    var attachmentError by remember { mutableStateOf<String?>(null) }
    var importingAttachment by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(initialEditTripId, completedTrips) {
        val tripId = initialEditTripId ?: return@LaunchedEffect
        completedTrips.firstOrNull { it.id == tripId }?.let { trip ->
            onMonthChange(tripMonth(trip))
            editTripId = trip.id
            onInitialEditConsumed()
        }
    }

    LaunchedEffect(detailCandidate?.id) {
        detailCandidate?.let { detailViewModel.load(it.id) }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                exporting = true
                try {
                    exportToUri(context, uri) { output ->
                        output.write(("\uFEFF" + CsvExporter.build(businessMonthTrips, selectedMonth, settings)).toByteArray(Charsets.UTF_8))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    errorTitle = "Izvoz ni uspel"
                    attachmentError = error.message ?: "Datoteke ni bilo mogoče shraniti."
                } finally {
                    exporting = false
                }
            }
        }
    }

    val attachmentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val tripId = attachmentTripId
        attachmentTripId = null
        if (uri != null && tripId != null) {
            scope.launch {
                importingAttachment = true
                try {
                    withContext(Dispatchers.IO) {
                        val mime = context.contentResolver.getType(uri).orEmpty()
                        val name = attachmentDisplayName(context, uri)
                        val bytes = context.contentResolver.openInputStream(uri)?.use(AttachmentInput::read)
                            ?: error("Priloge ni bilo mogoče prebrati.")
                        onAddAttachment(tripId, name, mime, bytes)
                    }
                    if (detailTripId == tripId) detailViewModel.load(tripId, force = true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    errorTitle = "Priloge ni bilo mogoče dodati"
                    attachmentError = error.message ?: "Dodajanje priloge ni uspelo."
                } finally {
                    importingAttachment = false
                }
            }
        }
    }

    fun requestAttachment(tripId: Long) {
        if (importingAttachment) return
        attachmentTripId = tripId
        attachmentLauncher.launch(arrayOf("image/*", "application/pdf"))
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader("Vožnje") {
                IconButton(
                    onClick = { exportLauncher.launch("kilometrina-${selectedMonth}.csv") },
                    enabled = businessMonthTrips.isNotEmpty() && !exporting,
                ) {
                    Icon(Icons.Outlined.FileDownload, contentDescription = "Izvozi izbrani mesec")
                }
                FilledTonalButton(
                    onClick = { showManualDialog = true },
                    contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Dodaj")
                }
            }
        }

        item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.extraLarge) {
                Column(modifier = Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MonthPicker(selectedMonth, onMonthChange)
                    Row(modifier = Modifier.fillMaxWidth()) {
                        MetricText("Službene", summary.tripCount.toString(), Modifier.weight(1f))
                        MetricText("Kilometri", formatKm(summary.distanceKm * 1000.0), Modifier.weight(1f))
                        MetricText("Skupaj", formatMoney(summary.totalAmount), Modifier.weight(1f))
                    }
                    val extras = summary.parkingAmount + summary.tollsAmount
                    if (extras > 0.0) {
                        Text(
                            "${formatMoney(summary.mileageAmount)} kilometrina + ${formatMoney(extras)} stroški",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (monthTrips.isEmpty()) {
            item {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("V tem mesecu še ni voženj", fontWeight = FontWeight.SemiBold)
                        Text("Začni GPS vožnjo na zavihku Domov ali jo dodaj ročno.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(onClick = { showManualDialog = true }) { Text("Dodaj ročno") }
                    }
                }
            }
        } else {
            items(monthTrips, key = { it.id }) { trip ->
                TripRow(
                    trip = trip,
                    attachmentCount = attachments.count { it.tripId == trip.id },
                    onOpen = { detailTripId = trip.id },
                    onEdit = { editTripId = trip.id },
                    onExpenses = { onOpenExpenses(trip.id) },
                    onAttach = { requestAttachment(trip.id) },
                    onDelete = { deleteCandidate = trip },
                )
            }
        }
    }

    attachmentError?.let { message ->
        AlertDialog(
            onDismissRequest = { attachmentError = null },
            title = { Text(errorTitle) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { attachmentError = null }) { Text("Zapri") } },
        )
    }

    if (showManualDialog) {
        ManualTripDialog(
            defaultRatePerKm = defaultRatePerKm,
            savedPlaces = savedPlaces,
            recentLocations = recentLocations,
            vehicleState = vehicleState,
            onDismiss = { showManualDialog = false },
            onSave = {
                onAddManualTrip(it)
                showManualDialog = false
                onMonthChange(tripMonth(it))
            },
        )
    }

    editCandidate?.let { trip ->
        EditTripDialog(
            trip = trip,
            savedPlaces = savedPlaces,
            recentLocations = recentLocations,
            vehicleState = vehicleState,
            onDismiss = { editTripId = null },
            onExpenses = { onOpenExpenses(trip.id) },
            onSave = {
                onUpdateTrip(it)
                editTripId = null
                onMonthChange(tripMonth(it))
            },
        )
    }

    detailCandidate?.let { trip ->
        TripDetailDialog(
            trip = trip,
            routeState = routeState,
            onDeleteAttachment = detailViewModel::deleteAttachment,
            onDismiss = {
                detailTripId = null
                detailViewModel.clear()
            },
            onEdit = {
                detailTripId = null
                detailViewModel.clear()
                editTripId = trip.id
            },
            onExpenses = { onOpenExpenses(trip.id) },
            onAttach = { requestAttachment(trip.id) },
            onOpenAttachment = { attachment ->
                scope.launch {
                    try {
                        openAttachment(context, attachment, copyAttachment)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        errorTitle = "Priloge ni bilo mogoče odpreti"
                        attachmentError = "Preveri, ali imaš nameščen pregledovalnik za to vrsto datoteke."
                    }
                }
            },
        )
    }

    deleteCandidate?.let { trip ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("Izbrišem vožnjo?") },
            text = { Text("Izbrisane vožnje in njene GPS trase ni mogoče povrniti brez varnostne kopije.") },
            confirmButton = {
                Button(onClick = { onDeleteTrip(trip.id); deleteCandidate = null }) { Text("Izbriši") }
            },
            dismissButton = { TextButton(onClick = { deleteCandidate = null }) { Text("Prekliči") } },
        )
    }
}

@Composable
private fun TripRow(
    trip: TripEntity,
    attachmentCount: Int,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onExpenses: () -> Unit,
    onAttach: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val extras = (trip.parkingCents.toLong() + trip.tollsCents.toLong()) / 100.0
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${formatShortDay(trip.startTime)} • ${formatTime(trip.startTime)}–${trip.endTime?.let(::formatTime).orEmpty()}",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "Možnosti vožnje")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        fun choose(action: () -> Unit) { menuOpen = false; action() }
                        DropdownMenuItem(
                            text = { Text("Uredi vožnjo") },
                            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                            onClick = { choose(onEdit) },
                        )
                        DropdownMenuItem(
                            text = { Text("Dodaj prilogo") },
                            leadingIcon = { Icon(Icons.Outlined.AttachFile, contentDescription = null) },
                            onClick = { choose(onAttach) },
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Izbriši vožnjo") },
                            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                            colors = MenuDefaults.itemColors(
                                textColor = MaterialTheme.colorScheme.error,
                                leadingIconColor = MaterialTheme.colorScheme.error,
                            ),
                            onClick = { choose(onDelete) },
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(formatTripRoute(trip), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(trip.purpose, trip.description).filter { it.isNotBlank() }.joinToString(" • "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val details = buildList {
                    if (trip.tripKind == TripKinds.PRIVATE) add("Zasebna")
                    if (trip.registrationPlate.isNotBlank()) add(trip.registrationPlate)
                    if (attachmentCount > 0) add(attachmentCountLabel(attachmentCount))
                }
                if (details.isNotEmpty()) {
                    Text(details.joinToString(" • "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onExpenses, contentPadding = PaddingValues(0.dp)) {
                        Text(if (extras > 0.0) "Stroški ${formatMoney(extras)}" else "Dodaj strošek")
                    }
                    Spacer(Modifier.weight(1f))
                    Text(formatKm(trip.distanceMeters), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Text(formatMoney(tripTotalCost(trip)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun ManualTripDialog(
    defaultRatePerKm: Double,
    savedPlaces: List<SavedPlace>,
    recentLocations: List<String>,
    vehicleState: VehicleState,
    onDismiss: () -> Unit,
    onSave: (TripEntity) -> Unit,
) {
    val now = rememberSaveable { LocalDateTime.now().withSecond(0).withNano(0) }
    var startDateTime by rememberSaveable { mutableStateOf(now.minusHours(1)) }
    var endDateTime by rememberSaveable { mutableStateOf(now) }
    var purpose by rememberSaveable { mutableStateOf("Službena pot") }
    var description by rememberSaveable { mutableStateOf("") }
    var tripKind by rememberSaveable { mutableStateOf(TripKinds.BUSINESS) }
    var startAddress by rememberSaveable { mutableStateOf("") }
    var endAddress by rememberSaveable { mutableStateOf("") }
    var routeStops by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var distanceKm by rememberSaveable { mutableStateOf("") }
    var ratePerKm by rememberSaveable { mutableStateOf(decimalInput(defaultRatePerKm, 2)) }
    var parking by rememberSaveable { mutableStateOf("") }
    var tolls by rememberSaveable { mutableStateOf("") }
    var selectedVehicleId by rememberSaveable { mutableStateOf(vehicleState.defaultVehicle?.id.orEmpty()) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }

    val dirty = startDateTime != now.minusHours(1) || endDateTime != now || purpose != "Službena pot" ||
        listOf(description, startAddress, endAddress, distanceKm, parking, tolls).any { it.isNotBlank() } || routeStops.isNotEmpty()

    TripEditorDialog(
        title = "Dodaj vožnjo",
        confirmLabel = "Dodaj",
        dirty = dirty,
        errorMessage = errorMessage,
        onDismiss = onDismiss,
        onConfirm = {
            val values = validateForm(startDateTime, endDateTime, distanceKm, ratePerKm, parking, tolls)
            if (values == null) {
                errorMessage = formError(startDateTime, endDateTime, distanceKm, ratePerKm)
                return@TripEditorDialog
            }
            val vehicle = vehicleState.vehicles.firstOrNull { it.id == selectedVehicleId }
            onSave(
                TripEntity(
                    startTime = toEpochMillis(startDateTime),
                    endTime = toEpochMillis(endDateTime),
                    startLat = 0.0,
                    startLon = 0.0,
                    startAddress = startAddress.trim().ifBlank { "Lokacija ni na voljo" },
                    endAddress = endAddress.trim().ifBlank { "Lokacija ni na voljo" },
                    distanceMeters = values.distanceKm * 1000.0,
                    purpose = purpose.trim().ifBlank { "Službena pot" },
                    description = description.trim(),
                    routeStopsJson = TripRouteCodec.encode(routeStops),
                    ratePerKm = values.ratePerKm,
                    parkingCents = (values.parking * 100.0).roundToInt(),
                    tollsCents = (values.tolls * 100.0).roundToInt(),
                    vehicleId = vehicle?.id.orEmpty(),
                    vehicleName = vehicle?.name.orEmpty(),
                    registrationPlate = vehicle?.registrationPlate.orEmpty(),
                    tripKind = tripKind,
                ),
            )
        },
    ) {
        TripFormFields(
            tripKind = tripKind,
            onTripKindChange = { tripKind = it },
            purpose = purpose,
            onPurposeChange = { purpose = it },
            description = description,
            onDescriptionChange = { description = it },
            startAddress = startAddress,
            onStartAddressChange = { startAddress = it },
            endAddress = endAddress,
            onEndAddressChange = { endAddress = it },
            routeStops = routeStops,
            onRouteStopsChange = { routeStops = it },
            savedPlaces = savedPlaces,
            recentLocations = recentLocations,
            onEndSavedPlace = {
                endAddress = it.address
                if (it.defaultPurpose.isNotBlank() && purpose.equals("Službena pot", ignoreCase = true)) {
                    purpose = it.defaultPurpose
                }
            },
            startDateTime = startDateTime,
            onStartDateTimeChange = { startDateTime = it },
            endDateTime = endDateTime,
            onEndDateTimeChange = { endDateTime = it },
            distanceKm = distanceKm,
            onDistanceKmChange = { distanceKm = it },
            ratePerKm = ratePerKm,
            onRatePerKmChange = { ratePerKm = it },
            parking = parking,
            onParkingChange = { parking = it },
            tolls = tolls,
            onTollsChange = { tolls = it },
            vehicles = vehicleState.vehicles,
            selectedVehicleId = selectedVehicleId,
            onVehicleSelected = { selectedVehicleId = it },
        )
    }
}

@Composable
internal fun EditTripDialog(
    trip: TripEntity,
    savedPlaces: List<SavedPlace>,
    recentLocations: List<String>,
    vehicleState: VehicleState,
    onDismiss: () -> Unit,
    onSave: (TripEntity) -> Unit,
    onExpenses: () -> Unit = {},
) {
    var startDateTime by rememberSaveable(trip.id) { mutableStateOf(fromEpochMillis(trip.startTime)) }
    var endDateTime by rememberSaveable(trip.id) { mutableStateOf(fromEpochMillis(requireNotNull(trip.endTime))) }
    var purpose by rememberSaveable(trip.id) { mutableStateOf(trip.purpose) }
    var description by rememberSaveable(trip.id) { mutableStateOf(trip.description) }
    var tripKind by rememberSaveable(trip.id) { mutableStateOf(trip.tripKind) }
    var startAddress by rememberSaveable(trip.id) { mutableStateOf(trip.startAddress) }
    var endAddress by rememberSaveable(trip.id) { mutableStateOf(trip.endAddress.orEmpty()) }
    var routeStops by rememberSaveable(trip.id) { mutableStateOf(trip.routeStops()) }
    var distanceChanged by rememberSaveable(trip.id) { mutableStateOf(false) }
    var rateChanged by rememberSaveable(trip.id) { mutableStateOf(false) }
    var distanceKm by rememberSaveable(trip.id) { mutableStateOf(decimalInput(trip.distanceMeters / 1000.0, 1)) }
    var ratePerKm by rememberSaveable(trip.id) { mutableStateOf(decimalInput(trip.ratePerKm, 2)) }
    var parking by rememberSaveable(trip.id) { mutableStateOf(decimalInput(trip.parkingCents / 100.0, 2)) }
    var tolls by rememberSaveable(trip.id) { mutableStateOf(decimalInput(trip.tollsCents / 100.0, 2)) }
    val snapshotVehicle = remember(trip.id, vehicleState.vehicles) {
        if ((trip.vehicleName.isNotBlank() || trip.registrationPlate.isNotBlank()) && vehicleState.vehicles.none {
                it.id == trip.vehicleId && it.name == trip.vehicleName && it.registrationPlate == trip.registrationPlate
            }) {
            val localId = generateSequence("snapshot-${trip.id}") { "$it#" }
                .first { candidate -> vehicleState.vehicles.none { it.id == candidate } }
            Vehicle(id = localId, name = trip.vehicleName, registrationPlate = trip.registrationPlate)
        } else null
    }
    val vehicleOptions = remember(vehicleState.vehicles, snapshotVehicle) {
        buildList { snapshotVehicle?.let(::add); addAll(vehicleState.vehicles) }.distinctBy { it.id }
    }
    var selectedVehicleId by rememberSaveable(trip.id) { mutableStateOf(snapshotVehicle?.id ?: trip.vehicleId) }
    var vehicleChanged by rememberSaveable(trip.id) { mutableStateOf(false) }
    var errorMessage by rememberSaveable(trip.id) { mutableStateOf<String?>(null) }

    val dirty = startDateTime != fromEpochMillis(trip.startTime) || endDateTime != fromEpochMillis(requireNotNull(trip.endTime)) ||
        purpose != trip.purpose || description != trip.description || tripKind != trip.tripKind ||
        startAddress != trip.startAddress || endAddress != trip.endAddress.orEmpty() || routeStops != trip.routeStops() ||
        distanceChanged || rateChanged || vehicleChanged

    TripEditorDialog(
        title = "Uredi vožnjo",
        confirmLabel = "Shrani",
        dirty = dirty,
        errorMessage = errorMessage,
        onDismiss = onDismiss,
        onConfirm = {
            val values = validateForm(startDateTime, endDateTime, distanceKm, ratePerKm, parking, tolls)
            if (values == null) {
                errorMessage = formError(startDateTime, endDateTime, distanceKm, ratePerKm)
                return@TripEditorDialog
            }
            val vehicle = vehicleOptions.firstOrNull { it.id == selectedVehicleId }
            onSave(
                trip.copy(
                    startTime = toEpochMillis(startDateTime),
                    endTime = toEpochMillis(endDateTime),
                    purpose = purpose.trim().ifBlank { "Službena pot" },
                    description = description.trim(),
                    routeStopsJson = TripRouteCodec.encode(routeStops),
                    startAddress = startAddress.trim().ifBlank { "Lokacija ni na voljo" },
                    endAddress = endAddress.trim().ifBlank { "Lokacija ni na voljo" },
                    distanceMeters = if (distanceChanged) values.distanceKm * 1000.0 else trip.distanceMeters,
                    ratePerKm = if (rateChanged) values.ratePerKm else trip.ratePerKm,
                    parkingCents = (values.parking * 100.0).roundToInt(),
                    tollsCents = (values.tolls * 100.0).roundToInt(),
                    vehicleId = if (!vehicleChanged || selectedVehicleId == snapshotVehicle?.id) trip.vehicleId else vehicle?.id.orEmpty(),
                    vehicleName = if (!vehicleChanged || selectedVehicleId == snapshotVehicle?.id) trip.vehicleName else vehicle?.name.orEmpty(),
                    registrationPlate = if (!vehicleChanged || selectedVehicleId == snapshotVehicle?.id) trip.registrationPlate else vehicle?.registrationPlate.orEmpty(),
                    tripKind = tripKind,
                ),
            )
        },
    ) {
        TripFormFields(
            tripKind = tripKind,
            onTripKindChange = { tripKind = it },
            purpose = purpose,
            onPurposeChange = { purpose = it },
            description = description,
            onDescriptionChange = { description = it },
            startAddress = startAddress,
            onStartAddressChange = { startAddress = it },
            endAddress = endAddress,
            onEndAddressChange = { endAddress = it },
            routeStops = routeStops,
            onRouteStopsChange = { routeStops = it },
            savedPlaces = savedPlaces,
            recentLocations = recentLocations,
            onEndSavedPlace = {
                endAddress = it.address
                if (it.defaultPurpose.isNotBlank() && purpose.equals("Službena pot", ignoreCase = true)) {
                    purpose = it.defaultPurpose
                }
            },
            startDateTime = startDateTime,
            onStartDateTimeChange = { startDateTime = it },
            endDateTime = endDateTime,
            onEndDateTimeChange = { endDateTime = it },
            distanceKm = distanceKm,
            onDistanceKmChange = { distanceKm = it; distanceChanged = true },
            ratePerKm = ratePerKm,
            onRatePerKmChange = { ratePerKm = it; rateChanged = true },
            costs = {
                CostLine("Stroški", (trip.parkingCents.toLong() + trip.tollsCents.toLong()) / 100.0)
                OutlinedButton(onClick = onExpenses, modifier = Modifier.fillMaxWidth()) {
                    Text(if (trip.parkingCents + trip.tollsCents > 0) "Uredi stroške" else "Dodaj strošek")
                }
            },
            parking = parking,
            onParkingChange = { parking = it },
            tolls = tolls,
            onTollsChange = { tolls = it },
            vehicles = vehicleOptions,
            selectedVehicleId = selectedVehicleId,
            onVehicleSelected = { selectedVehicleId = it; vehicleChanged = true },
        )
    }
}

@Composable
private fun TripEditorDialog(
    title: String,
    confirmLabel: String,
    dirty: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable () -> Unit,
) {
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    fun requestClose() {
        if (dirty) confirmDiscard = true else onDismiss()
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Zavržem spremembe?") },
            text = { Text("Vneseni podatki še niso shranjeni.") },
            confirmButton = { Button(onClick = { confirmDiscard = false; onDismiss() }) { Text("Zavrzi") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Nadaljuj urejanje") } },
        )
    }
    Dialog(
        onDismissRequest = ::requestClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
        ) {
            Column {
                Text(
                    title,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                HorizontalDivider()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    content()
                }
                HorizontalDivider()
                errorMessage?.let {
                    Text(
                        it,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = ::requestClose) { Text("Prekliči") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onConfirm) { Text(confirmLabel) }
                }
            }
        }
    }
}

@Composable
private fun TripFormFields(
    tripKind: String,
    onTripKindChange: (String) -> Unit,
    purpose: String,
    onPurposeChange: (String) -> Unit,
    description: String,
    onDescriptionChange: (String) -> Unit,
    startAddress: String,
    onStartAddressChange: (String) -> Unit,
    endAddress: String,
    onEndAddressChange: (String) -> Unit,
    routeStops: List<String>,
    onRouteStopsChange: (List<String>) -> Unit,
    savedPlaces: List<SavedPlace>,
    recentLocations: List<String>,
    onEndSavedPlace: (SavedPlace) -> Unit,
    startDateTime: LocalDateTime,
    onStartDateTimeChange: (LocalDateTime) -> Unit,
    endDateTime: LocalDateTime,
    onEndDateTimeChange: (LocalDateTime) -> Unit,
    distanceKm: String,
    onDistanceKmChange: (String) -> Unit,
    ratePerKm: String,
    onRatePerKmChange: (String) -> Unit,
    parking: String,
    onParkingChange: (String) -> Unit,
    costs: (@Composable () -> Unit)? = null,
    tolls: String,
    onTollsChange: (String) -> Unit,
    vehicles: List<Vehicle>,
    selectedVehicleId: String,
    onVehicleSelected: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = tripKind == TripKinds.BUSINESS,
                onClick = { onTripKindChange(TripKinds.BUSINESS) },
                label = { Text("Službena") },
            )
            FilterChip(
                selected = tripKind == TripKinds.PRIVATE,
                onClick = { onTripKindChange(TripKinds.PRIVATE) },
                label = { Text("Zasebna") },
            )
        }

        DateTimeField("Odhod", startDateTime, onStartDateTimeChange)
        DateTimeField("Prihod", endDateTime, onEndDateTimeChange)

        OutlinedTextField(
            value = purpose,
            onValueChange = { onPurposeChange(it.take(200)) },
            label = { Text("Namen poti") },
            supportingText = { Text("Razlog službene poti, npr. servis, montaža ali obisk stranke.") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = description,
            onValueChange = { onDescriptionChange(it.take(500)) },
            label = { Text("Opis vožnje") },
            supportingText = { Text("Kratek opis, kaj si na tej vožnji opravil.") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
        )

        Text("Relacija", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        LocationField(
            label = "Lokacija odhoda",
            value = startAddress,
            onValueChange = onStartAddressChange,
            savedPlaces = savedPlaces,
            recentLocations = recentLocations,
        )

        routeStops.forEachIndexed { index, stop ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    LocationField(
                        label = "Postanek ${index + 1}",
                        value = stop,
                        onValueChange = { value ->
                            onRouteStopsChange(routeStops.toMutableList().also { it[index] = value })
                        },
                        savedPlaces = savedPlaces,
                        recentLocations = recentLocations,
                    )
                }
                Column {
                    IconButton(
                        onClick = {
                            val updated = routeStops.toMutableList()
                            val item = updated.removeAt(index)
                            updated.add(index - 1, item)
                            onRouteStopsChange(updated)
                        },
                        enabled = index > 0,
                    ) {
                        Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Premakni postanek gor")
                    }
                    IconButton(
                        onClick = {
                            val updated = routeStops.toMutableList()
                            val item = updated.removeAt(index)
                            updated.add(index + 1, item)
                            onRouteStopsChange(updated)
                        },
                        enabled = index < routeStops.lastIndex,
                    ) {
                        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Premakni postanek dol")
                    }
                    IconButton(
                        onClick = { onRouteStopsChange(routeStops.toMutableList().also { it.removeAt(index) }) },
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Odstrani postanek")
                    }
                }
            }
        }

        OutlinedButton(
            onClick = { onRouteStopsChange(routeStops + "") },
            enabled = routeStops.size < TripRouteCodec.MAX_STOPS,
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Dodaj postanek")
        }

        LocationField(
            label = "Lokacija prihoda",
            value = endAddress,
            onValueChange = onEndAddressChange,
            savedPlaces = savedPlaces,
            recentLocations = recentLocations,
            onSavedPlace = onEndSavedPlace,
        )

        Text("Vozilo", style = MaterialTheme.typography.labelLarge)
        if (vehicles.isEmpty()) {
            Text(
                "Ni dodanega vozila. Dodaš ga lahko v Nastavitvah.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vehicles, key = { it.id }) { vehicle ->
                    FilterChip(
                        selected = vehicle.id == selectedVehicleId,
                        onClick = { onVehicleSelected(vehicle.id) },
                        label = { Text(if (vehicle.registrationPlate.isBlank()) vehicle.name else "${vehicle.name} • ${vehicle.registrationPlate}") },
                    )
                }
            }
        }

        OutlinedTextField(value = distanceKm, onValueChange = onDistanceKmChange, label = { Text("Kilometri") }, suffix = { Text("km") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = ratePerKm, onValueChange = onRatePerKmChange, label = { Text("Postavka") }, suffix = { Text("€/km") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(), singleLine = true)
        // An existing trip has itemised costs with receipts, so its totals are not typed in here.
        if (costs != null) costs() else {
            OutlinedTextField(value = parking, onValueChange = onParkingChange, label = { Text("Parkirnina") }, suffix = { Text("€") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = tolls, onValueChange = onTollsChange, label = { Text("Cestnina") }, suffix = { Text("€") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
    }
}

@Composable
private fun LocationField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    savedPlaces: List<SavedPlace>,
    recentLocations: List<String>,
    onSavedPlace: (SavedPlace) -> Unit = { onValueChange(it.address) },
) {
    var focused by remember { mutableStateOf(false) }
    val visibility = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) {
        if (focused) {
            // Wait for the keyboard, then keep the suggestions below the field visible as well.
            delay(400)
            visibility.bringIntoView()
        }
    }
    Column(Modifier.bringIntoViewRequester(visibility), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { onValueChange(it.take(TripRouteCodec.MAX_ADDRESS_LENGTH)) },
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            singleLine = true,
        )
        if (focused) {
            QuickLocationRow(
                query = value,
                savedPlaces = savedPlaces,
                recentLocations = recentLocations,
                onSavedPlace = onSavedPlace,
                onRecentLocation = onValueChange,
            )
        }
    }
}

@Composable
private fun QuickLocationRow(
    query: String,
    savedPlaces: List<SavedPlace>,
    recentLocations: List<String>,
    onSavedPlace: (SavedPlace) -> Unit,
    onRecentLocation: (String) -> Unit,
) {
    val normalizedQuery = query.trim().lowercase()
    val saved = remember(savedPlaces, normalizedQuery) {
        savedPlaces
            .filter {
                normalizedQuery.isBlank() ||
                    it.name.lowercase().contains(normalizedQuery) ||
                    it.address.lowercase().contains(normalizedQuery)
            }
            .take(5)
    }
    val savedAddresses = remember(savedPlaces) { savedPlaces.map { it.address.trim().lowercase() }.toSet() }
    val recent = remember(recentLocations, savedAddresses, normalizedQuery) {
        recentLocations
            .map(String::trim)
            .filter { it.isNotBlank() && !isRawCoordinateLocation(it) }
            .filterNot { it.lowercase() in savedAddresses }
            .filter { normalizedQuery.isBlank() || it.lowercase().contains(normalizedQuery) }
            .distinct()
            .take(5)
    }
    if (saved.isEmpty() && recent.isEmpty()) return

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(saved, key = { "saved-${it.id}" }) { place ->
            SuggestionChip(onClick = { onSavedPlace(place) }, label = { Text(place.name) })
        }
        items(recent, key = { "recent-$it" }) { address ->
            SuggestionChip(onClick = { onRecentLocation(address) }, label = { Text(shortLocation(address)) })
        }
    }
}

private val rawCoordinateLocation = Regex(
    """^\s*-?\d{1,3}(?:[.,]\d+)?\s*,\s*-?\d{1,3}(?:[.,]\d+)?\s*$""",
)

private fun isRawCoordinateLocation(value: String): Boolean = rawCoordinateLocation.matches(value)

@Composable
private fun DateTimeField(label: String, value: LocalDateTime, onValueChange: (LocalDateTime) -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        OutlinedButton(
            onClick = {
                DatePickerDialog(
                    context,
                    { _, year, month, day ->
                        val selectedDate = LocalDateTime.of(year, month + 1, day, value.hour, value.minute)
                        TimePickerDialog(
                            context,
                            { _, hour, minute -> onValueChange(selectedDate.withHour(hour).withMinute(minute)) },
                            value.hour,
                            value.minute,
                            true,
                        ).show()
                    },
                    value.year,
                    value.monthValue - 1,
                    value.dayOfMonth,
                ).show()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(value.format(dateTimeFormatter)) }
    }
}

private data class ValidatedTripValues(
    val distanceKm: Double,
    val ratePerKm: Double,
    val parking: Double,
    val tolls: Double,
)

private fun validateForm(
    startDateTime: LocalDateTime,
    endDateTime: LocalDateTime,
    distanceKm: String,
    ratePerKm: String,
    parking: String,
    tolls: String,
): ValidatedTripValues? {
    val start = toEpochMillis(startDateTime)
    val end = toEpochMillis(endDateTime)
    if (!TripRules.hasValidTimeRange(start, end)) return null
    val kmValue = parseDecimal(distanceKm)
    val rateValue = parseDecimal(ratePerKm)
    val parkingValue = parseOptionalDecimal(parking)
    val tollsValue = parseOptionalDecimal(tolls)
    if (kmValue == null || rateValue == null || parkingValue == null || tollsValue == null || !TripRules.areValidNumbers(kmValue, rateValue, parkingValue, tollsValue)) return null
    return ValidatedTripValues(kmValue, rateValue, parkingValue, tollsValue)
}

/** Names the field to correct; called only when [validateForm] rejects the values. */
private fun formError(start: LocalDateTime, end: LocalDateTime, distanceKm: String, ratePerKm: String): String = when {
    !TripRules.hasValidTimeRange(toEpochMillis(start), toEpochMillis(end)) -> "Prihod mora biti po odhodu."
    parseDecimal(distanceKm).let { it == null || !it.isFinite() || it < 0.0 } -> "Vnesi prevožene kilometre, npr. 12,5."
    parseDecimal(ratePerKm).let { it == null || !TripRules.isValidRate(it) } -> "Postavka mora biti med 0 in 10 €/km."
    else -> "Preveri zneska parkirnine in cestnine."
}

private fun toEpochMillis(value: LocalDateTime): Long = value.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
private fun fromEpochMillis(value: Long): LocalDateTime = Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).toLocalDateTime()
private fun parseDecimal(value: String): Double? = value.trim().replace(',', '.').toDoubleOrNull()
private fun parseOptionalDecimal(value: String): Double? = if (value.isBlank()) 0.0 else parseDecimal(value)
private fun decimalInput(value: Double, decimals: Int): String = String.format(Locale.US, "%.${decimals}f", value).trimEnd('0').trimEnd('.').replace('.', ',')


private fun attachmentDisplayName(context: android.content.Context, uri: Uri): String {
    return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0)?.take(180) else null
    } ?: uri.lastPathSegment?.takeLast(120) ?: "Priloga"
}
