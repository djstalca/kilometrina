package si.lukabencina.kilometrina

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import si.lukabencina.kilometrina.data.*
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.security.DigestOutputStream
import java.io.OutputStream

class BackupUpgradeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val trip = TripEntity(id = 1, startTime = 100, endTime = 200, startLat = 46.0, startLon = 14.0, startAddress = "Dom")
    private val point = LocationPointEntity(1, 1, 110, 46.0, 14.0, 3f, 0.0)

    @Test fun activeTripAfterPreviewPreventsReplacementAndFailedWriteRollsBack() = runBlocking<Unit> {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "race").toFile()
        try {
            val dao = db.tripDao()
            val repo = BackupRepository(db, SettingsRepository(context), SavedPlaceRepository(context), VehicleRepository(context))
            val recovery = File(dir, "previous.json")
            val json = BackupCodec.encode(BackupData(1, AppSettings(), emptyList(), trips = listOf(trip), points = listOf(point)))
            BackupStream.preview(json.byteInputStream(), dir).use { plan ->
                val active = trip.copy(id = 2, endTime = null)
                dao.startWithPoint(active, point)
                try { repo.restore(plan, recovery); fail() } catch (_: IllegalStateException) {}
                assertEquals(active, dao.getActiveTrip())
                assertEquals(2L, dao.getAllPoints().single().tripId)
                assertFalse(recovery.exists())
                dao.completeTrip(active.copy(endTime = 250))
                recovery.writeText("previous")
                db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_point BEFORE INSERT ON location_points BEGIN SELECT RAISE(ABORT,'test'); END")
                try { repo.restore(plan, recovery); fail() } catch (_: Exception) {}
                assertEquals("previous", recovery.readText())
                assertEquals(2L, dao.getAllTrips().single().id)
                assertEquals(2L, dao.getAllPoints().single().tripId)
                db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_point")
                repo.restore(plan, recovery)
                assertEquals(trip, dao.getAllTrips().single())
                assertEquals(point, dao.getAllPoints().single())
            }
        } finally { db.close(); dir.deleteRecursively() }
    }

    @Test fun largeBackupAndUndoKeepEveryReceiptAndGpsBatch() = runBlocking<Unit> {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "large").toFile()
        try {
            val dao = db.tripDao()
            val places = SavedPlaceRepository(context)
            val vehicle = Vehicle("v1", "V".repeat(100), "LJ-1")
            val vehicles = VehicleRepository(context)
            val repo = BackupRepository(db, SettingsRepository(context), places, vehicles)
            val recovery = File(dir, "previous.json")
            val export = File(dir, "export.json")
            val edited = defaultProdent.copy(name = "Poslovalnica", address = "Druga ulica 1")
            places.replaceAll(listOf(edited))
            vehicles.replaceAll(VehicleState(listOf(vehicle), vehicle.id))
            dao.insertTrip(trip.copy(vehicleName = vehicle.name))
            val points = List(2001) { point.copy(id = it + 1L, timestamp = 110L + it, lat = 46.123456789) }
            dao.insertPoints(points)
            val bytes = ByteArray(10 * 1024 * 1024) { (it * 31).toByte() }
            val hashes = (1..10).map { i ->
                bytes[0] = i.toByte()
                val expense = ExpenseEntity("e$i", 1, ExpenseKinds.PARKING, i * 10)
                dao.saveExpense(expense)
                dao.attachExpenseReceipt(expense.id, AttachmentEntity(tripId = 1, displayName = "račun$i.jpg",
                    mimeType = "image/jpeg", data = bytes))
                MessageDigest.getInstance("SHA-256").digest(bytes)
            }
            val original = dao.getExportSnapshot()
            export.outputStream().use { repo.writeBackup(it) }
            assertTrue(export.length() > 128L * 1024 * 1024)
            dao.deleteAllTrips()
            dao.insertTrip(trip.copy(id = 11))
            places.replaceAll(emptyList())
            vehicles.replaceAll(VehicleState())
            BackupStream.preview(export.inputStream(), dir).use {
                assertEquals(2001, it.summary.pointCount)
                assertEquals(10, it.summary.attachmentCount)
                assertEquals(10, it.summary.expenseCount)
                repo.restore(it, recovery)
            }
            places.seedDefaultPlacesIfNeeded(force = true)
            assertEquals(listOf(edited), places.places.first())
            assertEquals(vehicle, vehicles.state.first().defaultVehicle)
            assertEquals(original, dao.getExportSnapshot())
            assertEquals(points, dao.getAllPoints())
            for (file in dao.getAttachmentSummaries()) {
                val digest = MessageDigest.getInstance("SHA-256")
                dao.copyAttachment(file, DigestOutputStream(object : OutputStream() {
                    override fun write(b: Int) {}
                    override fun write(b: ByteArray, off: Int, len: Int) {}
                }, digest))
                assertArrayEquals(hashes[file.id.toInt() - 1], digest.digest())
            }
            export.delete()
            BackupStream.preview(recovery.inputStream(), dir).use { repo.restore(it, recovery) }
            assertEquals(listOf(trip.copy(id = 11)), dao.getAllTrips())
            assertTrue(dao.getAttachmentSummaries().isEmpty())
            assertTrue(vehicles.state.first().vehicles.isEmpty())
        } finally { db.close(); dir.deleteRecursively() }
    }
}
