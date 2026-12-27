package si.lukabencina.kilometrina.data

import androidx.room.withTransaction
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class BackupRepository(
    private val database: AppDatabase,
    private val settingsRepository: SettingsRepository,
    private val savedPlaceRepository: SavedPlaceRepository,
    private val vehicleRepository: VehicleRepository,
) {
    private val dao = database.tripDao()
    private val restoring = AtomicBoolean()
    val isRestoring get() = restoring.get()

    private fun checkAvailable() = check(!isRestoring) { "Počakaj na konec obnovitve." }

    private suspend fun requireIdleTrip() {
        check(dao.getActiveTrip() == null) { "Najprej zaključi aktivno vožnjo." }
    }

    private suspend fun metadata(files: List<AttachmentSummary>) = BackupData(
        generatedAt = System.currentTimeMillis(),
        settings = settingsRepository.settings.first(),
        savedPlaces = savedPlaceRepository.places.first(),
        vehicles = vehicleRepository.state.first(),
        trips = dao.getAllTrips(),
        points = emptyList(),
        attachments = files.map {
            AttachmentEntity(it.id, it.tripId, it.displayName, it.mimeType, byteArrayOf(), it.createdAt)
        },
        expenses = dao.getExpenses(),
    )

    suspend fun writeBackup(output: OutputStream) {
        checkAvailable()
        database.withTransaction {
            requireIdleTrip()
            val files = dao.getAttachmentSummaries()
            BackupStream.write(output, metadata(files), files, dao::getPointBatch, dao::copyAttachment)
        }
    }

    // In-memory entry points for small fixtures and existing callers.
    suspend fun createBackupJson(): String = java.io.ByteArrayOutputStream().use {
        writeBackup(it)
        it.toString("UTF-8")
    }

    suspend fun restoreBackupJson(raw: String): BackupRestoreSummary {
        val data = BackupCodec.decode(raw)
        replace(data, null) {
            if (data.points.isNotEmpty()) dao.insertPoints(data.points)
            if (data.attachments.isNotEmpty()) dao.insertAttachments(data.attachments)
        }
        return data.summary()
    }

    internal suspend fun restore(preview: BackupPreview, recovery: File): BackupRestoreSummary {
        replace(preview.metadata, recovery) { preview.insertPayloads(dao) }
        return preview.summary
    }

    private suspend fun replace(data: BackupData, recovery: File?, insertPayloads: suspend () -> Unit) {
        check(restoring.compareAndSet(false, true)) { "Obnovitev že poteka." }
        try {
            // Once replacement starts, a screen change must not interrupt the preference writes.
            withContext(NonCancellable) {
                var rollback: BackupData? = null
                var pendingCopy: File? = null
                try {
                    database.withTransaction {
                        // This check, the safety copy and replacement share the same Room write lock.
                        requireIdleTrip()
                        val files = dao.getAttachmentSummaries()
                        val previous = metadata(files)
                        if (recovery != null) {
                            val temp = File.createTempFile("previous-", ".tmp", recovery.parentFile)
                            pendingCopy = temp
                            temp.outputStream().use { out ->
                                BackupStream.write(out, previous, files, dao::getPointBatch, dao::copyAttachment)
                                out.fd.sync()
                            }
                        }
                        dao.deleteAllExpenses()
                        dao.deleteAllAttachments()
                        dao.deleteAllPoints()
                        dao.deleteAllTrips()
                        if (data.trips.isNotEmpty()) dao.insertTrips(data.trips)
                        insertPayloads()
                        if (data.expenses.isNotEmpty()) dao.insertExpenses(data.expenses)
                        // Keep the existing undo file until the new rows have been inserted successfully.
                        if (recovery != null) {
                            Files.move(requireNotNull(pendingCopy).toPath(), recovery.toPath(),
                                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                        }
                        rollback = previous
                        applyPreferences(data)
                    }
                } catch (failure: Throwable) {
                    // Room has rolled back its own writes. Do not delete and reinsert the previous rows.
                    rollback?.let { previous ->
                        runCatching { applyPreferences(previous) }.onFailure { failure.addSuppressed(it) }
                    }
                    throw failure
                } finally {
                    pendingCopy?.delete()
                }
            }
        } finally {
            restoring.set(false)
        }
    }

    private suspend fun applyPreferences(data: BackupData) {
        settingsRepository.replaceAll(data.settings)
        savedPlaceRepository.replaceAll(data.savedPlaces)
        vehicleRepository.replaceAll(data.vehicles)
    }
}

internal fun BackupData.summary(pointCount: Int = points.size) = BackupRestoreSummary(
    trips.size, pointCount, savedPlaces.size, vehicles.vehicles.size, attachments.size, expenses.size, generatedAt,
)

data class BackupRestoreSummary(
    val tripCount: Int,
    val pointCount: Int,
    val savedPlaceCount: Int,
    val vehicleCount: Int = 0,
    val attachmentCount: Int = 0,
    val expenseCount: Int = 0,
    val generatedAt: Long = 0,
)
