package si.lukabencina.kilometrina.ui

import java.io.FilterOutputStream
import java.io.OutputStream
import java.io.Writer
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import si.lukabencina.kilometrina.data.AppSettings
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.TripKinds
import si.lukabencina.kilometrina.data.routeStops

/**
 * Stream a single-sheet Office Open XML workbook without loading receipt files or GPS points.
 * The heading lines and columns match [CsvExporter], so both monthly tables read the same.
 */
object ExcelExporter {
    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PKG = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml"

    fun write(
        output: OutputStream,
        trips: List<TripEntity>,
        month: YearMonth,
        settings: AppSettings,
    ) {
        val rows = trips.filter { it.endTime != null && it.tripKind == TripKinds.BUSINESS && tripMonth(it) == month }
            .sortedBy { it.startTime }
        val summary = ReportCalculator.summarize(rows)
        val zone = ZoneId.systemDefault()
        val vehicles = rows.map { vehicleLabel(it.vehicleName, it.registrationPlate) }.filter(String::isNotBlank).distinct()
            .ifEmpty { listOf(vehicleLabel(settings.vehicleName, settings.registrationPlate)) }
        // The caller owns the destination (e.g. a content resolver or a file descriptor).
        val destination = object : FilterOutputStream(output) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() = flush()
        }
        ZipOutputStream(destination).use { zip ->
            zip.part("[Content_Types].xml") {
                write("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                    <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                    <Default Extension="xml" ContentType="application/xml"/>
                    <Override PartName="/xl/workbook.xml" ContentType="$MIME.sheet.main+xml"/>
                    <Override PartName="/xl/styles.xml" ContentType="$MIME.styles+xml"/>
                    <Override PartName="/xl/worksheets/sheet1.xml" ContentType="$MIME.worksheet+xml"/>
                </Types>""")
            }
            zip.part("_rels/.rels") {
                write("""<Relationships xmlns="$PKG"><Relationship Id="rId1" Type="$REL/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            }
            zip.part("xl/workbook.xml") {
                write("""<workbook xmlns="$MAIN" xmlns:r="$REL"><sheets>
                    <sheet name="Vožnje" sheetId="1" r:id="rId1"/>
                </sheets></workbook>""")
            }
            zip.part("xl/_rels/workbook.xml.rels") {
                write("""<Relationships xmlns="$PKG">
                    <Relationship Id="rId1" Type="$REL/worksheet" Target="worksheets/sheet1.xml"/>
                    <Relationship Id="rId2" Type="$REL/styles" Target="styles.xml"/>
                </Relationships>""")
            }
            zip.part("xl/styles.xml") { styles() }

            zip.part("xl/worksheets/sheet1.xml") {
                val sheet = Sheet(this, listOf(12, 9, 9, 24, 26, 24, 40, 34, 24, 13, 13, 11, 13, 12, 11, 12))
                sheet.row(height = 27) { text("Mesečni obračun kilometrine", Style.TITLE) }
                sheet.info("Mesec", formatMonth(month))
                sheet.info("Voznik", settings.driverName)
                sheet.info("Podjetje", settings.companyName)
                sheet.info("Vozila", vehicles.joinToString(", "))
                sheet.row {}
                sheet.header("Datum", "Čas odhoda", "Čas prihoda", "Odhod", "Postanki", "Prihod", "Relacija", "Namen", "Opis",
                    "Vozilo", "Registrska oznaka", "Kilometri", "Kilometrina EUR", "Parkirnina EUR", "Cestnina EUR", "Skupaj EUR")
                rows.forEach { trip ->
                    sheet.row {
                        departure(trip, zone)
                        time(requireNotNull(trip.endTime), zone)
                        text(trip.startAddress)
                        text(trip.routeStops().joinToString(" | "))
                        text(trip.endAddress.orEmpty())
                        text(formatTripRoute(trip, shorten = false))
                        text(trip.purpose)
                        text(trip.description)
                        text(trip.vehicleName)
                        text(trip.registrationPlate)
                        number(trip.distanceMeters / 1000.0)
                        number(tripCompensation(trip))
                        number(trip.parkingCents / 100.0, Style.EXTRA)
                        number(trip.tollsCents / 100.0, Style.EXTRA)
                        number(tripTotalCost(trip))
                    }
                }
                sheet.row(height = 24) {
                    text("Skupaj (${tripCountLabel(summary.tripCount)})", Style.TOTAL)
                    repeat(10) { empty(Style.TOTAL) }
                    listOf(summary.distanceKm, summary.mileageAmount, summary.parkingAmount, summary.tollsAmount, summary.totalAmount)
                        .forEach { number(it, Style.TOTAL_NUMBER) }
                }
                sheet.finish()
            }
        }
    }

    private fun vehicleLabel(name: String, plate: String) = listOf(name, plate).filter(String::isNotBlank).joinToString(" ")

    private fun ZipOutputStream.part(path: String, body: Writer.() -> Unit) {
        putNextEntry(ZipEntry(path))
        val writer = bufferedWriter(Charsets.UTF_8)
        writer.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        writer.body()
        writer.flush()
        closeEntry()
    }

    private class Sheet(private val out: Writer, widths: List<Int>) {
        private var rowIndex = 0
        private var column = 0

        init {
            // Row 7 holds the column names; keep it visible while scrolling.
            out.write("""<worksheet xmlns="$MAIN"><sheetPr><pageSetUpPr fitToPage="1"/></sheetPr>
                <sheetViews><sheetView showGridLines="0" workbookViewId="0">
                <pane ySplit="7" topLeftCell="A8" activePane="bottomLeft" state="frozen"/>
                <selection pane="bottomLeft" activeCell="A8" sqref="A8"/>
                </sheetView></sheetViews><cols>""")
            widths.forEachIndexed { index, width ->
                out.write("""<col min="${index + 1}" max="${index + 1}" width="$width" customWidth="1"/>""")
            }
            out.write("</cols><sheetData>")
        }

        fun info(label: String, value: String) = row {
            text(label, Style.LABEL)
            text(value, Style.PLAIN)
        }

        /** Column names line up with their values: times in the middle, amounts on the right. */
        fun header(vararg labels: String) = row(height = 36) {
            labels.forEachIndexed { index, label ->
                text(label, when (index) { 1, 2 -> Style.HEADER_CENTER; in 11..15 -> Style.HEADER_RIGHT; else -> Style.HEADER })
            }
        }

        /** Leave [height] out for rows with user text, so the spreadsheet app fits them to the content. */
        fun row(height: Int? = null, body: Sheet.() -> Unit) {
            rowIndex++
            column = 0
            out.write("""<row r="$rowIndex"${height?.let { " ht=\"$it\" customHeight=\"1\"" }.orEmpty()}>""")
            body()
            out.write("</row>")
        }

        /** Close the sheet; the last row is the total, with its label across the text columns. */
        fun finish() {
            out.write("""</sheetData><mergeCells count="1"><mergeCell ref="A$rowIndex:K$rowIndex"/></mergeCells>
                <pageMargins left="0.25" right="0.25" top="0.4" bottom="0.4" header="0.2" footer="0.2"/>
                <pageSetup paperSize="9" orientation="landscape" fitToWidth="1" fitToHeight="0"/></worksheet>""")
        }

        fun departure(trip: TripEntity, zone: ZoneId) {
            // The Windows Excel date system counts from 1899-12-30 for all modern dates.
            val day = Instant.ofEpochMilli(trip.startTime).atZone(zone).toLocalDate()
            number(day.toEpochDay() + 25569L, Style.DATE)
            time(trip.startTime, zone)
        }

        fun time(millis: Long, zone: ZoneId) {
            val local = Instant.ofEpochMilli(millis).atZone(zone).toLocalTime()
            number((local.hour * 60 + local.minute) / 1440.0, Style.TIME)
        }

        private fun ref() = "${'A' + column++}$rowIndex"

        fun number(value: Number, style: Style = Style.NUMBER) {
            out.write("""<c r="${ref()}" s="${style.ordinal}" t="n"><v>$value</v></c>""")
        }

        fun empty(style: Style) {
            out.write("""<c r="${ref()}" s="${style.ordinal}"/>""")
        }

        fun text(value: String, style: Style = Style.TEXT) {
            // Inline strings keep user-supplied text literal even when it begins with "=".
            val escaped = invalidXml.replace(value, "").take(32767)
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            out.write("""<c r="${ref()}" s="${style.ordinal}" t="inlineStr"><is><t xml:space="preserve">$escaped</t></is></c>""")
        }
    }

    private val invalidXml = Regex("""[\x00-\x08\x0B\x0C\x0E-\x1F\uFFFE\uFFFF]""")

    /** Cell formats in stylesheet order; PLAIN stays first because index 0 also formats untouched cells. */
    private enum class Style(
        val font: Int = 0, val fill: Int = 0, val border: Int = 0, val format: Int = 0,
        val align: String = "left", val vertical: String = "center", val wrap: Boolean = false,
    ) {
        PLAIN, TITLE(font = 2), LABEL(font = 3),
        HEADER(font = 1, fill = 2, border = 2, wrap = true),
        HEADER_CENTER(font = 1, fill = 2, border = 2, align = "center", wrap = true),
        HEADER_RIGHT(font = 1, fill = 2, border = 2, align = "right", wrap = true),
        TEXT(border = 1, vertical = "top", wrap = true),
        DATE(border = 1, format = 164, vertical = "top"),
        TIME(border = 1, format = 165, align = "center", vertical = "top"),
        NUMBER(border = 1, format = 4, align = "right", vertical = "top"),
        EXTRA(border = 1, format = 166, align = "right", vertical = "top"),
        TOTAL(font = 1, fill = 2, border = 3),
        TOTAL_NUMBER(font = 1, fill = 2, border = 3, format = 4, align = "right"),
    }

    /** Quiet greys as in the PDF report, with dark blue only for the title, column names and total. */
    private fun Writer.styles() {
        val ink = """<color rgb="FF20252D"/>"""
        val blue = """<color rgb="FF1F3A5F"/>"""
        write("""<styleSheet xmlns="$MAIN"><numFmts count="3">
            <numFmt numFmtId="164" formatCode="d\.\ m\.\ yyyy"/>
            <numFmt numFmtId="165" formatCode="hh:mm"/>
            <numFmt numFmtId="166" formatCode="#,##0.00;-#,##0.00;&quot;–&quot;"/>
            </numFmts><fonts count="4">
            <font><sz val="11"/>$ink<name val="Calibri"/></font>
            <font><b/><sz val="11"/>$blue<name val="Calibri"/></font>
            <font><b/><sz val="16"/>$blue<name val="Calibri"/></font>
            <font><sz val="11"/><color rgb="FF5E6570"/><name val="Calibri"/></font>
            </fonts><fills count="3">
            <fill><patternFill patternType="none"/></fill>
            <fill><patternFill patternType="gray125"/></fill>
            <fill><patternFill patternType="solid"><fgColor rgb="FFEFF2F6"/></patternFill></fill>
            </fills><borders count="4"><border/>
            <border><bottom style="thin"><color rgb="FFDADEE4"/></bottom></border>
            <border><bottom style="thin">$blue</bottom></border>
            <border><top style="thin">$blue</top></border></borders>
            <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
            <cellXfs count="${Style.entries.size}">""")
        for (style in Style.entries) {
            write("""<xf numFmtId="${style.format}" fontId="${style.font}" fillId="${style.fill}" borderId="${style.border}" xfId="0"
                applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment
                horizontal="${style.align}" vertical="${style.vertical}" wrapText="${if (style.wrap) 1 else 0}"/></xf>""")
        }
        write("""</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""")
    }
}
