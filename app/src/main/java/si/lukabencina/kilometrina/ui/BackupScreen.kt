package si.lukabencina.kilometrina.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import si.lukabencina.kilometrina.diagnostics.LocalCrashReporter

private const val PRIVACY_POLICY_URL = "https://github.com/djstalca/kilometrina/blob/main/PRIVACY_POLICY.md"

@Composable
fun BackupScreen(
    tripCount: Int,
    savedPlaceCount: Int,
    attachmentCount: Int,
    hasActiveTrip: Boolean,
    viewModel: BackupViewModel = viewModel(),
    header: @Composable () -> Unit = { ScreenHeader("Podatki") },
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    var lastCrash by remember { mutableStateOf(LocalCrashReporter.lastCrash(context)) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> if (uri != null) viewModel.exportTo(uri) }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) viewModel.previewFrom(uri) }

    val actionsEnabled = !state.working && !hasActiveTrip && state.preview == null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            header()
        }

        item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.extraLarge) {
                Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Lokalni podatki", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    DataLine("Zaključene vožnje", tripCount.toString())
                    DataLine("Priljubljene lokacije", savedPlaceCount.toString())
                    DataLine("Priloge", attachmentCount.toString())
                    HorizontalDivider()
                    Text(
                        "Kopija vključuje vožnje, GPS točke, stroške, račune, priloge, lokacije, vozila in nastavitve.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        if (hasActiveTrip) {
            item {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
                    Text(
                        "Za backup ali obnovitev najprej zaključi trenutno vožnjo.",
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }

        state.message?.takeUnless { state.working }?.let { message ->
            item {
                Surface(
                    color = if (state.isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            message,
                            color = if (state.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        TextButton(onClick = viewModel::clearMessage) { Text("Zapri") }
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        exportLauncher.launch("kilometrina-backup-${LocalDate.now()}.json")
                    },
                    enabled = actionsEnabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Text(if (state.working) "Obdelujem …" else "Izvozi varnostno kopijo")
                }
                FilledTonalButton(
                    onClick = { restoreLauncher.launch(arrayOf("application/json", "text/json", "text/plain", "application/octet-stream")) },
                    enabled = actionsEnabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Text("Obnovi iz varnostne kopije")
                }
                if (state.hasPrevious) {
                    FilledTonalButton(onClick = viewModel::previewPrevious, enabled = actionsEnabled,
                        modifier = Modifier.fillMaxWidth()) { Text("Vrni podatke pred zadnjo obnovitvijo") }
                    Text("Prejšnja kopija je shranjena samo v aplikaciji na tej napravi. Odstranitev aplikacije jo izbriše.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge) {
                Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Zasebnost", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "GPS lokacije, relacije, vozila in obračuni se obdelujejo lokalno. Aplikacija nima oglasov, analitike ali uporabniškega računa in podatkov ne pošilja razvijalcu.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL)))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Politika zasebnosti")
                    }
                }
            }
        }

        item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge) {
                Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Samodejni Android backup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Aplikacija dovoljuje Android Auto Backup in prenos podatkov na nov telefon za lokalno bazo ter nastavitve. Ročni JSON backup ostaja priporočljiv pred večjimi spremembami ali menjavo telefona.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        lastCrash?.let { crash ->
            item {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.extraLarge) {
                    Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Zadnja nepričakovana napaka", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            crash.lineSequence().take(5).joinToString("\n"),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = {
                            LocalCrashReporter.clear(context)
                            lastCrash = null
                        }) {
                            Text("Počisti zapis")
                        }
                    }
                }
            }
        }

        item {
            Text(
                "Varnostna kopija vsebuje zgodovino lokacij. Hrani jo na mestu, do katerega nima dostopa nekdo, ki mu teh podatkov ne želiš razkriti.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (state.working) {
        AlertDialog(onDismissRequest = {}, title = { Text("Podatki") },
            text = { Text(state.message.orEmpty()) }, confirmButton = {})
    }

    state.preview?.let { preview ->
        AlertDialog(
            onDismissRequest = viewModel::cancelPreview,
            title = { Text("Obnovim varnostno kopijo?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (preview.generatedAt > 0) Text("Kopija z dne ${formatDate(preview.generatedAt)} ob ${formatTime(preview.generatedAt)}")
                    DataLine("Vožnje", preview.tripCount.toString())
                    DataLine("GPS točke", preview.pointCount.toString())
                    DataLine("Stroški", preview.expenseCount.toString())
                    DataLine("Priloge", preview.attachmentCount.toString())
                    DataLine("Lokacije", preview.savedPlaceCount.toString())
                    DataLine("Vozila", preview.vehicleCount.toString())
                    HorizontalDivider()
                    Text("Kopija bo zamenjala vse trenutne podatke in nastavitve. Trenutno: ${tripCountLabel(tripCount)}.")
                    Text("Pred zamenjavo bo aplikacija shranila trenutno stanje. Vrneš ga lahko pod Več → Podatki do naslednje obnovitve.")
                }
            },
            confirmButton = {
                Button(onClick = viewModel::confirmRestore, enabled = !hasActiveTrip) { Text("Obnovi podatke") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelPreview) { Text("Prekliči") }
            },
        )
    }
}

@Composable
private fun DataLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}
