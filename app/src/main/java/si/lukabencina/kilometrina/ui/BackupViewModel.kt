package si.lukabencina.kilometrina.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import si.lukabencina.kilometrina.data.BackupPreview
import si.lukabencina.kilometrina.data.BackupRestoreSummary
import si.lukabencina.kilometrina.data.BackupStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import si.lukabencina.kilometrina.KilometrinaApplication
import si.lukabencina.kilometrina.location.DrivingDetectionManager

data class BackupUiState(
    val working: Boolean = false,
    val preview: BackupRestoreSummary? = null,
    val hasPrevious: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
)

class BackupViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as KilometrinaApplication
    private val repository = app.backupRepository
    private val previous = File(app.noBackupFilesDir, "before-restore.json")
    private val mutableState = MutableStateFlow(BackupUiState(hasPrevious = previous.isFile))
    val state: StateFlow<BackupUiState> = mutableState.asStateFlow()
    @Volatile private var pending: BackupPreview? = null
    private val scratch by lazy {
        File(app.cacheDir, "backup-work").apply {
            mkdirs()
            listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    private fun work(phase: String, action: suspend () -> BackupUiState) {
        if (state.value.working) return
        mutableState.value = BackupUiState(working = true, message = phase, hasPrevious = state.value.hasPrevious)
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val detail = when (failure) {
                    is com.fasterxml.jackson.core.JsonProcessingException, is org.json.JSONException,
                    is ClassCastException -> "Datoteka je nepopolna ali ni veljavna varnostna kopija."
                    else -> failure.message ?: "Postopek ni uspel."
                }
                BackupUiState(message = detail, isError = true)
            }
            mutableState.value = result.copy(hasPrevious = previous.isFile)
        }
    }

    fun exportTo(uri: Uri) = work("Pripravljam varnostno kopijo …") {
        val temp = File.createTempFile("export-", ".json", scratch)
        try {
            temp.outputStream().use { repository.writeBackup(it) }
            app.contentResolver.openForReplace(uri).use { out ->
                temp.inputStream().use { it.copyTo(out) }
            }
            BackupUiState(message = "Varnostna kopija je shranjena.")
        } finally {
            temp.delete()
        }
    }

    fun previewFrom(uri: Uri) = preview {
        app.contentResolver.openInputStream(uri) ?: error("Datoteke ni bilo mogoče odpreti.")
    }

    fun previewPrevious() = preview { previous.inputStream() }

    private fun preview(open: () -> InputStream) = work("Preverjam vsebino kopije …") {
        val staged = open().use { BackupStream.preview(it, scratch) }
        pending = staged
        if (!viewModelScope.isActive) staged.close()
        BackupUiState(preview = staged.summary)
    }

    fun cancelPreview() {
        val staged = pending ?: return
        pending = null
        work("Zapiram predogled …") {
            staged.close()
            BackupUiState()
        }
    }

    fun confirmRestore() {
        val staged = pending ?: return
        pending = null
        work("Shranjujem prejšnje podatke in obnavljam kopijo …") {
            val summary = staged.use { repository.restore(it, previous) }
            val warning = try {
                app.savedPlaceRepository.seedDefaultPlacesIfNeeded(force = true)
                syncPermissionsAfterRestore()
                app.savedPlaceRepository.resolveMissingCoordinates()
                ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                " Preveri še dovoljenja in lokacije v nastavitvah."
            }
            BackupUiState(message = "Obnovljeno: ${tripCountLabel(summary.tripCount)}, " +
                "${countLabel(summary.pointCount, "GPS točka", "GPS točki", "GPS točke", "GPS točk")}, " +
                "${countLabel(summary.savedPlaceCount, "lokacija", "lokaciji", "lokacije", "lokacij")}, " +
                "${countLabel(summary.vehicleCount, "vozilo", "vozili", "vozila", "vozil")}, " +
                "${expenseCountLabel(summary.expenseCount)} in ${attachmentCountLabel(summary.attachmentCount)}.$warning")
        }
    }

    override fun onCleared() {
        pending?.close()
        pending = null
    }

    fun clearMessage() {
        mutableState.value = mutableState.value.copy(message = null, isError = false)
    }

    private suspend fun syncPermissionsAfterRestore() {
        syncDriveDetectionAfterRestore()
        val calendarEnabled = app.settingsRepository.settings.first().calendarIntegrationEnabled
        if (calendarEnabled && !app.calendarSuggestionRepository.hasPermission()) {
            app.settingsRepository.setCalendarIntegrationEnabled(false)
        }
    }

    private suspend fun syncDriveDetectionAfterRestore() {
        val enabled = app.settingsRepository.settings.first().autoDetectionEnabled
        if (!enabled) {
            DrivingDetectionManager.disable(getApplication())
            return
        }
        if (!DrivingDetectionManager.hasPermission(getApplication())) {
            app.settingsRepository.setAutoDetectionEnabled(false)
            return
        }
        val registered = runCatching { DrivingDetectionManager.enable(getApplication()) }.isSuccess
        if (!registered) app.settingsRepository.setAutoDetectionEnabled(false)
    }
}
