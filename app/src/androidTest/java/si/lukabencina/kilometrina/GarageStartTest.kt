package si.lukabencina.kilometrina

import android.location.Location
import android.os.SystemClock
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import si.lukabencina.kilometrina.data.*
import si.lukabencina.kilometrina.location.SegmentRejectionReason
import java.util.UUID

class GarageStartTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun repository(db: AppDatabase) = TripRepository(context, db.tripDao(),
        SavedPlaceRepository(context), SettingsRepository(context), CalendarSuggestionRepository(context))

    @Test fun firstFreshFixAfterRestartSetsDepartureWithoutAddingDistance() = runBlocking<Unit> {
        val name = "garage-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        var db = open()
        try {
            val vehicle = Vehicle("v1", "Testno vozilo", "LJ-1")
            val id = repository(db).startTrip(null, "Servis", "Garaža", 0.43, vehicle)
            val trip = requireNotNull(db.tripDao().getActiveTrip())
            assertEquals(GpsQuality.WAITING, trip.gpsQuality)
            assertTrue(db.tripDao().getAllPoints().isEmpty())
            db.tripDao().saveExpense(ExpenseEntity("e1", id, ExpenseKinds.PARKING, 230))
            db.close()
            db = open()
            val repo = repository(db)
            assertEquals(GpsQuality.WAITING, repo.getActiveTrip()?.gpsQuality)
            assertTrue(runCatching { repo.startTrip(null, "Druga", "", 0.43, vehicle) }.isFailure)
            fun fix(seconds: Int) = Location("gps").apply {
                latitude = 46.0
                longitude = 14.0
                time = trip.startTime + 1000L * seconds
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                accuracy = 8f
            }
            assertEquals(SegmentRejectionReason.StaleFix, repo.appendLocation(id, fix(-1)).evaluation?.rejectionReason)
            assertEquals(SegmentRejectionReason.LowAccuracy, repo.appendLocation(id, fix(5).apply { accuracy = 75f }).evaluation?.rejectionReason)
            assertFalse(repo.appendLocation(id, fix(6).apply { removeAccuracy() }).firstFix)
            assertTrue(db.tripDao().getAllPoints().isEmpty())
            assertEquals(GpsQuality.WAITING, repo.getActiveTrip()?.gpsQuality)
            val first = repo.appendLocation(id, fix(60))
            assertTrue(first.firstFix)
            val departure = requireNotNull(repo.getActiveTrip())
            assertEquals(trip.startTime, departure.startTime)
            assertEquals(46.0, departure.startLat, 0.0)
            assertEquals(14.0, departure.startLon, 0.0)
            assertEquals(0.0, departure.distanceMeters, 0.0)
            assertEquals(0.0, repo.getRoutePoints(id).single().segmentMeters, 0.0)
            assertEquals("Garaža", departure.description)
            assertEquals(230, departure.parkingCents)
            assertEquals(vehicle.id, departure.vehicleId)
            val next = repo.appendLocation(id, fix(65).apply { latitude = 46.001 })
            assertTrue(next.addedMeters in 110.0..112.0)
            assertEquals(next.addedMeters, requireNotNull(repo.getActiveTrip()).distanceMeters, 0.0)
            assertEquals(2, repo.getRoutePoints(id).size)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun noSignalCompletionKeepsExpensesAndIsRestorable() = runBlocking<Unit> {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val repo = repository(db)
            val id = repo.startTrip(null, "Zasebna vožnja", "", 0.43, null, TripKinds.PRIVATE)
            db.tripDao().saveExpense(ExpenseEntity("e2", id, ExpenseKinds.TOLL, 190))
            repo.finishTrip(null)
            val trip = requireNotNull(db.tripDao().getTrip(id))
            assertNull(repo.getActiveTrip())
            assertNull(trip.endLat)
            assertEquals(0.0, trip.distanceMeters, 0.0)
            assertEquals(GpsQuality.POOR, trip.gpsQuality)
            assertTrue(trip.gpsWarning.contains("Ročno"))
            assertEquals(TripKinds.PRIVATE, trip.tripKind)
            assertEquals(190, trip.tollsCents)
            val backup = BackupRepository(db, SettingsRepository(context), SavedPlaceRepository(context), VehicleRepository(context))
            val restored = BackupCodec.decode(backup.createBackupJson())
            assertEquals(trip, restored.trips.single())
            assertTrue(restored.points.isEmpty())
        } finally { db.close() }
    }
}
