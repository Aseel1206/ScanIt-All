package com.scanitall.app.ui

import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scanitall.app.Message
import com.scanitall.app.ScanApp
import com.scanitall.app.core.Csv
import com.scanitall.app.core.PayloadParser
import com.scanitall.app.core.PayloadType
import com.scanitall.app.data.Scan
import com.scanitall.app.scan.CodeImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

fun ScanApp.deleteWithUndo(scan: Scan) {
    scope.launch {
        db.scans().delete(scan.id)
        messages.trySend(Message("Deleted", "Undo") { scope.launch { db.scans().insert(scan) } })
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, hint: String) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
        placeholder = { Text(hint) }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
        trailingIcon = { if (value.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Outlined.Close, "Clear search") } },
        shape = RoundedCornerShape(16.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onOpen: (Long) -> Unit, onSettings: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val all by remember { app.db.scans().all() }.collectAsStateWithLifecycle(null)
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("ALL") }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val rows = all.orEmpty()
        if (uri != null) app.scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { w ->
                        w.write("\uFEFF" + Csv.row(listOf("Time", "Type", "Format", "Content", "Note", "Favourite")) + "\r\n")
                        rows.forEach {
                            val time = Instant.ofEpochMilli(it.createdAt).toString()
                            w.write(Csv.row(listOf(time, it.type, it.format, it.content, it.note, if (it.favorite) "yes" else "")) + "\r\n")
                        }
                    }
                }.isSuccess
            }
            app.say(if (ok) "Exported ${rows.size} items" else "Couldn't save the file")
        }
    }

    Scaffold(topBar = {
        TopAppBar({ Text("History") }, actions = {
            IconButton({ export.launch("scanit-history.csv") }, enabled = !all.isNullOrEmpty()) {
                Icon(Icons.Outlined.FileDownload, "Export as spreadsheet (CSV)")
            }
            SettingsButton(onSettings)
        })
    }) { pad ->
        Column(Modifier.padding(pad)) {
            val list = all ?: return@Column
            if (list.isEmpty()) {
                EmptyState(Icons.Outlined.History, "Nothing here yet", "Codes you scan or create, and text you save, are listed here.")
                return@Column
            }
            SearchField(query, { query = it }, "Search scans and notes")
            // Only offer filters that would match something.
            val types = remember(list) { PayloadType.entries.filter { t -> list.any { it.type == t.name } } }
            LaunchedEffect(types) { if (filter !in listOf("ALL", "FAV", "CREATED") && types.none { it.name == filter }) filter = "ALL" }
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                (listOf("ALL" to "All", "FAV" to "Favourites", "CREATED" to "Created") + types.map { it.name to it.label }).forEach { (k, label) ->
                    FilterChip(filter == k, { filter = k }, { Text(label) })
                }
            }
            val visible = remember(list, query, filter) {
                list.filter {
                    when (filter) { "ALL" -> true; "FAV" -> it.favorite; "CREATED" -> it.source == "CREATED"; else -> it.type == filter } &&
                        (query.isBlank() || it.content.contains(query, true) || it.title.contains(query, true) || it.note.contains(query, true))
                }
            }
            if (visible.isEmpty()) {
                EmptyState(Icons.Outlined.Search, "No matches", "Try another word or filter.")
            } else {
                LazyColumn { items(visible, key = { it.id }) { ScanRow(it, { onOpen(it.id) }, Modifier.animateItem()) } }
            }
        }
    }
}

@Composable
private fun ScanRow(scan: Scan, onOpen: () -> Unit, modifier: Modifier) {
    val app = app()
    val time = remember(scan.createdAt) {
        DateUtils.getRelativeTimeSpanString(scan.createdAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    }
    ListItem(
        headlineContent = { Text(scan.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            val note = if (scan.note.isBlank()) "" else " · ${scan.note}"
            Text("${scan.format} · $time$note", maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingContent = { Icon(iconFor(scan.type), null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { IconButton({ app.deleteWithUndo(scan) }) { Icon(Icons.Outlined.Delete, "Delete ${scan.title}") } },
        modifier = modifier.clickable(onClick = onOpen),
    )
}

@Composable
fun rememberCode(content: String, format: String, color: Int = android.graphics.Color.BLACK): Result<Bitmap>? {
    val state by produceState<Result<Bitmap>?>(null, content, format, color) {
        value = if (content.isEmpty()) null
        else withContext(Dispatchers.Default) { runCatching { CodeImages.render(content, format, color) } }
    }
    return state
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanDetailScreen(id: Long, onBack: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val current by remember(id) { app.db.scans().byId(id) }.collectAsStateWithLifecycle(null)
    val scan = current
    Scaffold(topBar = {
        TopAppBar({ Text(scan?.let { s -> PayloadType.entries.firstOrNull { it.name == s.type }?.label }.orEmpty()) },
            navigationIcon = { BackButton(onBack) },
            actions = {
                if (scan != null) {
                    IconButton({ app.scope.launch { app.db.scans().setFavorite(id, !scan.favorite) } }) {
                        if (scan.favorite) Icon(Icons.Filled.Star, "Remove from favourites", tint = MaterialTheme.colorScheme.tertiary)
                        else Icon(Icons.Outlined.StarOutline, "Add to favourites")
                    }
                    IconButton({ onBack(); app.deleteWithUndo(scan) }) { Icon(Icons.Outlined.Delete, "Delete") }
                }
            })
    }) { pad ->
        if (scan == null) return@Scaffold
        val payload = remember(scan.content, scan.format) { PayloadParser.parse(scan.content, scan.format) }
        var note by rememberSaveable(id) { mutableStateOf(scan.note) }
        Box(Modifier.padding(pad).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).verticalScroll(rememberScrollState()).imePadding().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                PayloadContent(payload, scan.content)
                OutlinedTextField(
                    note, { note = it; app.scope.launch { app.db.scans().setNote(id, it) } },
                    Modifier.fillMaxWidth(), label = { Text("Note") },
                )
                if (scan.source != "TEXT") {
                    // Formats this app can't draw (Code 93, Codabar...) are offered as a QR code with the same content.
                    val format = if (scan.format in CodeImages.formats) scan.format else "QR code"
                    rememberCode(scan.content, format)?.getOrNull()?.let {
                        Image(
                            it.asImageBitmap(), "$format for this item",
                            Modifier.size(220.dp).clip(RoundedCornerShape(12.dp)).align(Alignment.CenterHorizontally),
                        )
                    }
                }
                Text(
                    "${scan.format} · " + DateUtils.formatDateTime(
                        context, scan.createdAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR,
                    ),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
