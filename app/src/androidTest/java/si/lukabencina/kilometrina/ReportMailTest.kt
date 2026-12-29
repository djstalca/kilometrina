package si.lukabencina.kilometrina

import android.content.Intent
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.time.YearMonth
import java.time.ZoneId
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import si.lukabencina.kilometrina.data.*
import si.lukabencina.kilometrina.ui.*

class ReportMailTest {
    private val month = YearMonth.of(2026, 12)
    private val start = month.atDay(10).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val trip = TripEntity(id = 1, startTime = start, endTime = start + 600000L,
        startLat = 46.0, startLon = 14.0, startAddress = "Dom", endAddress = "Stranka",
        distanceMeters = 10500.0, parkingCents = 100)
    private val trips = listOf(
        trip, trip.copy(id = 2, tripKind = TripKinds.PRIVATE, startAddress = "PRIVATE_ADDRESS"),
        trip.copy(id = 3, endTime = null, startAddress = "OPEN_TRIP"),
        trip.copy(id = 4, startTime = start - 31L * 86400000L, endTime = start - 31L * 86400000L + 600000L,
            startAddress = "OTHER_MONTH"),
    )
    @Test fun onlyCompletedBusinessTripsAreIncluded() {
        assertEquals(listOf(trip), trips.forReport(month))
        assertTrue(runCatching { trips.forReport(month.plusMonths(1)) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Suppress("DEPRECATION")
    @Test fun draftContainsOnlyPdfAndExcelAndGrantsReadAccessToBoth() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = MailClient("example.mail", "Mail")
        val intent = prepareReportMail(context, client, month, AppSettings(driverName = "Testni Voznik"), trips)
        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals(client.packageName, intent.`package`)
        assertEquals("*/*", intent.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        assertFalse(intent.hasExtra(Intent.EXTRA_EMAIL))
        assertEquals("Obračun kilometrine za december 2026", intent.getStringExtra(Intent.EXTRA_SUBJECT))
        val body = requireNotNull(intent.getStringExtra(Intent.EXTRA_TEXT))
        assertTrue(body.contains("obračun kilometrine za december 2026"))
        assertFalse(body.contains("Testni Voznik"))
        val streams = requireNotNull(intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals(listOf("kilometrina-2026-12.pdf", "kilometrina-2026-12.xlsx"), streams.map { it.lastPathSegment })
        val clip = requireNotNull(intent.clipData)
        assertEquals(2, clip.itemCount)
        streams.forEachIndexed { index, uri ->
            assertEquals("content", uri.scheme)
            assertEquals("${context.packageName}.files", uri.authority)
            assertEquals(uri, clip.getItemAt(index).uri)
        }
        val resolver = context.contentResolver
        requireNotNull(resolver.openInputStream(streams.first())).use { pdf ->
            val bytes = ByteArray(5)
            java.io.DataInputStream(pdf).readFully(bytes)
            assertEquals("%PDF-", bytes.decodeToString())
        }
        val parts = mutableMapOf<String, String>()
        ZipInputStream(requireNotNull(resolver.openInputStream(streams.last()))).use { xlsx ->
            while (true) {
                val entry = xlsx.nextEntry ?: break
                parts[entry.name] = xlsx.readBytes().decodeToString()
            }
        }
        assertTrue("xl/workbook.xml" in parts)
        assertEquals(listOf("xl/worksheets/sheet1.xml"), parts.keys.filter { it.startsWith("xl/worksheets/") })
        assertFalse(parts.getValue("xl/workbook.xml").contains("Stroški"))
        val workbook = parts.values.joinToString()
        assertTrue(workbook.contains("Stranka"))
        for (excluded in listOf("PRIVATE_ADDRESS", "OPEN_TRIP", "OTHER_MONTH", "zasebno.jpg")) {
            assertFalse(workbook.contains(excluded))
        }
        val another = prepareReportMail(context, client, month, AppSettings(), trips)
        assertNotEquals(streams, another.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))
    }
}
