package com.scanitall.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.scanitall.app.ScanApp
import com.scanitall.app.data.DocSummary
import com.scanitall.app.data.Page
import com.scanitall.app.data.Settings
import com.scanitall.app.data.Toggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

private class PageAdders(val scan: () -> Unit, val import: () -> Unit)

/** Ways to add pages: Google's document scanner (edge detection, clean-up) or existing photos. */
@Composable
private fun rememberPageAdders(docId: Long?, hindi: Boolean, setBusy: (Boolean) -> Unit, onDone: (Long) -> Unit): PageAdders {
    val app = app()
    val context = LocalContext.current
    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        setBusy(true)
        app.scope.launch {
            try {
                val title = "Scan " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date())
                val id = app.documents.addPages(docId, title, uris)
                onDone(id)
                // Reading text is a bonus: pages are already saved if it fails.
                runCatching { app.documents.recognizeText(id, hindi) }
                    .onFailure { app.say("Pages saved, but their text couldn't be read") }
            } catch (_: Exception) {
                app.say("Couldn't save those pages")
            } finally {
                setBusy(false)
            }
        }
    }

    val scanned = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            add(GmsDocumentScanningResult.fromActivityResultIntent(r.data)?.pages.orEmpty().map { it.imageUri })
        }
    }
    val picked = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { add(it) }
    return PageAdders(
        scan = {
            val options = GmsDocumentScannerOptions.Builder().setGalleryImportAllowed(true).setPageLimit(50)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()
            context.activity()?.let { a ->
                GmsDocumentScanning.getClient(options).getStartScanIntent(a)
                    .addOnSuccessListener { scanned.launch(IntentSenderRequest.Builder(it).build()) }
                    .addOnFailureListener { app.say("The document scanner needs Google Play services. Use Import photos instead.") }
            }
        },
        import = { picked.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocsScreen(settings: Settings, startScan: Boolean, onScanStarted: () -> Unit, onOpen: (Long) -> Unit, onSettings: () -> Unit) {
    val app = app()
    var query by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val docs by remember(query) { app.db.docs().search(query.trim()) }.collectAsStateWithLifecycle(null)
    val add = rememberPageAdders(null, settings[Toggle.HINDI], { busy = it }, onOpen)
    LaunchedEffect(startScan) { if (startScan) { onScanStarted(); add.scan() } }

    Scaffold(
        topBar = {
            TopAppBar({ Text("Documents") }, actions = {
                IconButton(add.import) { Icon(Icons.Outlined.PhotoLibrary, "Import photos") }
                SettingsButton(onSettings)
            })
        },
        floatingActionButton = {
            ExtendedFloatingActionButton({ Text("Scan document") }, { Icon(Icons.Outlined.DocumentScanner, "Scan document") }, add.scan)
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val list = docs ?: return@Column
            if (list.isEmpty() && query.isBlank()) {
                EmptyState(
                    Icons.Outlined.Description, "Scan your first document",
                    "Edges are found and straightened for you. Save as PDF, and search the text inside.",
                )
                return@Column
            }
            SearchField(query, { query = it }, "Search titles and text inside")
            if (list.isEmpty()) {
                EmptyState(Icons.Outlined.Search, "No matches", "No document has that in its title or text.")
            } else {
                LazyVerticalGrid(
                    GridCells.Adaptive(150.dp), contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
                ) { items(list, key = { it.doc.id }) { DocCard(it) { onOpen(it.doc.id) } } }
            }
        }
    }
}

@Composable
private fun DocCard(d: DocSummary, onOpen: () -> Unit) {
    val app = app()
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpen)) {
        AsyncImage(
            d.cover?.let(app.documents::file), null,
            Modifier.fillMaxWidth().aspectRatio(.77f).clip(RoundedCornerShape(12.dp)).background(Color.White),
            contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
        )
        Text(d.doc.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            if (d.pageCount == 1) "1 page" else "${d.pageCount} pages",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocScreen(id: Long, settings: Settings, onBack: () -> Unit, onPdfTools: (Long, String) -> Unit) {
    val app = app()
    val context = LocalContext.current
    val doc by remember(id) { app.db.docs().byId(id) }.collectAsStateWithLifecycle(null)
    val pages by remember(id) { app.db.docs().pages(id) }.collectAsStateWithLifecycle(emptyList())
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var deletingPage by remember { mutableStateOf<Page?>(null) }
    val title = doc?.title.orEmpty()
    val add = rememberPageAdders(id, settings[Toggle.HINDI], { busy = it }) {}

    fun export(problem: String, block: suspend () -> Unit) {
        busy = true
        app.scope.launch {
            try { block() } catch (_: Exception) { app.say(problem) } finally { busy = false }
        }
    }

    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) export("Couldn't save the PDF") {
            withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(uri, "wt")!!.buffered().use { app.documents.writePdf(id, it) } }
            app.say("PDF saved")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    IconButton({
                        export("Couldn't make the PDF") {
                            val f = context.sharedFile(safeFileName(title) + ".pdf")
                            withContext(Dispatchers.IO) { f.outputStream().buffered().use { app.documents.writePdf(id, it) } }
                            context.shareFiles(listOf(f), "application/pdf")
                        }
                    }, enabled = pages.isNotEmpty() && !busy) { Icon(Icons.Outlined.Share, "Share as PDF") }
                    IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable
                        fun item(label: String, enabled: Boolean = true, run: () -> Unit) =
                            DropdownMenuItem({ Text(label) }, { menu = false; run() }, enabled = enabled)
                        item("Save PDF to phone", pages.isNotEmpty()) { savePdf.launch(safeFileName(title) + ".pdf") }
                        item("Open in PDF tools", pages.isNotEmpty()) { onPdfTools(id, title) }
                        item("Share as pictures", pages.isNotEmpty()) {
                            export("Couldn't share the pictures") {
                                val files = pages.mapIndexed { i, p ->
                                    val f = context.sharedFile("${safeFileName(title)} ${i + 1}.jpg")
                                    withContext(Dispatchers.IO) { app.documents.file(p.fileName).copyTo(f, overwrite = true) }
                                }
                                context.shareFiles(files, "image/jpeg")
                            }
                        }
                        item("Copy text", pages.any { it.text.isNotBlank() }) { context.copy(pages.joinToString("\n\n") { it.text }.trim()) }
                        item("Import photos", run = add.import)
                        item("Rename") { renaming = true }
                        item("Delete document") { deleting = true }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton({ Text("Add pages") }, { Icon(Icons.Outlined.AddAPhoto, "Add pages") }, add.scan)
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                itemsIndexed(pages, key = { _, p -> p.id }) { i, page ->
                    Column(Modifier.animateItem()) {
                        AsyncImage(
                            app.documents.file(page.fileName), "Page ${i + 1}",
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White),
                            contentScale = ContentScale.FillWidth,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Page ${i + 1} of ${pages.size}", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.weight(1f))
                            fun move(to: Int) {
                                val ids = pages.map { it.id }.toMutableList().apply { add(to, removeAt(i)) }
                                app.scope.launch { app.db.docs().reorder(ids) }
                            }
                            IconButton({ move(i - 1) }, enabled = i > 0) { Icon(Icons.Outlined.ArrowUpward, "Move page ${i + 1} up") }
                            IconButton({ move(i + 1) }, enabled = i < pages.lastIndex) { Icon(Icons.Outlined.ArrowDownward, "Move page ${i + 1} down") }
                            IconButton({ deletingPage = page }, enabled = pages.size > 1) { Icon(Icons.Outlined.Delete, "Delete page ${i + 1}") }
                        }
                    }
                }
            }
        }
    }

    if (renaming) RenameDialog(title, { renaming = false }) { app.scope.launch { app.db.docs().rename(id, it) } }
    if (deleting) {
        ConfirmDialog("Delete this document?", "All ${pages.size} pages will be removed from this phone.", "Delete", { deleting = false }) {
            onBack()
            app.deleteDocument(id)
        }
    }
    deletingPage?.let { p ->
        ConfirmDialog("Delete this page?", "It can't be brought back.", "Delete", { deletingPage = null }) {
            app.scope.launch { app.documents.deletePage(p) }
        }
    }
}

private fun ScanApp.deleteDocument(id: Long) {
    scope.launch { documents.delete(id); say("Document deleted") }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename document") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
        confirmButton = { TextButton({ onSave(name.trim()); onDismiss() }, enabled = name.isNotBlank()) { Text("Rename") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
