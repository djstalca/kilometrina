package si.lukabencina.kilometrina.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import si.lukabencina.kilometrina.data.AppSettings
import si.lukabencina.kilometrina.data.AttachmentSummary
import si.lukabencina.kilometrina.data.ReportExportSnapshot
import android.content.ActivityNotFoundException
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.OutputStream
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.TripKinds

private val reportLocale = Locale.forLanguageTag("sl-SI")

@Composable
fun ReportsScreen(
    trips: List<TripEntity>,
    settings: AppSettings,
    attachments: List<AttachmentSummary>,
    copyAttachment: suspend (AttachmentSummary, OutputStream) -> Unit,
    selectedMonth: YearMonth,
    onMonthChange: (YearMonth) -> Unit,
    expenses: List<si.lukabencina.kilometrina.data.ExpenseEntity> = emptyList(),
    loadPackageSnapshot: (suspend () -> ReportExportSnapshot)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    var savedFile by remember { mutableStateOf<String?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }
    var chooseClient by remember { mutableStateOf(emptyList<MailClient>()) }
    var preparingMail by remember { mutableStateOf(false) }

    val completedTrips = remember(trips) { trips.filter { it.endTime != null } }
    val monthTrips = remember(completedTrips, selectedMonth) {
        completedTrips.filter {
            if (it.tripKind == TripKinds.PRIVATE) return@filter false
            tripMonth(it) == selectedMonth
        }
    }

    suspend fun snapshot() = loadPackageSnapshot?.invoke() ?: ReportExportSnapshot(trips, attachments, expenses)

    fun email(client: MailClient? = null) {
        if (exporting) return
        chooseClient = emptyList()
        exporting = true
        preparingMail = true
        savedFile = null
        scope.launch {
            try {
                val destination = client ?: run {
                    val clients = mailClients(context)
                    if (clients.isEmpty()) {
                        error("Ni e-poštne aplikacije, ki podpira več priponk. PDF in Excel lahko shraniš ločeno.")
                    }
                    if (clients.size > 1) {
                        chooseClient = clients
                        return@launch
                    }
                    clients.single()
                }
                context.startActivity(prepareReportMail(context, destination, selectedMonth, settings, monthTrips))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ActivityNotFoundException) {
                exportError = "E-poštne aplikacije ni bilo mogoče odpreti. PDF in Excel lahko shraniš ločeno."
            } catch (error: Exception) {
                exportError = error.message ?: "Priponk ni bilo mogoče pripraviti."
            } finally {
                preparingMail = false
                exporting = false
            }
        }
    }

    if (chooseClient.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { chooseClient = emptyList() },
            title = { Text("Izberi e-poštno aplikacijo") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    chooseClient.forEach { client ->
                        TextButton(onClick = { email(client) }, modifier = Modifier.fillMaxWidth()) { Text(client.label) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chooseClient = emptyList() }) { Text("Prekliči") } },
        )
    }

    fun export(uri: Uri, label: String, write: suspend (OutputStream) -> Unit) {
        scope.launch {
            exporting = true
            savedFile = null
            try {
                exportToUri(context, uri, write)
                savedFile = label
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                exportError = error.message ?: "Izvoz ni uspel."
            } finally {
                exporting = false
            }
        }
    }
    var selectedStatsYear by rememberSaveable { mutableIntStateOf(YearMonth.now().year) }
    val summary = remember(monthTrips) { ReportCalculator.summarize(monthTrips) }
    val yearStats = remember(completedTrips, selectedStatsYear) {
        StatisticsCalculator.calculate(completedTrips, selectedStatsYear)
    }
    val monthVehicles = remember(monthTrips) {
        monthTrips
            .map { listOf(it.vehicleName, it.registrationPlate).filter(String::isNotBlank).joinToString(" • ") }
            .filter(String::isNotBlank)
            .distinct()
    }

    val csvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri != null) {
            export(uri, "CSV za ${formatMonth(selectedMonth).lowercase()} je shranjen.") { output ->
                output.write("\uFEFF".toByteArray(Charsets.UTF_8))
                output.write(CsvExporter.build(monthTrips, selectedMonth, settings).toByteArray(Charsets.UTF_8))
            }
        }
    }

    val pdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri != null) {
            export(uri, "PDF za ${formatMonth(selectedMonth).lowercase()} je shranjen.") { output ->
                PdfReportExporter.write(output, monthTrips, selectedMonth, settings)
            }
        }
    }

    val excelLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(EXCEL_MIME),
    ) { uri ->
        if (uri != null) {
            export(uri, "Excel za ${formatMonth(selectedMonth).lowercase()} je shranjen.") { output ->
                ExcelExporter.write(output, monthTrips, selectedMonth, settings)
            }
        }
    }

    val packageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            export(uri, "Paket za ${formatMonth(selectedMonth).lowercase()} je shranjen.") { output ->
                val report = snapshot()
                MonthPackageExporter.writeFromRepository(output, report.trips, selectedMonth, settings,
                    report.attachments, copyAttachment, report.expenses)
            }
        }
    }

    exportError?.let { message ->
        AlertDialog(
            onDismissRequest = { exportError = null },
            title = { Text("Izvoz ni uspel") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { exportError = null }) { Text("Zapri") } },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Poročila") }

        // The monthly report is the usual task here; yearly statistics follow below.
        item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.extraLarge) {
                Column(modifier = Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MonthPicker(selectedMonth) {
                        if (!exporting) {
                            savedFile = null
                            onMonthChange(it)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        MetricText("Vožnje", summary.tripCount.toString(), Modifier.weight(1f))
                        MetricText("Kilometri", String.format(reportLocale, "%.1f km", summary.distanceKm), Modifier.weight(1f))
                        MetricText("Kilometrina", formatMoney(summary.mileageAmount), Modifier.weight(1f))
                    }
                    HorizontalDivider()
                    CostLine("Parkirnine", summary.parkingAmount)
                    CostLine("Cestnine", summary.tollsAmount)
                    CostLine("Skupaj povračilo", summary.totalAmount, emphasized = true)

                    Button(
                        onClick = { email() },
                        enabled = monthTrips.isNotEmpty() && !exporting,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Icon(Icons.Outlined.Email, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (preparingMail) "Pripravljam priponki …" else "Pripravi e-pošto (PDF + Excel)")
                    }
                    FilledTonalButton(
                        onClick = { packageLauncher.launch("kilometrina-${selectedMonth}-oddaja.zip") },
                        enabled = monthTrips.isNotEmpty() && !exporting,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Icon(Icons.Outlined.Archive, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (exporting && !preparingMail) "Pripravljam …" else "Shrani paket ZIP")
                    }
                    Text(
                        if (monthTrips.isEmpty()) "V izbranem mesecu še ni zaključenih službenih voženj."
                        else savedFile ?: "ZIP vključuje tudi račune in druge priloge.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (savedFile != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { pdfLauncher.launch("kilometrina-${selectedMonth}.pdf") },
                            enabled = monthTrips.isNotEmpty() && !exporting,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("PDF")
                        }
                        OutlinedButton(
                            onClick = { excelLauncher.launch("kilometrina-${selectedMonth}.xlsx") },
                            enabled = monthTrips.isNotEmpty() && !exporting,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Excel")
                        }
                        OutlinedButton(
                            onClick = { csvLauncher.launch("kilometrina-${selectedMonth}.csv") },
                            enabled = monthTrips.isNotEmpty() && !exporting,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("CSV")
                        }
                    }
                }
            }
        }

        item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Podatki na poročilu", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    InfoLine("Voznik", settings.driverName)
                    InfoLine("Podjetje", settings.companyName)
                    InfoLine("Vozila", monthVehicles.joinToString("\n"))
                    if (settings.driverName.isBlank()) {
                        Text(
                            "V Nastavitvah dopolni ime voznika.",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (monthTrips.isNotEmpty() && monthVehicles.isEmpty()) {
                        Text(
                            "Nekatere stare vožnje nimajo zapisanega vozila. Po želji jih lahko dopolniš z urejanjem vožnje.",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        item {
            Text("Letni pregled", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }

        item {
            YearStatisticsCard(
                statistics = yearStats,
                onPreviousYear = { selectedStatsYear -= 1 },
                onNextYear = { selectedStatsYear += 1 },
                nextEnabled = selectedStatsYear < YearMonth.now().year,
            )
        }

        if (yearStats.topRoutes.isNotEmpty()) {
            item {
                StatisticsList("Najpogostejše relacije", yearStats.topRoutes.map {
                    Triple(it.route, "${tripCountLabel(it.tripCount)} • ${formatKm(it.distanceKm * 1000.0)}", it.totalAmount)
                })
            }
        }

        if (yearStats.vehicles.isNotEmpty()) {
            item {
                StatisticsList("Po vozilih", yearStats.vehicles.map {
                    Triple(it.vehicle, "${tripCountLabel(it.tripCount)} • ${formatKm(it.distanceKm * 1000.0)}", it.totalAmount)
                })
            }
        }
    }
}

@Composable
private fun StatisticsList(title: String, rows: List<Triple<String, String, Double>>) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            rows.forEach { (name, detail, amount) ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(name, fontWeight = FontWeight.Medium)
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(formatMoney(amount), fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun YearStatisticsCard(
    statistics: YearStatistics,
    onPreviousYear: () -> Unit,
    onNextYear: () -> Unit,
    nextEnabled: Boolean,
) {
    val maxKm = statistics.months.maxOfOrNull { it.distanceKm }?.coerceAtLeast(1.0) ?: 1.0
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.extraLarge) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPreviousYear) {
                    Icon(Icons.Outlined.ChevronLeft, contentDescription = "Prejšnje leto")
                }
                Text(statistics.year.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onNextYear, enabled = nextEnabled) {
                    Icon(Icons.Outlined.ChevronRight, contentDescription = "Naslednje leto")
                }
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                MetricText("Vožnje", statistics.tripCount.toString(), Modifier.weight(1f))
                MetricText("Kilometri", String.format(reportLocale, "%.0f km", statistics.distanceKm), Modifier.weight(1f))
                MetricText("Skupaj", formatMoney(statistics.totalAmount), Modifier.weight(1f))
            }

            HorizontalDivider()
            Text("Kilometri po mesecih", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().height(120.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                statistics.months.forEach { month ->
                    val ratio = (month.distanceKm / maxKm).coerceIn(0.0, 1.0)
                    val barHeight = if (month.distanceKm <= 0.0) 3.dp else (12 + 72 * ratio).dp
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Box(
                            Modifier
                                .width(12.dp)
                                .height(barHeight)
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)),
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            java.time.Month.of(month.month)
                                .getDisplayName(TextStyle.NARROW, reportLocale)
                                .uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            CostLine("Kilometrina", statistics.mileageAmount)
            CostLine("Dodatni stroški", statistics.additionalCosts)
            CostLine("Skupaj leto", statistics.totalAmount, emphasized = true)
        }
    }
}
