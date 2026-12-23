package com.scanitall.app.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.BrandingWatermark
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.scanitall.app.pdf.Compression
import com.scanitall.app.pdf.PageMath
import com.scanitall.app.pdf.PdfTool
import com.scanitall.app.pdf.PdfVersion
import com.scanitall.app.pdf.PdfViewModel

private const val PDF = "application/pdf"

private class ToolRow(val icon: ImageVector, val title: String, val detail: String, val run: () -> Unit)

/** The PDF tab: pick what to do, then pick a file. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfHomeScreen(vm: PdfViewModel, onEditor: () -> Unit, onSettings: () -> Unit) {
    var wanted by rememberSaveable { mutableStateOf(PdfTool.PAGES) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> vm.open(u, wanted) } }
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.size == 1) vm.open(it[0]) else if (it.isNotEmpty()) vm.openMerged(it)
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { if (it.isNotEmpty()) vm.openPhotos(it) }
    LaunchedEffect(vm.current != null) { if (vm.current != null) onEditor() }

    fun tool(icon: ImageVector, title: String, detail: String, t: PdfTool) = ToolRow(icon, title, detail) { wanted = t; pick.launch(arrayOf(PDF)) }
    val rows = listOf(
        tool(Icons.Outlined.GridView, "Edit pages", "Remove, rotate, move or copy out pages", PdfTool.PAGES),
        tool(Icons.Outlined.Compress, "Compress", "Make a PDF smaller to send", PdfTool.COMPRESS),
        ToolRow(Icons.AutoMirrored.Outlined.CallMerge, "Join PDFs", "Pick two or more to make one") { pickMany.launch(arrayOf(PDF)) },
        tool(Icons.Outlined.ContentCut, "Split", "Break one PDF into several", PdfTool.SPLIT),
        tool(Icons.Outlined.Draw, "Sign", "Draw your signature and place it", PdfTool.SIGN),
        ToolRow(Icons.Outlined.AddPhotoAlternate, "Pictures to PDF", "One page for each picture") {
            pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        tool(Icons.Outlined.Image, "PDF to pictures", "Save pages as JPG", PdfTool.PICTURES),
        tool(Icons.Outlined.Lock, "Add a password", "Only people with it can open the PDF", PdfTool.LOCK),
        tool(Icons.Outlined.LockOpen, "Remove a password", "You need to know the current one", PdfTool.UNLOCK),
        tool(Icons.Outlined.BrandingWatermark, "Watermark", "Put words across every page", PdfTool.WATERMARK),
        tool(Icons.Outlined.FormatListNumbered, "Page numbers", "Add them at the bottom", PdfTool.NUMBERS),
        tool(Icons.AutoMirrored.Outlined.Notes, "Copy text", "Works for scanned PDFs too", PdfTool.TEXT),
    )
    Scaffold(topBar = { TopAppBar({ Text("PDF tools") }, actions = { SettingsButton(onSettings) }) }) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            items(rows, key = { it.title }) { r ->
                ListItem(
                    headlineContent = { Text(r.title) }, supportingContent = { Text(r.detail) },
                    leadingContent = { Icon(r.icon, null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable(onClick = r.run),
                )
            }
        }
    }
    vm.passwordRequest?.let { r ->
        PasswordDialog(
            title = if (r.restricted) "Changes aren't allowed" else "This PDF is locked",
            body = when {
                r.wrong -> "That password didn't work. Try again."
                r.restricted -> "Its owner has limited what can be done. Enter the owner's password to continue."
                else -> "Enter its password to open it."
            },
            confirm = "Open", check = false, onDismiss = { vm.passwordRequest = null }, onConfirm = vm::submitPassword,
        )
    }
    Busy(vm.busy)
}

@Composable
private fun Busy(label: String?) {
    if (label == null) return
    Dialog({}) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(32.dp))
                Text(label)
            }
        }
    }
}

@Composable
private fun rememberPage(doc: PdfVersion, index: Int, size: Int): Bitmap? {
    val state by produceState<Bitmap?>(null, doc, index, size) { value = doc.preview.render(index, size) }
    return state
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfEditorScreen(vm: PdfViewModel, onClose: () -> Unit) {
    val doc = vm.current
    var leaving by rememberSaveable { mutableStateOf(false) }
    var viewing by rememberSaveable { mutableStateOf<Int?>(null) }
    var moving by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    // Android may have cleared the app from memory; there is nothing left to edit then.
    LaunchedEffect(doc == null) { if (doc == null) onClose() }
    if (doc == null) return
    val count = doc.preview.count
    val selected = vm.selected

    val leave = { if (vm.unsaved) leaving = true else vm.close() }
    BackHandler { if (selected.isNotEmpty()) vm.selected = emptySet() else leave() }

    val addPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.addPdfs(it) }
    val addPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { if (it.isNotEmpty()) vm.addPhotos(it) }
    val pictures = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::savePictures) }

    Scaffold(
        topBar = {
            TopAppBar(
                {
                    Column {
                        Text(vm.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (selected.isEmpty()) (if (count == 1) "1 page" else "$count pages") else "${selected.size} of $count selected",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = { IconButton(leave) { Icon(Icons.Outlined.Close, "Close PDF") } },
                actions = {
                    IconButton(vm::undo, enabled = vm.canUndo) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo") }
                    Button(vm::prepareSave, Modifier.padding(end = 12.dp)) { Text("Save") }
                },
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                if (selected.isEmpty()) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        PageAction(Icons.Outlined.Compress, "Compress") { vm.tool = PdfTool.COMPRESS }
                        PageAction(Icons.Outlined.NoteAdd, "Add PDF") { addPdf.launch(arrayOf(PDF)) }
                        PageAction(Icons.Outlined.Draw, "Sign") { vm.tool = PdfTool.SIGN }
                        PageAction(Icons.Outlined.Lock, "Password") { vm.tool = PdfTool.LOCK }
                        Box {
                            var more by remember { mutableStateOf(false) }
                            PageAction(Icons.Outlined.MoreHoriz, "More") { more = true }
                            DropdownMenu(more, { more = false }) {
                                @Composable
                                fun item(icon: ImageVector, label: String, run: () -> Unit) =
                                    DropdownMenuItem({ Text(label) }, { more = false; run() }, leadingIcon = { Icon(icon, null) })
                                item(Icons.Outlined.AddPhotoAlternate, "Add pictures") {
                                    addPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }
                                if (count > 1) item(Icons.Outlined.ContentCut, "Split") { vm.tool = PdfTool.SPLIT }
                                item(Icons.Outlined.Image, "Save as pictures") { vm.tool = PdfTool.PICTURES }
                                item(Icons.AutoMirrored.Outlined.Notes, "Copy text") { vm.tool = PdfTool.TEXT }
                                item(Icons.Outlined.BrandingWatermark, "Watermark") { vm.tool = PdfTool.WATERMARK }
                                item(Icons.Outlined.FormatListNumbered, "Page numbers") { vm.tool = PdfTool.NUMBERS }
                            }
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        PageAction(Icons.Outlined.Delete, "Remove", vm::removeSelected)
                        PageAction(Icons.AutoMirrored.Outlined.RotateRight, "Rotate", vm::rotateSelected)
                        PageAction(Icons.Outlined.OpenWith, "Move") { moving = true }
                        PageAction(Icons.Outlined.FileCopy, "Copy out", vm::extractSelected)
                        PageAction(Icons.Outlined.Image, "Pictures") { pictures.launch(null) }
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Tap pages to select them", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (selected.isEmpty()) TextButton({ choosing = true }) { Text("Select pages") }
                else TextButton({ vm.selected = emptySet() }) { Text("Clear") }
            }
            LazyVerticalGrid(
                GridCells.Adaptive(104.dp), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(count) { i ->
                    PageCell(doc, i, i in selected, { on -> vm.selected = if (on) selected + i else selected - i }) { viewing = i }
                }
            }
        }
    }

    viewing?.takeIf { it < count }?.let { PageViewer(doc, it) { viewing = null } }
    if (moving) {
        PagesDialog(
            "Move to which position?", "Page number, 1 to $count", "Move", KeyboardType.Number,
            { it.toIntOrNull()?.takeIf { n -> n in 1..count } }, { moving = false }, vm::moveSelected,
        )
    }
    if (choosing) {
        PagesDialog("Select pages", "For example 1, 3-5", "Select", KeyboardType.Text, { PageMath.parse(it, count) }, { choosing = false }) { vm.selected = it }
    }
    if (leaving) {
        ConfirmDialog("Close without saving?", "Your changes to this PDF will be lost. The original file is unchanged.", "Close", { leaving = false }, vm::close)
    }
    ToolDialogs(vm, doc, { pictures.launch(null) })
    vm.ready?.let { ReadySheet(vm) }
    vm.text?.let { TextResult(it) { vm.text = null } }
    Busy(vm.busy)
}

@Composable
private fun PageAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null)
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun PageCell(doc: PdfVersion, index: Int, selected: Boolean, onSelect: (Boolean) -> Unit, onView: () -> Unit) {
    val bitmap = rememberPage(doc, index, 420)
    val shape = RoundedCornerShape(8.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 130.dp).clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
                .toggleable(selected, role = Role.Checkbox, onValueChange = onSelect),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), "Page ${index + 1}", Modifier.fillMaxWidth().padding(3.dp), contentScale = ContentScale.FillWidth)
            }
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle, null, Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color.White, CircleShape),
                    tint = Color(0xFF00695A),
                )
            }
            IconButton(
                onView, Modifier.align(Alignment.BottomEnd),
                colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = .55f), contentColor = Color.White),
            ) { Icon(Icons.Outlined.ZoomIn, "View page ${index + 1}", Modifier.size(20.dp)) }
        }
        Text("${index + 1}", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun FullScreen(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val light = MaterialTheme.colorScheme.surface.luminance() > .5f
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let {
                WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = light
            }
        }
        Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) { content() } }
    }
}

@Composable
private fun PageViewer(doc: PdfVersion, start: Int, onClose: () -> Unit) = FullScreen(onClose) {
    var page by rememberSaveable { mutableIntStateOf(start) }
    var zoom by remember(page) { mutableFloatStateOf(1f) }
    var pan by remember(page) { mutableStateOf(Offset.Zero) }
    val bitmap = rememberPage(doc, page, 2200)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Outlined.Close, "Close page") }
            Text("Page ${page + 1} of ${doc.preview.count}")
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHighest).pointerInput(page) {
                detectTransformGestures { _, move, change, _ ->
                    zoom = (zoom * change).coerceIn(1f, 6f)
                    val limitX = size.width * (zoom - 1) / 2
                    val limitY = size.height * (zoom - 1) / 2
                    pan = Offset((pan.x + move.x).coerceIn(-limitX, limitX), (pan.y + move.y).coerceIn(-limitY, limitY))
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap == null) CircularProgressIndicator()
            else Image(
                bitmap.asImageBitmap(), "Page ${page + 1}",
                Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y },
            )
        }
        PageStepper(page, doc.preview.count) { page = it }
    }
}

@Composable
fun PageStepper(page: Int, count: Int, onPage: (Int) -> Unit) {
    if (count < 2) return
    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton({ onPage(page - 1) }, enabled = page > 0) { Text("Previous page") }
        TextButton({ onPage(page + 1) }, enabled = page < count - 1) { Text("Next page") }
    }
}

@Composable
private fun <T : Any> PagesDialog(
    title: String, hint: String, confirm: String, keyboard: KeyboardType, read: (String) -> T?, onDismiss: () -> Unit, onDone: (T) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val value = read(text)
    AlertDialog(
        onDismiss, title = { Text(title) },
        text = {
            OutlinedTextField(
                text, { text = it }, singleLine = true, label = { Text(hint) }, isError = text.isNotBlank() && value == null,
                keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            )
        },
        confirmButton = { TextButton({ value?.let(onDone); onDismiss() }, enabled = value != null) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PasswordDialog(title: String, body: String, confirm: String, check: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val ok = password.isNotEmpty() && (!check || password == again)
    AlertDialog(
        onDismiss, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(body)
                val options = KeyboardOptions(keyboardType = KeyboardType.Password)
                OutlinedTextField(password, { password = it }, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = options)
                if (check) {
                    OutlinedTextField(
                        again, { again = it }, singleLine = true, label = { Text("Type it again") }, isError = again.isNotEmpty() && again != password,
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = options,
                    )
                }
            }
        },
        confirmButton = { TextButton({ onConfirm(password) }, enabled = ok) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Choice(label: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null)
        Column {
            Text(label)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ToolDialogs(vm: PdfViewModel, doc: PdfVersion, onPictures: () -> Unit) {
    val close = { vm.tool = null }
    var every by rememberSaveable { mutableIntStateOf(1) }
    val split = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { folder: Uri -> vm.split(folder, every) } }
    when (vm.tool) {
        PdfTool.COMPRESS -> {
            var level by rememberSaveable { mutableStateOf(Compression.MEDIUM) }
            AlertDialog(
                close, title = { Text("Compress PDF") },
                text = { Column { Compression.entries.forEach { Choice(it.label, it.detail, it == level) { level = it } } } },
                confirmButton = { TextButton({ close(); vm.compress(level) }) { Text("Compress") } },
                dismissButton = { TextButton(close) { Text("Cancel") } },
            )
        }
        PdfTool.LOCK -> PasswordDialog(
            "Add a password", "Anyone opening the saved copy will need it. If you forget it, it can't be recovered.", "Continue", true, close,
        ) { close(); vm.lock(it) }
        PdfTool.WATERMARK -> {
            var words by rememberSaveable { mutableStateOf("") }
            AlertDialog(
                close, title = { Text("Watermark") },
                text = { OutlinedTextField(words, { words = it.take(60) }, singleLine = true, label = { Text("Words to show") }) },
                confirmButton = { TextButton({ close(); vm.watermark(words.trim()) }, enabled = words.isNotBlank()) { Text("Add") } },
                dismissButton = { TextButton(close) { Text("Cancel") } },
            )
        }
        PdfTool.NUMBERS -> {
            var right by rememberSaveable { mutableStateOf(false) }
            AlertDialog(
                close, title = { Text("Page numbers") },
                text = { Column { Choice("Bottom centre", null, !right) { right = false }; Choice("Bottom right", null, right) { right = true } } },
                confirmButton = { TextButton({ close(); vm.pageNumbers(right) }) { Text("Add") } },
                dismissButton = { TextButton(close) { Text("Cancel") } },
            )
        }
        PdfTool.SPLIT -> {
            val count = doc.preview.count
            if (count < 2) {
                LaunchedEffect(Unit) { close() }
            } else {
                var text by rememberSaveable { mutableStateOf("1") }
                val n = text.toIntOrNull()?.takeIf { it in 1 until count }
                AlertDialog(
                    close, title = { Text("Split PDF") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                text, { text = it }, singleLine = true, label = { Text("Pages in each file") }, isError = n == null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                            Text(if (n == null) "Enter 1 to ${count - 1}." else "Makes ${(count + n - 1) / n} files. Next, choose a folder for them.")
                        }
                    },
                    confirmButton = { TextButton({ every = n!!; split.launch(null); close() }, enabled = n != null) { Text("Choose folder") } },
                    dismissButton = { TextButton(close) { Text("Cancel") } },
                )
            }
        }
        PdfTool.PICTURES -> LaunchedEffect(Unit) { close(); onPictures() }
        PdfTool.TEXT -> LaunchedEffect(Unit) { close(); vm.readText() }
        PdfTool.SIGN -> SignDialog(doc, vm.selected.singleOrNull() ?: (doc.preview.count - 1), close) { page, picture, x, y, w ->
            close()
            vm.sign(page, picture, x, y, w)
        }
        else -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReadySheet(vm: PdfViewModel) {
    val r = vm.ready ?: return
    val context = LocalContext.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PDF)) { it?.let(vm::saveReady) }
    ModalBottomSheet({ vm.ready = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(r.name, style = MaterialTheme.typography.titleLarge)
            Text("${r.size}. Saves as a new file, so your original stays as it is.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ save.launch(r.name) }) { Text("Save to phone") }
                OutlinedButton({ context.shareFiles(listOf(r.file), PDF) }) { Text("Share") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextResult(text: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Text in this PDF", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // The clipboard and share sheet can't carry a whole book.
                Button({ context.copy(text.take(100_000)) }) { Text("Copy") }
                OutlinedButton({ context.shareText(text.take(100_000)) }) { Text("Share") }
            }
            if (text.length > 100_000) Text("Long document: only the first part is copied or shared.")
            SelectionContainer(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { Text(text.take(20_000)) }
            Spacer(Modifier.size(1.dp))
        }
    }
}
