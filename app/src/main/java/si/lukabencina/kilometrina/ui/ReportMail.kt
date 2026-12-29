package si.lukabencina.kilometrina.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import si.lukabencina.kilometrina.data.AppSettings
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.TripKinds

internal const val EXCEL_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
private const val PDF_MIME = "application/pdf"

internal data class MailClient(val packageName: String, val label: String)

/** mailto identifies mail apps, but only SEND_MULTIPLE can carry both attachments. */
@Suppress("DEPRECATION")
internal suspend fun mailClients(context: Context): List<MailClient> = withContext(Dispatchers.IO) {
    val manager = context.packageManager
    val compose = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
    manager.queryIntentActivities(compose, PackageManager.MATCH_DEFAULT_ONLY)
        .distinctBy { it.activityInfo.packageName }
        .mapNotNull { result ->
            val name = result.activityInfo.packageName
            val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").setPackage(name)
            if (send.resolveActivity(manager) == null) null
            else MailClient(name, result.activityInfo.applicationInfo.loadLabel(manager).toString())
        }.sortedBy { it.label }
}

/** PDF, workbook and message must describe exactly the same completed business trips. */
internal fun List<TripEntity>.forReport(month: YearMonth): List<TripEntity> {
    val included = filter {
        it.endTime != null && it.tripKind == TripKinds.BUSINESS && tripMonth(it) == month
    }.sortedBy { it.startTime }
    require(included.isNotEmpty()) { "V izbranem mesecu ni zaključenih službenih voženj." }
    return included
}

internal suspend fun prepareReportMail(
    context: Context,
    client: MailClient,
    month: YearMonth,
    settings: AppSettings,
    trips: List<TripEntity>,
): Intent = withContext(Dispatchers.IO) {
    val report = trips.forReport(month)
    val root = File(context.cacheDir, "monthly-mail")
    // Each draft gets its own files. Never overwrite an earlier draft of the same month.
    val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
    root.listFiles()?.filter { it.isDirectory && it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
    val directory = File(root, UUID.randomUUID().toString())
    check(directory.mkdirs()) { "Mape za priponki ni bilo mogoče ustvariti. Preveri prostor na telefonu." }
    try {
        val pdf = File(directory, "kilometrina-$month.pdf")
        val workbook = File(directory, "kilometrina-$month.xlsx")
        pdf.outputStream().use { PdfReportExporter.write(it, report, month, settings) }
        workbook.outputStream().buffered().use {
            ExcelExporter.write(it, report, month, settings)
        }
        check(pdf.length() > 0 && workbook.length() > 0) { "Priponk ni bilo mogoče pripraviti." }

        val streams = arrayListOf(pdf, workbook).mapTo(ArrayList<Uri>()) {
            FileProvider.getUriForFile(context, "${context.packageName}.files", it)
        }
        val period = formatMonth(month).lowercase()
        val types = arrayOf(PDF_MIME, EXCEL_MIME)
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            setPackage(client.packageName)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, types)
            putExtra(Intent.EXTRA_SUBJECT, "Obračun kilometrine za $period")
            putExtra(Intent.EXTRA_TEXT, "Pozdravljeni,\n\nv prilogi pošiljam obračun kilometrine za $period.")
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, streams)
            clipData = ClipData(ClipDescription("Obračun kilometrine", types), ClipData.Item(streams[0])).apply {
                addItem(ClipData.Item(streams[1]))
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } catch (failure: Throwable) {
        directory.deleteRecursively()
        throw failure
    }
}
