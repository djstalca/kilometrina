package si.lukabencina.kilometrina.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import si.lukabencina.kilometrina.KilometrinaApplication
import si.lukabencina.kilometrina.data.Clinic
import si.lukabencina.kilometrina.data.ClinicRegister

internal const val CLINIC_SOURCE = "Vir: NIJZ (RIZDDZ), AJPES (PRS, CC BY 4.0) in Geodetska uprava RS " +
    "(Register naslovov, CC BY 4.0), 30. 12. 2026. Podatki so prilagojeni."

/** The bundled list is read once, away from the main thread; until then there are no suggestions. */
@Composable
internal fun rememberClinicRegister(): ClinicRegister {
    val application = LocalContext.current.applicationContext as? KilometrinaApplication
    val register by produceState(ClinicRegister.EMPTY, application) {
        if (application != null) value = withContext(Dispatchers.IO) { application.clinicRegister }
    }
    return register
}

@Composable
internal fun ClinicChip(clinic: Clinic, onClick: () -> Unit) {
    SuggestionChip(onClick = onClick, label = {
        Text(clinic.name, Modifier.widthIn(max = 260.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    })
}

/** Clinics for the typed name; nothing is shown once one of them has been picked. */
@Composable
internal fun ClinicChips(query: String, onPick: (Clinic) -> Unit) {
    val register = rememberClinicRegister()
    val clinics = remember(register, query) { register.search(query, limit = 6) }
    if (clinics.isEmpty() || clinics.any { it.name.equals(query.trim(), ignoreCase = true) }) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(clinics) { clinic -> ClinicChip(clinic) { onPick(clinic) } }
    }
}
