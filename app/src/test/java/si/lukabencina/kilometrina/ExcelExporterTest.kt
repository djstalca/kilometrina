package si.lukabencina.kilometrina

import java.io.ByteArrayOutputStream
import java.io.File
import java.time.YearMonth
import java.time.ZoneId
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import si.lukabencina.kilometrina.data.*
import si.lukabencina.kilometrina.ui.ExcelExporter

class ExcelExporterTest {
    private val month = YearMonth.of(2026, 12)
    private val start = month.atDay(8).atTime(9, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val trip = TripEntity(
        id = 1, startTime = start, endTime = start + 3_600_000, startLat = 46.0, startLon = 14.0,
        startAddress = "Kranj", endAddress = "Ljubljana", purpose = "Obisk stranke",
        routeStopsJson = TripRouteCodec.encode(listOf("Škofja Loka")),
        description = "Servis opreme", vehicleName = "Testno vozilo", registrationPlate = "LJ-001",
        distanceMeters = 35_500.0, ratePerKm = 0.43, parkingCents = 250, tollsCents = 700,
    )

    private fun workbook(trips: List<TripEntity>, sample: Boolean = false): Map<String, Document> {
        val output = ByteArrayOutputStream()
        val settings = AppSettings(driverName = "Testni voznik", companyName = "Podjetje & partnerji")
        ExcelExporter.write(output, trips, month, settings)
        val bytes = output.toByteArray()
        if (sample) {
            val file = File("build/outputs/test-samples/Kilometrina-2026-12.xlsx")
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }
        val builder = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        val parts = mutableMapOf<String, Document>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                parts[entry.name] = builder.parse(zip.readBytes().inputStream())
            }
        }
        assertEquals(setOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels",
            "xl/styles.xml", "xl/worksheets/sheet1.xml"), parts.keys)
        return parts
    }

    private fun Document.cell(ref: String): Element {
        val cells = getElementsByTagName("c")
        return (0 until cells.length).map { cells.item(it) as Element }.single { it.getAttribute("r") == ref }
    }

    private fun Document.number(ref: String): Double {
        val c = cell(ref)
        assertEquals("n", c.getAttribute("t"))
        return c.textContent.toDouble()
    }

    @Test fun monthlyWorkbookHasNumericTotalsAndOnlySelectedBusinessData() {
        val later = trip.copy(id = 2, startTime = start + 7_200_000, endTime = start + 10_800_000,
            startAddress = "Ljubljana", endAddress = "Kranj", routeStopsJson = "[]", purpose = "Povratek",
            description = "", distanceMeters = 30_000.0, parkingCents = 0, tollsCents = 0)
        val excluded = trip.copy(description = "SKRITO", tripKind = TripKinds.PRIVATE, id = 3)
        val active = trip.copy(id = 4, description = "SKRITO", endTime = null)
        val old = trip.copy(id = 5, description = "SKRITO", startTime = start - 31L * 86_400_000)
        val book = workbook(listOf(excluded, old, later, trip, active), sample = true)
        val trips = book.getValue("xl/worksheets/sheet1.xml")
        val sheets = book.getValue("xl/workbook.xml").getElementsByTagName("sheet")
        assertEquals(1, sheets.length)
        assertEquals("Vožnje", (sheets.item(0) as Element).getAttribute("name"))
        assertFalse(trips.documentElement.textContent.contains("SKRITO"))
        assertFalse(trips.documentElement.textContent.contains("€/km"))
        assertEquals("A8", (trips.getElementsByTagName("pane").item(0) as Element).getAttribute("topLeftCell"))
        assertEquals("December 2026", trips.cell("B2").textContent)
        assertEquals("Podjetje & partnerji", trips.cell("B4").textContent)
        assertEquals("Testno vozilo LJ-001", trips.cell("B5").textContent)
        assertEquals(listOf("Datum", "Čas odhoda", "Čas prihoda", "Odhod", "Postanki", "Prihod", "Relacija", "Namen", "Opis", "Vozilo",
            "Registrska oznaka", "Kilometri", "Kilometrina EUR", "Parkirnina EUR", "Cestnina EUR", "Skupaj EUR"),
            ('A'..'P').map { trips.cell("${it}7").textContent })
        assertEquals(month.atDay(8).toEpochDay() + 25569, trips.number("A8").toLong())
        assertEquals(9.5 / 24, trips.number("B8"), 1e-10)
        assertEquals(listOf("Kranj", "Škofja Loka", "Ljubljana", "Kranj → Škofja Loka → Ljubljana", "Obisk stranke", "Servis opreme",
            "Testno vozilo", "LJ-001"), ('D'..'K').map { trips.cell("${it}8").textContent })
        assertEquals(15.27, trips.number("M8"), 0.0)
        assertEquals("Skupaj (2 vožnji)", trips.cell("A10").textContent)
        assertEquals(65.5, trips.number("L10"), 0.0)
        assertEquals(28.17, trips.number("M10"), 0.0)
        assertEquals(2.5, trips.number("N10"), 0.0)
        assertEquals(7.0, trips.number("O10"), 0.0)
        assertEquals(37.67, trips.number("P10"), 0.0)
    }

    @Test fun legacyCostsAndUserTextAreSafeAndReadable() {
        val text = "=1+2 & <račun> Ž\u0002"
        val book = workbook(listOf(trip.copy(description = text)))
        val trips = book.getValue("xl/worksheets/sheet1.xml")
        assertEquals("inlineStr", trips.cell("I8").getAttribute("t"))
        assertEquals(text.dropLast(1), trips.cell("I8").textContent)
        assertEquals(0, trips.getElementsByTagName("f").length)
        assertEquals(9.5, trips.number("N8") + trips.number("O8"), 0.0)
    }
}
