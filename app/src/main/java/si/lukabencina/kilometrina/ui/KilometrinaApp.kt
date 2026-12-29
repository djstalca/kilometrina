package si.lukabencina.kilometrina.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.YearMonth

private enum class MainTab(val label: String) {
    Home("Domov"),
    Trips("Vožnje"),
    Reports("Poročila"),
    Data("Podatki"),
    Settings("Nastavitve"),
}

@Composable
fun KilometrinaApp(viewModel: HomeViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTabName by rememberSaveable { mutableStateOf(MainTab.Home.name) }
    var expenseTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editTripId by rememberSaveable { mutableStateOf<Long?>(null) }
    val selectedTab = MainTab.valueOf(selectedTabName)
    var selectedMonthValue by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    val selectedMonth = remember(selectedMonthValue) { YearMonth.parse(selectedMonthValue) }
    // Keeps typed text and scroll positions while the user looks at another tab.
    val tabStates = rememberSaveableStateHolder()

    BackHandler(enabled = selectedTab != MainTab.Home) { selectedTabName = MainTab.Home.name }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        MainTab.Home -> Icons.Outlined.Home
                        MainTab.Trips -> Icons.AutoMirrored.Outlined.ReceiptLong
                        MainTab.Reports -> Icons.Outlined.Assessment
                        MainTab.Data -> Icons.Outlined.Storage
                        MainTab.Settings -> Icons.Outlined.Settings
                    }
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTabName = tab.name },
                        icon = { Icon(icon, contentDescription = null) },
                        label = {
                            Text(
                                tab.label,
                                maxLines = 1,
                                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(Modifier.padding(innerPadding)) {
            tabStates.SaveableStateProvider(selectedTab.name) { when (selectedTab) {
                MainTab.Home -> HomeScreen(
                    uiState = uiState,
                    onOpenExpenses = { expenseTripId = it },
                    onStart = viewModel::startTrip,
                    onStop = viewModel::stopTrip,
                    onResumeRecovered = viewModel::resumeRecoveredTrip,
                    onFinishRecovered = viewModel::finishRecoveredTrip,
                    onOpenTrips = {
                        uiState.recentTrip?.let { selectedMonthValue = tripMonth(it).toString() }
                        selectedTabName = MainTab.Trips.name
                    },
                    onOpenCurrentMonth = {
                        selectedMonthValue = YearMonth.now().toString()
                        selectedTabName = MainTab.Trips.name
                    },
                    onSelectVehicle = viewModel::setDefaultVehicle,
                    onConfirmRouteReview = viewModel::confirmRouteReview,
                    onEditRouteReview = { tripId ->
                        editTripId = tripId
                        selectedTabName = MainTab.Trips.name
                    },
                )
                MainTab.Trips -> TripsScreen(
                    settings = uiState.settings,
                    trips = uiState.trips,
                    onOpenExpenses = { expenseTripId = it },
                    defaultRatePerKm = uiState.settings.ratePerKm,
                    savedPlaces = uiState.savedPlaces,
                    recentLocations = uiState.recentLocations,
                    vehicleState = uiState.vehicleState,
                    attachments = uiState.attachments,
                    onDeleteTrip = viewModel::deleteTrip,
                    onUpdateTrip = viewModel::updateTrip,
                    onAddManualTrip = viewModel::addManualTrip,
                    onAddAttachment = viewModel::addAttachment,
                    copyAttachment = viewModel::copyAttachment,
                    selectedMonth = selectedMonth,
                    onMonthChange = { selectedMonthValue = it.toString() },
                    initialEditTripId = editTripId,
                    onInitialEditConsumed = { editTripId = null },
                )
                MainTab.Reports -> ReportsScreen(
                    trips = uiState.trips,
                    settings = uiState.settings,
                    attachments = uiState.attachments,
                    copyAttachment = viewModel::copyAttachment,
                    selectedMonth = selectedMonth,
                    onMonthChange = { selectedMonthValue = it.toString() },
                    expenses = uiState.expenses,
                    loadPackageSnapshot = viewModel::getExportSnapshot,
                )
                MainTab.Data -> BackupScreen(
                    tripCount = uiState.trips.count { it.endTime != null },
                    savedPlaceCount = uiState.savedPlaces.size,
                    attachmentCount = uiState.attachments.size,
                    hasActiveTrip = uiState.activeTrip != null,
                )
                MainTab.Settings -> SettingsScreen(
                    settings = uiState.settings,
                    savedPlaces = uiState.savedPlaces,
                    vehicleState = uiState.vehicleState,
                    onSave = viewModel::saveSettings,
                    onAutoDetectionEnabled = viewModel::setAutoDetectionEnabled,
                    onCalendarIntegrationEnabled = viewModel::setCalendarIntegrationEnabled,
                    onSavePlace = viewModel::savePlace,
                    onDeletePlace = viewModel::deletePlace,
                    onSaveVehicle = viewModel::saveVehicle,
                    onDeleteVehicle = viewModel::deleteVehicle,
                    onSetDefaultVehicle = viewModel::setDefaultVehicle,
                )
            } }
        }
    }
    val expenseTrip = expenseTripId?.let { id -> uiState.trips.firstOrNull { it.id == id } }
    // After a rotation or a return from the camera the screens reopen their own dialogs.
    // Waiting for them keeps the costs on top, where they were opened.
    var expensesReady by remember(expenseTripId) { mutableStateOf(false) }
    LaunchedEffect(expenseTripId, expenseTrip != null) {
        if (expenseTrip != null) {
            repeat(2) { withFrameNanos { } }
            expensesReady = true
        }
    }
    expenseTripId?.takeIf { expensesReady }?.let { tripId ->
        ExpenseManagerDialog(tripId, uiState.expenses, uiState.attachments,
            viewModel::saveExpense, viewModel::deleteExpense, viewModel::addExpenseReceipt,
            onDismiss = { expenseTripId = null }, copyReceipt = viewModel::copyAttachment,
            tripLabel = expenseTrip?.let {
                "${formatShortDay(it.startTime)} • ${if (it.endTime == null) shortLocation(it.startAddress) else formatTripRoute(it)}"
            })
    }

}
