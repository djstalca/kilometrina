package si.lukabencina.kilometrina.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import si.lukabencina.kilometrina.data.AttachmentSummary

/** Builds the complete file first, so a failed export never leaves half a report at the chosen location. */
internal suspend fun exportToUri(context: Context, uri: Uri, write: suspend (OutputStream) -> Unit) =
    withContext(Dispatchers.IO) {
        val temporary = File.createTempFile("report-", ".tmp", context.cacheDir)
        try {
            temporary.outputStream().use { write(it) }
            context.contentResolver.openForReplace(uri).use { output ->
                temporary.inputStream().use { it.copyTo(output) }
            }
        } finally {
            temporary.delete()
        }
    }

/** Plain "w" can keep the tail of a longer existing file. A few providers do not support "wt". */
internal fun ContentResolver.openForReplace(uri: Uri): OutputStream {
    val truncating = try {
        openOutputStream(uri, "wt")
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: UnsupportedOperationException) {
        null
    } catch (_: FileNotFoundException) {
        null
    }
    return truncating ?: openOutputStream(uri, "w") ?: error("Datoteke ni bilo mogoče odpreti za zapis.")
}

/** Copies an attachment to the private preview cache and opens it in the user's viewer. */
internal suspend fun openAttachment(
    context: Context,
    attachment: AttachmentSummary,
    copy: suspend (AttachmentSummary, OutputStream) -> Unit,
) {
    val file = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "receipt-preview").apply { mkdirs() }
        val suffix = when (attachment.mimeType) {
            "application/pdf" -> ".pdf"; "image/png" -> ".png"; "image/webp" -> ".webp"
            "image/heic" -> ".heic"; "image/heif" -> ".heif"; "image/gif" -> ".gif"
            "image/bmp" -> ".bmp"; "image/tiff" -> ".tif"; "image/svg+xml" -> ".svg"
            "image/jpeg" -> ".jpg"; else -> ".bin"
        }
        File(directory, "receipt-${attachment.id}$suffix").also { target ->
            target.outputStream().use { copy(attachment, it) }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    context.startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, attachment.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )
}
