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

/** Stream a single-sheet Office Open XML workbook without loading receipt files or GPS points. */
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
        val period = formatMonth(month)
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
                val sheet = Sheet(this, "Mesečni obračun kilometrine   ·   $period", settings,
                    listOf(16, 13, 13, 50, 26, 34, 24, 15, 21, 20, 19, 19))
                sheet.header("Datum", "Odhod", "Prihod", "Relacija", "Namen poti", "Opis", "Vozilo",
                    "Kilometri", "Kilometrina EUR", "Parkirnina EUR", "Cestnina EUR", "Skupaj EUR")
                rows.forEach { trip ->
                    val vehicle = listOf(trip.vehicleName, trip.registrationPlate).filter(String::isNotBlank).joinToString("\n")
                    sheet.row {
                        departure(trip, zone)
                        time(requireNotNull(trip.endTime), zone)
                        text(formatTripRoute(trip, shorten = false))
                        text(trip.purpose)
                        text(trip.description)
                        text(vehicle)
                        number(trip.distanceMeters / 1000.0, Style.KM)
                        number(tripCompensation(trip))
                        number(trip.parkingCents / 100.0)
                        number(trip.tollsCents / 100.0)
                        number(tripTotalCost(trip), Style.AMOUNT)
                    }
                }
                sheet.total(tripCountLabel(summary.tripCount), 7) {
                    number(summary.distanceKm, Style.TOTAL_KM)
                    number(summary.mileageAmount, Style.TOTAL_EUR)
                    number(summary.parkingAmount, Style.TOTAL_EUR)
                    number(summary.tollsAmount, Style.TOTAL_EUR)
                    number(summary.totalAmount, Style.TOTAL_EUR)
                }
            }
        }
    }

    private fun ZipOutputStream.part(path: String, body: Writer.() -> Unit) {
        putNextEntry(ZipEntry(path))
        val writer = bufferedWriter(Charsets.UTF_8)
        writer.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        writer.body()
        writer.flush()
        closeEntry()
    }

    private class Sheet(
        private val out: Writer, title: String, settings: AppSettings, private val widths: List<Int>,
    ) {
        private var rowIndex = 0
        private var column = 0
        private val last = 'A' + widths.lastIndex

        init {
            out.write("""<worksheet xmlns="$MAIN"><sheetPr><pageSetUpPr fitToPage="1"/></sheetPr>
                <sheetViews><sheetView workbookViewId="0" showGridLines="0">
                <pane ySplit="3" topLeftCell="A4" activePane="bottomLeft" state="frozen"/>
                <selection pane="bottomLeft" activeCell="A4" sqref="A4"/>
                </sheetView></sheetViews><cols>""")
            widths.forEachIndexed { index, width ->
                out.write("""<col min="${index + 1}" max="${index + 1}" width="$width" customWidth="1"/>""")
            }
            out.write("</cols><sheetData>")
            row(34) { text(title, Style.TITLE) }
            row(32) {
                text("Voznik", Style.KEY)
                text(settings.driverName.ifBlank { "—" })
                column = 3
                text("Podjetje", Style.KEY)
                text(settings.companyName.ifBlank { "—" })
            }
        }

        fun header(vararg labels: String) = row(30) { labels.forEach { text(it, Style.HEADER) } }

        fun row(height: Int? = null, body: Sheet.() -> Unit) {
            rowIndex++
            column = 0
            val size = if (height == null) "" else """ ht="$height" customHeight="1""""
            out.write("""<row r="$rowIndex"$size>""")
            body()
            out.write("</row>")
        }

        fun total(count: String, labelColumns: Int, values: Sheet.() -> Unit) {
            val end = rowIndex
            row(28) {
                text("Skupaj   ·   $count", Style.TOTAL)
                column = labelColumns
                values()
            }
            out.write("</sheetData>")
            if (end > 3) out.write("""<autoFilter ref="A3:$last$end"/>""")
            out.write("""<mergeCells count="4"><mergeCell ref="A1:${last}1"/><mergeCell ref="B2:C2"/>
                <mergeCell ref="E2:${last}2"/><mergeCell ref="A$rowIndex:${'A' + labelColumns - 1}$rowIndex"/></mergeCells>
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

        fun number(value: Number, style: Style = Style.EUR) {
            out.write("""<c r="${ref()}" s="${style.ordinal}" t="n"><v>$value</v></c>""")
        }

        fun text(value: String, style: Style = Style.TEXT) {
            // Inline strings keep user-supplied text literal even when it begins with "=".
            val escaped = invalidXml.replace(value, "").take(32767)
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            out.write("""<c r="${ref()}" s="${style.ordinal}" t="inlineStr"><is><t xml:space="preserve">$escaped</t></is></c>""")
        }
    }

    private val invalidXml = Regex("""[\x00-\x08\x0B\x0C\x0E-\x1F\uFFFE\uFFFF]""")

    private enum class Style(val font: Int = 0, val fill: Int = 0, val format: Int = 0) {
        TEXT, TITLE(1, 2), HEADER(2, 3), KEY(3, 4), DATE(format = 164), TIME(format = 165),
        KM(format = 4), EUR(format = 166), AMOUNT(3, 4, 166),
        TOTAL(2, 2), TOTAL_KM(2, 2, 4), TOTAL_EUR(2, 2, 166),
    }

    private fun Writer.styles() {
        write("""<styleSheet xmlns="$MAIN"><numFmts count="3">
            <numFmt numFmtId="164" formatCode="dd\.mm\.yyyy"/>
            <numFmt numFmtId="165" formatCode="hh:mm"/>
            <numFmt numFmtId="166" formatCode="#,##0.00&quot; €&quot;"/>
            </numFmts><fonts count="4">
            <font><sz val="11"/><color rgb="FF203447"/><name val="Calibri"/></font>
            <font><b/><sz val="16"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
            <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
            <font><b/><sz val="11"/><color rgb="FF164D58"/><name val="Calibri"/></font>
            </fonts><fills count="5">
            <fill><patternFill patternType="none"/></fill>
            <fill><patternFill patternType="gray125"/></fill>
            <fill><patternFill patternType="solid"><fgColor rgb="FF153750"/></patternFill></fill>
            <fill><patternFill patternType="solid"><fgColor rgb="FF176D73"/></patternFill></fill>
            <fill><patternFill patternType="solid"><fgColor rgb="FFE3F2F1"/></patternFill></fill>
            </fills><borders count="2"><border/><border><bottom style="thin"><color rgb="FFD7E1E9"/></bottom></border></borders>
            <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
            <cellXfs count="${Style.entries.size}">""")
        for (style in Style.entries) {
            val horizontal = when (style) {
                Style.DATE, Style.TIME, Style.HEADER -> "center"
                else -> if (style.format == 0) "left" else "right"
            }
            write("""<xf numFmtId="${style.format}" fontId="${style.font}" fillId="${style.fill}" borderId="1" xfId="0"
                applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1">
                <alignment horizontal="$horizontal" vertical="center" wrapText="1"/></xf>""")
        }
        write("""</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""")
    }
}
