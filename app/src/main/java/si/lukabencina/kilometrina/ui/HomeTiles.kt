package si.lukabencina.kilometrina.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import si.lukabencina.kilometrina.data.LocationPointEntity
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.TripKinds
import si.lukabencina.kilometrina.data.VehicleState

/** Stacks three blocks and gives the free height of the screen to [main], where the thumb rests. */
@Composable
internal fun StretchColumn(
    minHeight: Dp,
    spacing: Dp,
    before: @Composable () -> Unit,
    main: @Composable () -> Unit,
    after: @Composable () -> Unit,
) {
    val blocks = listOf(before, main, after).map<_, @Composable () -> Unit> { block ->
        { Box(propagateMinConstraints = true) { block() } }
    }
    Layout(contents = blocks, modifier = Modifier.fillMaxWidth()) { (top, middle, bottom), constraints ->
        val gap = spacing.roundToPx()
        val loose = constraints.copy(minHeight = 0)
        val first = top.single().measure(loose)
        val last = bottom.single().measure(loose)
        val lastHeight = if (last.height == 0) 0 else last.height + gap
        val free = (minHeight.roundToPx() - first.height - gap - lastHeight).coerceAtLeast(0)
        val centre = middle.single().measure(loose.copy(minHeight = free))
        layout(constraints.maxWidth, first.height + gap + centre.height + lastHeight) {
            first.place(0, 0)
            centre.place(0, first.height + gap)
            last.place(0, first.height + gap + centre.height + gap)
        }
    }
}

@Composable
internal fun ReadyTile(
    purpose: String,
    description: String,
    ratePerKm: Double,
    vehicleState: VehicleState,
    onSelectVehicle: (String) -> Unit,
    locating: Boolean,
    onEditDetails: () -> Unit,
    onStart: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onStart, enabled = !locating, color = colors.primary, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().heightIn(min = 200.dp).padding(20.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.padding(bottom = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (locating) "Začenjam vožnjo …" else "Začni vožnjo",
                        Modifier.weight(1f).padding(end = 12.dp),
                        style = MaterialTheme.typography.displaySmall,
                    )
                    Box(Modifier.size(76.dp).background(colors.onPrimary, CircleShape), contentAlignment = Alignment.Center) {
                        if (locating) CircularProgressIndicator(Modifier.size(32.dp))
                        else Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(44.dp), tint = colors.primary)
                    }
                }
                Text(
                    "Začneš lahko tudi v garaži. Razdalja se meri od prve zanesljive lokacije GPS.",
                    Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            // A missed tap between the two selectors must not start a trip.
            FlowRow(
                Modifier.pointerInput(Unit) { detectTapGestures {} },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.25f) 1 else 2,
            ) {
                Selector(
                    "Namen",
                    listOf(purpose, description).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "Službena pot" },
                    Modifier.weight(1f), onEditDetails,
                )
                var menuOpen by remember { mutableStateOf(false) }
                Box(Modifier.weight(1.1f)) {
                    // The vehicle and rate are stored with the trip, so show them before it starts.
                    Selector(
                        formatRate(ratePerKm),
                        vehicleState.defaultVehicle?.name ?: "Brez vozila",
                        Modifier.fillMaxWidth(),
                    ) { if (vehicleState.vehicles.size > 1) menuOpen = true else onEditDetails() }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        vehicleState.vehicles.forEach { vehicle ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(vehicle.name, fontWeight = FontWeight.SemiBold)
                                        Text(vehicle.registrationPlate, style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant)
                                    }
                                },
                                onClick = { menuOpen = false; onSelectVehicle(vehicle.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Selector(label: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val content = LocalContentColor.current
    Surface(onClick = onClick, modifier = modifier, shape = MaterialTheme.shapes.medium,
        color = content.copy(alpha = 0.14f), contentColor = content) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    value, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = 16.sp, stepSize = 0.5.sp),
                )
            }
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
        }
    }
}

/** Everything that is stored with the next trip; the values are kept as they are typed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripDetailsSheet(
    purpose: String,
    onPurposeChange: (String) -> Unit,
    description: String,
    onDescriptionChange: (String) -> Unit,
    purposeSuggestions: List<Pair<String, String>>,
    ratePerKm: Double,
    vehicleState: VehicleState,
    onSelectVehicle: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Podrobnosti vožnje", style = MaterialTheme.typography.headlineSmall)
            FormField(purpose, { onPurposeChange(it.take(200)) }, "Namen poti", singleLine = true)
            if (purposeSuggestions.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(purposeSuggestions, key = { "${it.first}|${it.second}" }) { suggestion ->
                        SuggestionChip(onClick = { onPurposeChange(suggestion.second) }, label = { Text(suggestion.second) })
                    }
                }
            }
            FormField(description, { onDescriptionChange(it.take(500)) }, "Opis vožnje (neobvezno)",
                placeholder = "Kaj boš na tej vožnji opravil", maxLines = 3)
            Text("Vozilo", style = MaterialTheme.typography.titleMedium)
            if (vehicleState.vehicles.isEmpty()) {
                Text("Vozilo dodaš pod Več → Nastavitve.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vehicleState.vehicles, key = { it.id }) { vehicle ->
                    FilterChip(
                        selected = vehicle.id == vehicleState.defaultVehicle?.id,
                        onClick = { onSelectVehicle(vehicle.id) },
                        label = { Text(listOf(vehicle.name, vehicle.registrationPlate).filter { it.isNotBlank() }.joinToString(" • ")) },
                    )
                }
            }
            Text("Postavka ${formatRate(ratePerKm)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Končano") }
        }
    }
}

/** This month's amount and distance; both open the list of trips. */
@Composable
internal fun MonthTiles(trips: List<TripEntity>, onOpenMonth: () -> Unit) {
    val month = YearMonth.now()
    val monthTrips = remember(trips, month) {
        trips.filter { it.endTime != null && it.tripKind != TripKinds.PRIVATE && tripMonth(it) == month }
    }
    val summary = remember(monthTrips) { ReportCalculator.summarize(monthTrips) }
    val kmByDay = remember(monthTrips) {
        DoubleArray(month.lengthOfMonth()).also { days ->
            monthTrips.forEach {
                val day = Instant.ofEpochMilli(it.startTime).atZone(ZoneId.systemDefault()).dayOfMonth
                days[day - 1] += it.distanceMeters / 1000.0
            }
        }
    }
    TilePair({ modifier ->
        Tile(modifier, onClick = onOpenMonth, verticalArrangement = Arrangement.SpaceBetween) {
            Text(formatMonth(month).substringBefore(' '), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium)
            FitText(formatMoney(summary.totalAmount), MaterialTheme.typography.displaySmall)
            Text(tripCountLabel(summary.tripCount), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium)
        }
    }, { modifier ->
        Tile(modifier, onClick = onOpenMonth, verticalArrangement = Arrangement.SpaceBetween) {
            DayBars(kmByDay, Modifier.fillMaxWidth().height(44.dp))
            FitText(formatKm(summary.distanceKm * 1000.0), MaterialTheme.typography.headlineSmall, Modifier.padding(top = 8.dp))
        }
    })
}

@Composable
private fun DayBars(kmByDay: DoubleArray, modifier: Modifier = Modifier) {
    val active = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.semantics { contentDescription = "Kilometri po dnevih" }) {
        val step = size.width / kmByDay.size
        val width = step * 0.68f
        val max = kmByDay.max().coerceAtLeast(1.0)
        kmByDay.forEachIndexed { index, km ->
            val height = if (km > 0.0) (size.height * km / max).toFloat().coerceAtLeast(6.dp.toPx()) else 2.5.dp.toPx()
            drawRoundRect(if (km > 0.0) active else idle, Offset(index * step, size.height - height), Size(width, height),
                CornerRadius(width / 2f))
        }
    }
}

@Composable
internal fun LastTripTile(trip: TripEntity, route: List<LocationPointEntity>, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Tile(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Zadnja vožnja, ${formatShortDay(trip.startTime).lowercase()}", style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant)
                Text(formatTripRoute(trip), style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(formatMoney(tripTotalCost(trip)), fontWeight = FontWeight.SemiBold)
                    Text(formatKm(trip.distanceMeters), color = colors.onSurfaceVariant)
                }
            }
            if (route.size > 1) RouteTrace(
                route, Modifier.padding(start = 12.dp).size(width = 104.dp, height = 80.dp),
                startColor = colors.primary, endColor = colors.onSurface, stroke = 4.dp, radius = 6.dp,
            )
        }
    }
}

/** Shortcuts to the two things that are done after driving. */
@Composable
internal fun ActionTiles(onReport: () -> Unit, onExpense: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    TilePair(
        { ActionTile(Icons.Outlined.Email, "Pripravi obračun", "PDF in Excel", colors.tertiaryContainer, it, onReport) },
        { ActionTile(Icons.Outlined.Add, "Dodaj strošek", "K zadnji vožnji", colors.primaryContainer, it, onExpense) },
    )
}

@Composable
private fun ActionTile(icon: ImageVector, title: String, detail: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Tile(modifier, color = color, onClick = onClick, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null)
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

internal fun formatRate(ratePerKm: Double): String =
    String.format(Locale.forLanguageTag("sl-SI"), "%.2f €/km", ratePerKm)
