package si.lukabencina.kilometrina.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import si.lukabencina.kilometrina.data.*
import java.io.File
import java.math.BigDecimal
import java.util.UUID

/** Costs that recur, most frequent first. Totals converted from old backups are not single payments. */
internal fun frequentExpenses(expenses: List<ExpenseEntity>, limit: Int = 4): List<Pair<String, Int>> = expenses
    .filterNot { it.id.startsWith("legacy-") }
    .groupBy { it.kind to it.amountCents }
    .entries
    .sortedWith(compareByDescending<Map.Entry<Pair<String, Int>, List<ExpenseEntity>>> { it.value.size }
        .thenByDescending { entry -> entry.value.maxOf { it.createdAt } })
    .take(limit)
    .map { it.key }

private fun amountText(cents: Int): String =
    BigDecimal.valueOf(cents.toLong(), 2).toPlainString().replace('.', ',')

/** Private folder for a receipt chosen before its cost is saved. Abandoned files are removed after a day. */
private fun receiptDraftDirectory(context: android.content.Context): File =
    File(context.cacheDir, "expense-camera").apply {
        mkdirs()
        val expired = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        listFiles()?.filter { it.lastModified() < expired }?.forEach { it.delete() }
    }

/**
 * Opens on the entry form when the trip has no costs yet, otherwise on the list.
 * A saved or cancelled form returns to where it was opened from.
 */
@Composable
fun ExpenseManagerDialog(
    tripId: Long,
    expenses: List<ExpenseEntity>,
    attachments: List<AttachmentSummary>,
    onSave: suspend (ExpenseEntity) -> Unit,
    onDelete: suspend (String) -> Unit,
    onReceipt: suspend (String, Long, String, String, ByteArray) -> Unit,
    onDismiss: () -> Unit,
    copyReceipt: (suspend (AttachmentSummary, java.io.OutputStream) -> Unit)? = null,
    tripLabel: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries = expenses.filter { it.tripId == tripId }
    val openedOnForm = rememberSaveable(tripId) { entries.isEmpty() }
    var formOpen by rememberSaveable(tripId) { mutableStateOf(openedOnForm) }

    var id by rememberSaveable(tripId) { mutableStateOf(UUID.randomUUID().toString()) }
    var editing by rememberSaveable(tripId) { mutableStateOf(false) }
    var kind by rememberSaveable(tripId) { mutableStateOf(ExpenseKinds.PARKING) }
    var amount by rememberSaveable(tripId) { mutableStateOf("") }
    var note by rememberSaveable(tripId) { mutableStateOf("") }
    var noteOpen by rememberSaveable(tripId) { mutableStateOf(false) }
    var receiptPath by rememberSaveable(tripId) { mutableStateOf<String?>(null) }
    var receiptName by rememberSaveable(tripId) { mutableStateOf("") }
    var receiptMime by rememberSaveable(tripId) { mutableStateOf("") }
    var cameraPath by rememberSaveable(tripId) { mutableStateOf<String?>(null) }

    var error by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var discardDraft by remember { mutableStateOf(false) }

    val original = if (editing) entries.firstOrNull { it.id == id } else null
    val dirty = receiptPath != null || if (original != null) {
        kind != original.kind || amount != amountText(original.amountCents) || note.trim() != original.note
    } else amount.isNotBlank() || note.isNotBlank()

    fun setReceipt(path: String?, name: String = "", mime: String = "") {
        receiptPath?.takeIf { it != path }?.let { File(it).delete() }
        receiptPath = path; receiptName = name; receiptMime = mime
    }
    fun openForm(expense: ExpenseEntity?) {
        setReceipt(null)
        id = expense?.id ?: UUID.randomUUID().toString()
        editing = expense != null
        kind = expense?.kind ?: kind
        amount = expense?.let { amountText(it.amountCents) }.orEmpty()
        note = expense?.note.orEmpty()
        noteOpen = note.isNotBlank()
        error = null; feedback = null
        formOpen = true
    }
    fun leaveForm() {
        setReceipt(null)
        error = null; feedback = null; discardDraft = false
        if (openedOnForm && !editing) onDismiss() else formOpen = false
    }
    fun requestClose() {
        when {
            busy -> Unit
            !formOpen -> onDismiss()
            dirty -> discardDraft = true
            else -> leaveForm()
        }
    }
    fun save(another: Boolean) {
        if (busy) return
        val cents = ExpenseRules.parseCents(amount)
        if (cents == null) {
            error = "Vnesi znesek, večji od nič, z največ dvema decimalkama."
            return
        }
        busy = true; error = null; feedback = null
        val expense = ExpenseEntity(id, tripId, kind, cents, note.trim())
        scope.launch {
            var stored = false
            try {
                onSave(expense)
                stored = true
                receiptPath?.let { path ->
                    val bytes = withContext(Dispatchers.IO) { File(path).inputStream().use(AttachmentInput::read) }
                    onReceipt(expense.id, tripId, receiptName, receiptMime, bytes)
                    setReceipt(null)
                }
                if (another) {
                    openForm(null)
                    feedback = "Shranjeno: ${ExpenseKinds.label(expense.kind)} ${formatMoney(cents / 100.0)}"
                } else leaveForm()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                // The same id is kept, so trying again updates this cost instead of adding a second one.
                error = if (stored) "Strošek je shranjen, račun pa ne. ${failure.message ?: "Poskusi znova."}"
                else failure.message ?: "Shranjevanje ni uspelo."
            } finally { busy = false }
        }
    }

    LaunchedEffect(Unit) {
        // The system may clear the cache while the app is in the background.
        if (receiptPath?.let { File(it).exists() } == false) {
            setReceipt(null); error = "Izbrani račun ni več na voljo. Dodaj ga znova."
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; error = null
        scope.launch {
            try {
                val (file, name, mime) = withContext(Dispatchers.IO) {
                    val mime = context.contentResolver.getType(uri).orEmpty()
                    require(mime == "application/pdf" || mime.startsWith("image/")) { "Podprte so slike in PDF dokumenti." }
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: "Račun"
                    val data = context.contentResolver.openInputStream(uri)?.use(AttachmentInput::read)
                        ?: throw IllegalStateException("Računa ni bilo mogoče prebrati.")
                    val file = File(receiptDraftDirectory(context), UUID.randomUUID().toString())
                    file.writeBytes(data)
                    Triple(file, name, mime)
                }
                setReceipt(file.absolutePath, name, mime)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Računa ni bilo mogoče dodati." }
            finally { busy = false }
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val path = cameraPath
        cameraPath = null
        if (path != null) {
            val size = File(path).length()
            if (success && size in 1..AttachmentInput.MAX_BYTES.toLong()) {
                setReceipt(path, "racun-${formatDate(System.currentTimeMillis()).replace(" ", "")}.jpg", "image/jpeg")
            } else {
                File(path).delete()
                if (success) error = if (size == 0L) "Fotografije ni bilo mogoče shraniti." else "Fotografija je večja od 10 MB."
            }
        }
    }
    fun takePhoto() {
        error = null
        try {
            val file = File(receiptDraftDirectory(context), "${UUID.randomUUID()}.jpg")
            cameraPath = file.absolutePath
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
        } catch (failure: Exception) {
            cameraPath?.let { File(it).delete() }; cameraPath = null
            error = "Fotoaparata ni bilo mogoče odpreti. Račun lahko izbereš iz datotek."
        }
    }
    fun pickFile() {
        error = null
        try { picker.launch(arrayOf("image/*", "application/pdf")) }
        catch (failure: Exception) { error = "Izbirnika datotek ni bilo mogoče odpreti." }
    }
    fun openReceipt(receipt: AttachmentSummary) {
        val copy = copyReceipt ?: return
        busy = true; error = null
        scope.launch {
            try { openAttachment(context, receipt, copy) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = "Računa ni bilo mogoče odpreti. Preveri, ali imaš nameščen pregledovalnik." }
            finally { busy = false }
        }
    }

    Dialog(onDismissRequest = ::requestClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
        ) {
            Column {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Text(
                        when { !formOpen -> "Stroški vožnje"; editing -> "Uredi strošek"; else -> "Nov strošek" },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    tripLabel?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (formOpen) {
                        ExpenseForm(
                            focusKey = id.takeUnless { editing },
                            kind = kind, onKind = { kind = it },
                            amount = amount,
                            onAmount = { text ->
                                amount = text.filter { it.isDigit() || it == ',' || it == '.' }.replace('.', ',').take(10)
                                error = null
                            },
                            suggestions = if (editing) emptyList() else remember(expenses) { frequentExpenses(expenses) },
                            onSuggestion = { (newKind, cents) -> kind = newKind; amount = amountText(cents); error = null },
                            note = note, noteOpen = noteOpen, onNote = { note = it.take(500) }, onOpenNote = { noteOpen = true },
                            savedReceipt = original?.attachmentId?.let { saved -> attachments.firstOrNull { it.id == saved } },
                            newReceiptName = receiptName.takeIf { receiptPath != null },
                            onRemoveReceipt = { setReceipt(null) },
                            onOpenReceipt = if (copyReceipt != null) ::openReceipt else null,
                            onPhoto = ::takePhoto, onFile = ::pickFile,
                            enabled = !busy,
                        )
                        if (editing) TextButton(enabled = !busy, onClick = { confirmDelete = true }) {
                            Text("Izbriši strošek", color = MaterialTheme.colorScheme.error)
                        } else TextButton(enabled = !busy, onClick = { save(another = true) }) {
                            Text("Shrani in dodaj še enega")
                        }
                    } else {
                        ExpenseList(
                            entries = entries, attachments = attachments, enabled = !busy,
                            onEdit = ::openForm, onOpenReceipt = if (copyReceipt != null) ::openReceipt else null,
                        )
                    }
                }
                HorizontalDivider()
                val message = error ?: feedback
                message?.let {
                    Text(
                        it,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
                        color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(enabled = !busy, onClick = ::requestClose) { Text(if (formOpen) "Prekliči" else "Zapri") }
                    Spacer(Modifier.width(8.dp))
                    if (formOpen) Button(enabled = !busy, onClick = { save(another = false) }) { Text(if (busy) "Shranjujem …" else "Shrani") }
                    else Button(enabled = !busy, onClick = { openForm(null) }) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Dodaj strošek")
                    }
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Izbrišem strošek?") },
        text = { Text("Znesek bo odstranjen iz seštevka. Morebitni račun ostane med prilogami vožnje.") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try { onDelete(id); confirmDelete = false; leaveForm() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message ?: "Brisanje ni uspelo."; confirmDelete = false }
                finally { busy = false }
            }
        }) { Text("Izbriši") } }, dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Prekliči") } })
    if (discardDraft) AlertDialog(onDismissRequest = { discardDraft = false },
        title = { Text("Zaprem brez shranjevanja?") },
        text = { Text("Neshranjeni vnos bo zavržen. Že shranjeni stroški ostanejo pri vožnji.") },
        confirmButton = { TextButton(onClick = ::leaveForm) { Text("Zavrzi vnos") } },
        dismissButton = { TextButton(onClick = { discardDraft = false }) { Text("Nadaljuj vnos") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpenseForm(
    focusKey: String?,
    kind: String,
    onKind: (String) -> Unit,
    amount: String,
    onAmount: (String) -> Unit,
    suggestions: List<Pair<String, Int>>,
    onSuggestion: (Pair<String, Int>) -> Unit,
    note: String,
    noteOpen: Boolean,
    onNote: (String) -> Unit,
    onOpenNote: () -> Unit,
    savedReceipt: AttachmentSummary?,
    newReceiptName: String?,
    onRemoveReceipt: () -> Unit,
    onOpenReceipt: ((AttachmentSummary) -> Unit)?,
    onPhoto: () -> Unit,
    onFile: () -> Unit,
    enabled: Boolean,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusKey) {
        if (focusKey != null) {
            delay(150) // The dialog window must have focus before it can show the keyboard.
            focus.requestFocus()
            keyboard?.show()
        }
    }
    val kinds = listOf(ExpenseKinds.PARKING, ExpenseKinds.TOLL)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        kinds.forEachIndexed { index, value ->
            SegmentedButton(
                selected = kind == value, enabled = enabled, onClick = { onKind(value) },
                shape = SegmentedButtonDefaults.itemShape(index, kinds.size),
            ) { Text(ExpenseKinds.label(value)) }
        }
    }
    OutlinedTextField(
        value = amount, onValueChange = onAmount, enabled = enabled,
        label = { Text("Znesek") }, suffix = { Text("€") }, singleLine = true,
        textStyle = MaterialTheme.typography.headlineSmall,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
    if (suggestions.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(suggestions) { suggestion ->
            SuggestionChip(enabled = enabled, onClick = { onSuggestion(suggestion) }, label = {
                Text("${ExpenseKinds.label(suggestion.first)} ${formatMoney(suggestion.second / 100.0)}")
            })
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (newReceiptName != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AttachFile, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(newReceiptName, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(enabled = enabled, onClick = onRemoveReceipt) { Icon(Icons.Outlined.Close, contentDescription = "Odstrani račun") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (savedReceipt == null) "Račun (neobvezno)" else "Račun: ${savedReceipt.displayName}",
                    Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (savedReceipt != null && onOpenReceipt != null) {
                    TextButton(enabled = enabled, onClick = { onOpenReceipt(savedReceipt) }) { Text("Odpri") }
                }
            }
            val padding = PaddingValues(horizontal = 8.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = enabled, onClick = onPhoto, contentPadding = padding, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Fotografiraj", Modifier.padding(start = 6.dp), maxLines = 1)
                }
                OutlinedButton(enabled = enabled, onClick = onFile, contentPadding = padding, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Iz datotek", Modifier.padding(start = 6.dp), maxLines = 1)
                }
            }
        }
    }
    if (noteOpen) OutlinedTextField(value = note, onValueChange = onNote, enabled = enabled,
        label = { Text("Opomba") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
    else TextButton(enabled = enabled, onClick = onOpenNote) { Text("Dodaj opombo") }
}

@Composable
private fun ExpenseList(
    entries: List<ExpenseEntity>,
    attachments: List<AttachmentSummary>,
    enabled: Boolean,
    onEdit: (ExpenseEntity) -> Unit,
    onOpenReceipt: ((AttachmentSummary) -> Unit)?,
) {
    if (entries.isEmpty()) {
        Text("Pri tej vožnji ni stroškov.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    CostLine("Skupaj · ${expenseCountLabel(entries.size)}", entries.sumOf { it.amountCents.toLong() } / 100.0, emphasized = true)
    entries.forEach { expense ->
        val receipt = attachments.firstOrNull { it.id == expense.attachmentId }
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Row(
                Modifier.fillMaxWidth().clickable(enabled = enabled, onClickLabel = "Uredi strošek") { onEdit(expense) }
                    .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(ExpenseKinds.label(expense.kind), style = MaterialTheme.typography.titleMedium)
                    if (expense.note.isNotBlank()) Text(expense.note, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(
                        enabled = enabled, contentPadding = PaddingValues(0.dp),
                        onClick = { if (receipt != null && onOpenReceipt != null) onOpenReceipt(receipt) else onEdit(expense) },
                    ) { Text(if (receipt != null) "Odpri račun" else "Dodaj račun") }
                }
                Text(formatMoney(expense.amountCents / 100.0), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
