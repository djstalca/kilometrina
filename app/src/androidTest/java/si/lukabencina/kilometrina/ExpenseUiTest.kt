package si.lukabencina.kilometrina

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import si.lukabencina.kilometrina.data.*
import si.lukabencina.kilometrina.ui.*

class ExpenseUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun savesSeparatePaymentsInOneGoAndClosesAfterTheLast() {
        val entries=mutableStateOf<List<ExpenseEntity>>(emptyList());var dismissed=false
        compose.setContent { MaterialTheme { ExpenseManagerDialog(14,entries.value,emptyList(),
            onSave={ e->entries.value=entries.value.filterNot { it.id==e.id }+e },
            onDelete={},onReceipt={_,_,_,_,_->},onDismiss={dismissed=true}) } }
        // A trip without costs opens straight on the form.
        compose.onNodeWithText("Cestnina").performClick()
        compose.onNodeWithText("Znesek").performTextInput("1,10")
        compose.onNodeWithText("Shrani in dodaj še enega").performScrollTo().performClick()
        compose.waitUntil(10_000) { entries.value.size==1 }
        compose.onNodeWithText("Shranjeno: Cestnina",substring=true).assertIsDisplayed()
        compose.runOnIdle { assertFalse(dismissed) }
        // The kind is kept for the next toll and an amount used before is offered as one tap.
        compose.onNode(hasText("Cestnina 1,10",substring=true) and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("Shrani").performClick()
        compose.waitUntil(10_000) { dismissed }
        compose.runOnIdle {
            assertEquals(listOf(110,110),entries.value.map { it.amountCents })
            assertEquals(setOf(ExpenseKinds.TOLL),entries.value.map { it.kind }.toSet())
            assertEquals(2,entries.value.map { it.id }.toSet().size)
        }
    }

    @Test fun listOpensAnEntryForEditingAndDeletionAndReturnsToTheList() {
        val entries=mutableStateOf(listOf(ExpenseEntity("a",14,ExpenseKinds.PARKING,340,"Garaža",1),ExpenseEntity("b",14,ExpenseKinds.TOLL,110,"",2),
            ExpenseEntity("other",15,ExpenseKinds.TOLL,990,"Druga vožnja",3)))
        compose.setContent { MaterialTheme { ExpenseManagerDialog(14,entries.value,emptyList(),
            onSave={ e->entries.value=entries.value.map { if(it.id==e.id) e else it } },
            onDelete={ id->entries.value=entries.value.filterNot { it.id==id } },onReceipt={_,_,_,_,_->},onDismiss={fail("List must stay open")}) } }
        compose.onNodeWithText("Druga vožnja").assertDoesNotExist()
        compose.onNodeWithText("Garaža").performClick()
        compose.onNodeWithText("Znesek").assertTextContains("3,40").performTextReplacement("4.50")
        compose.onNodeWithText("Shrani").performClick()
        compose.onNodeWithText("Stroški vožnje").assertIsDisplayed()
        compose.runOnIdle { assertEquals(450,entries.value.first { it.id=="a" }.amountCents) }
        compose.onNodeWithText("Garaža").performClick()
        compose.onNodeWithText("Izbriši strošek").performScrollTo().performClick()
        // A destructive action is confirmed separately.
        compose.onNodeWithText("Izbrišem strošek?").assertExists()
        compose.runOnIdle { assertEquals(3,entries.value.size) }
        compose.onNodeWithText("Izbriši").performClick()
        compose.onNodeWithText("Stroški vožnje").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("b","other"),entries.value.map { it.id }) }
    }

    @Test fun invalidInputAndFailedSaveKeepDraftVisible() {
        var dismissed=false
        compose.setContent { MaterialTheme { ExpenseManagerDialog(14,emptyList(),emptyList(),
            onSave={ throw IllegalStateException("Preizkus napake") },onDelete={},onReceipt={_,_,_,_,_->},onDismiss={dismissed=true}) } }
        compose.onNodeWithText("Znesek").performTextInput("0")
        compose.onNodeWithText("Shrani").performClick()
        compose.onNodeWithText("Vnesi znesek, večji od nič, z največ dvema decimalkama.").assertIsDisplayed()
        compose.onNodeWithText("Znesek").performTextReplacement("2,20")
        compose.onNodeWithText("Shrani").performClick()
        compose.onNodeWithText("Preizkus napake").assertIsDisplayed()
        compose.onNodeWithText("Znesek").assertTextContains("2,20")
        compose.onNodeWithText("Prekliči").performClick()
        compose.onNodeWithText("Zaprem brez shranjevanja?").assertExists()
        compose.runOnIdle { assertFalse(dismissed) }
        compose.onNodeWithText("Zavrzi vnos").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test fun activeTripCanOpenCostsWithoutStoppingAndFinishWhileDialogRemains() {
        val trip=TripEntity(id=14,startTime=1000,startLat=46.0,startLon=14.0,startAddress="Dom")
        val state=mutableStateOf(HomeUiState(activeTrip=trip,recoveryRequired=true))
        val opened=mutableStateOf<Long?>(null);var stopped=false
        val saved=mutableStateOf<ExpenseEntity?>(null)
        compose.setContent { MaterialTheme {
            HomeScreen(state.value,{_,_,_->},{stopped=true},{},{},{},{},{},onOpenExpenses={opened.value=it})
            opened.value?.let { id -> ExpenseManagerDialog(id,emptyList(),emptyList(),
                onSave={saved.value=it},onDelete={},onReceipt={_,_,_,_,_->},onDismiss={opened.value=null}) }
        } }
        compose.onNodeWithText("Dodaj strošek").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(14L,opened.value);assertFalse(stopped);state.value=HomeUiState(trips=listOf(trip.copy(endTime=2000))) }
        compose.onNodeWithText("Znesek").performTextInput("2,20")
        compose.onNodeWithText("Shrani").performClick()
        compose.waitUntil(10_000) { opened.value==null }
        compose.runOnIdle { assertEquals(14L,saved.value!!.tripId) }
        compose.onNodeWithText("Začni vožnjo").assertExists()
    }

    @Test fun cancellingFilePickerAndCameraKeepsTheDraft() {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        compose.setContent { MaterialTheme { ExpenseManagerDialog(14,emptyList(),emptyList(),
            onSave={},onDelete={},onReceipt={_,_,_,_,_->fail("Cancelled receipt must not be saved")},onDismiss={}) } }
        compose.onNodeWithText("Znesek").performTextInput("6,00")
        for((action,label) in listOf(android.content.Intent.ACTION_OPEN_DOCUMENT to "Iz datotek", "android.media.action.IMAGE_CAPTURE" to "Fotografiraj")) {
            val monitor=object:android.app.Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent:android.content.Intent):android.app.Instrumentation.ActivityResult? =
                    if(intent.action==action) android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED,null) else null
            }
            instrumentation.addMonitor(monitor)
            try {
                compose.onNodeWithText(label).performScrollTo().performClick()
                compose.waitForIdle()
                compose.onNodeWithText("Račun (neobvezno)").assertExists()
                compose.onNodeWithText("Znesek").assertTextContains("6,00")
            } finally { instrumentation.removeMonitor(monitor) }
        }
    }

    @Test fun receiptIsChosenBeforeSavingAndAttachedToTheSameCost() {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val directory=java.io.File(context.cacheDir,"expense-camera").apply { mkdirs() }
        val pdf=java.io.File(directory,"test-receipt.pdf").apply { writeBytes("%PDF-test-receipt".toByteArray()) }
        val pdfUri=androidx.core.content.FileProvider.getUriForFile(context,"${context.packageName}.files",pdf)
        val monitor=object:android.app.Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:android.content.Intent):android.app.Instrumentation.ActivityResult? {
                if(intent.action==android.content.Intent.ACTION_OPEN_DOCUMENT)
                    return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,android.content.Intent().setData(pdfUri))
                if(intent.action=="android.media.action.IMAGE_CAPTURE") {
                    @Suppress("DEPRECATION")
                    val uri=intent.getParcelableExtra<android.net.Uri>(android.provider.MediaStore.EXTRA_OUTPUT)!!
                    val bitmap=android.graphics.Bitmap.createBitmap(16,16,android.graphics.Bitmap.Config.ARGB_8888)
                    context.contentResolver.openOutputStream(uri)!!.use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,90,it) }
                    bitmap.recycle()
                    return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,null)
                }
                return null
            }
        }
        val saves=mutableListOf<ExpenseEntity>();val receipts=mutableListOf<Triple<String,String,ByteArray>>()
        var failReceipt=true;var dismissed=false
        instrumentation.addMonitor(monitor)
        try {
            compose.setContent { MaterialTheme { ExpenseManagerDialog(14,emptyList(),emptyList(),
                onSave={ saves+=it },onDelete={},onReceipt={id,trip,_,mime,bytes->
                    assertEquals(14L,trip)
                    if(failReceipt) { failReceipt=false;throw IllegalStateException("Ni prostora.") }
                    receipts+=Triple(id,mime,bytes)
                },onDismiss={dismissed=true}) } }
            compose.onNodeWithText("Znesek").performTextInput("1,10")
            compose.onNodeWithText("Iz datotek").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("test-receipt.pdf").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { assertTrue(saves.isEmpty()) }
            // A failed receipt keeps the form; trying again must not create a second cost.
            compose.onNodeWithText("Shrani").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Strošek je shranjen, račun pa ne. Ni prostora.").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Shrani in dodaj še enega").performScrollTo().performClick()
            compose.waitUntil(10_000) { receipts.size==1 }
            compose.runOnIdle {
                assertEquals(1,saves.map { it.id }.toSet().size);assertEquals(saves.first().id,receipts[0].first)
                assertEquals("application/pdf",receipts[0].second);assertArrayEquals(pdf.readBytes(),receipts[0].third)
            }
            compose.onNodeWithText("Fotografiraj").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("racun-",substring=true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Znesek").performScrollTo().performTextInput("2,20")
            compose.onNodeWithText("Shrani").performClick()
            compose.waitUntil(10_000) { dismissed }
            assertEquals("image/jpeg",receipts[1].second);assertEquals(saves.last().id,receipts[1].first)
            assertNotEquals(receipts[0].first,receipts[1].first)
            // No private copy of a receipt is left behind.
            assertEquals(listOf("test-receipt.pdf"),directory.list()!!.toList())
        } finally { instrumentation.removeMonitor(monitor);pdf.delete() }
    }
}
