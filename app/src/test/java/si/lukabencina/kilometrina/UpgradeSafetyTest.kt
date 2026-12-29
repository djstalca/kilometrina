package si.lukabencina.kilometrina

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import si.lukabencina.kilometrina.data.*
import si.lukabencina.kilometrina.location.TrackingMath
import si.lukabencina.kilometrina.ui.formatDuration
import si.lukabencina.kilometrina.ui.tripCountLabel
import java.nio.file.Files
import java.io.IOException
import java.io.InputStream

class UpgradeSafetyTest {
    private val trip = TripEntity(id = 1, startTime = 100, endTime = 200, startLat = 46.0, startLon = 14.0,
        startAddress = "Dom", parkingCents = 340, tollsCents = 100)
    private val data = BackupData(1000, AppSettings(vehicleName = "X".repeat(100), registrationPlate = "LJ-1"),
        emptyList(), trips = listOf(trip), points = emptyList())

    @Test fun endpointIgnoresJumpsButAcceptsNearbyFixes() {
        fun use(meters: Double, age: Double = 1.0, accuracy: Float = 6f) = TrackingMath.canUseEndpoint(
            TrackingMath.evaluateSegment(meters, 5.0, accuracy, 6f, age), age, accuracy)
        assertFalse(use(2000.0))
        assertFalse(use(10.0, 40.0))
        assertFalse(use(1.0, accuracy = 80f))
        assertTrue(use(2.0))
        assertTrue(use(30.0))
    }

    @Test fun houseNumberOnlyFromMatchingStreet() {
        fun label(line: String) = preciseLocationLabel("Testna ulica", null, "Kranj", addressLine = line)
        assertEquals("Testna ulica 42, Kranj", label("Testna ulica 42, Kranj, Slovenija"))
        assertEquals("Testna ulica 2A, Kranj", label("Testna ulica 2A, 4000 Kranj"))
        assertEquals("Testna ulica 5, Kranj", label("5 Testna ulica, 4000 Kranj"))
        assertEquals("Testna ulica, Kranj", label("Druga 42, 4000 Kranj"))
        assertEquals("Testna ulica, Kranj", label("Testna ulica, 4000 Kranj"))
        // Village streets often repeat the town name; its postal code is not a house number.
        assertEquals("Rakek", preciseLocationLabel("Rakek", null, "Rakek", addressLine = "Rakek, 1381 Rakek, Slovenija"))
        assertEquals("Rakek 7, Cerknica", preciseLocationLabel("Rakek", null, "Cerknica", addressLine = "Rakek 7, 1381 Rakek"))
    }

    @Test fun slovenianCountsAndDurationsAreReadable() {
        assertEquals(listOf("0 voženj", "1 vožnja", "2 vožnji", "3 vožnje", "4 vožnje", "5 voženj", "11 voženj", "101 vožnja", "102 vožnji"),
            listOf(0, 1, 2, 3, 4, 5, 11, 101, 102).map(::tripCountLabel))
        assertEquals(listOf("0 min", "59 min", "1 h 0 min", "2 h 5 min"),
            listOf(-1L, 59 * 60_000L, 60 * 60_000L, 125 * 60_000L).map(::formatDuration))
    }

    @Test fun modifiedPlaceKeepsIdentityAndOnlyKnownPairIsRepaired() {
        val edited = defaultProdent.copy(name = "Poslovalnica", address = "Druga 2")
        assertTrue(listOf(edited).hasProdent())
        val repaired = BackupCodec.decode(BackupCodec.encode(data.copy(savedPlaces = listOf(edited, defaultProdent))))
        assertEquals(edited, repaired.savedPlaces.first())
        assertEquals(2, repaired.savedPlaces.map { it.id }.distinct().size)
        assertEquals(repaired, BackupCodec.decode(BackupCodec.encode(repaired)))
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.decode(BackupCodec.encode(data.copy(savedPlaces = listOf(edited, edited))))
        }
    }

    @Test fun streamingImportAcceptsAllGenerationsAndLongLegacyCar() {
        val parent = Files.createTempDirectory("km").toFile()
        try {
            for (version in 1..7) {
                val root = JSONObject(BackupCodec.encode(data)).put("schemaVersion", version)
                if (version < 7) root.remove("expenses")
                if (version < 3) root.remove("attachments")
                if (version < 2) root.remove("vehicles")
                BackupStream.preview(root.toString().byteInputStream(), parent).use {
                    assertEquals(2, it.summary.expenseCount)
                    assertEquals(440, it.metadata.expenses.sumOf { entry -> entry.amountCents })
                    if (version == 1) {
                        assertEquals(data.settings.vehicleName, it.metadata.vehicles.defaultVehicle?.name)
                        assertEquals(data.settings.vehicleName, it.metadata.trips.single().vehicleName)
                    }
                }
            }
        } finally { parent.deleteRecursively() }
    }

    @Test fun transientReadFailureCanRetryAndInvalidInputLeavesNoPayloads() {
        val parent = Files.createTempDirectory("km").toFile()
        try {
            val text = BackupCodec.encode(data)
            assertThrows(IOException::class.java) {
                BackupStream.preview(object : InputStream() {
                    override fun read(): Int = throw IOException("offline")
                }, parent)
            }
            BackupStream.preview(text.byteInputStream(), parent).close()
            for (bad in listOf(text.dropLast(4), text + "{}", text.replace("BUSINESS","INVALID"),
                text.replace("\"points\": []", "\"points\": [null]"))) {
                assertThrows(Exception::class.java) { BackupStream.preview(bad.byteInputStream(), parent) }
                assertTrue(parent.listFiles()!!.isEmpty())
            }
        } finally { parent.deleteRecursively() }
    }

    @Test fun frequentCostsIgnoreConvertedTotalsAndPreferRepeatedThenRecentPayments() {
        fun cost(id: String, kind: String, cents: Int, time: Long) = ExpenseEntity(id, 1, kind, cents, createdAt = time)
        val costs = listOf(
            cost("legacy-1-PARKING", ExpenseKinds.PARKING, 9900, 9), cost("a", ExpenseKinds.PARKING, 340, 1),
            cost("b", ExpenseKinds.PARKING, 340, 2), cost("c", ExpenseKinds.TOLL, 340, 3), cost("d", ExpenseKinds.TOLL, 110, 4),
        )
        assertEquals(
            listOf(ExpenseKinds.PARKING to 340, ExpenseKinds.TOLL to 110, ExpenseKinds.TOLL to 340),
            si.lukabencina.kilometrina.ui.frequentExpenses(costs),
        )
    }
}
