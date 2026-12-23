package com.scanitall.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.scanitall.app.core.PayloadBuilder
import com.scanitall.app.core.PayloadParser
import com.scanitall.app.data.Scan
import com.scanitall.app.scan.CodeImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Field(val key: String, val label: String, val keyboard: KeyboardType = KeyboardType.Text, val lines: Int = 1)

/** [build] returns an empty string until the required fields are filled in. */
private class Kind(val label: String, val fields: List<Field>, val build: (Map<String, String>) -> String)

private fun Map<String, String>.v(k: String) = this[k].orEmpty()

private val kinds = listOf(
    Kind("Link", listOf(Field("url", "Website address", KeyboardType.Uri))) { PayloadBuilder.link(it.v("url")) },
    Kind("Text", listOf(Field("text", "Text", lines = 4))) { it.v("text") },
    Kind("Wi-Fi", listOf(Field("ssid", "Network name"), Field("password", "Password (leave empty if open)", KeyboardType.Password))) {
        if (it.v("ssid").isEmpty()) "" else PayloadBuilder.wifi(it.v("ssid"), it.v("password"), "WPA", it.v("hidden") == "1")
    },
    Kind(
        "Contact",
        listOf(
            Field("name", "Name"), Field("phone", "Phone", KeyboardType.Phone), Field("email", "Email", KeyboardType.Email),
            Field("org", "Company"), Field("site", "Website", KeyboardType.Uri),
        ),
    ) {
        if (it.v("name").isBlank()) "" else PayloadBuilder.contact(it.v("name").trim(), it.v("phone"), it.v("email"), it.v("org"), it.v("site"))
    },
    Kind(
        "UPI payment",
        listOf(
            Field("upi", "UPI ID (name@bank)", KeyboardType.Email), Field("payee", "Payee name"),
            Field("amount", "Amount in ₹ (optional)", KeyboardType.Decimal), Field("reason", "Note (optional)"),
        ),
    ) { if ('@' !in it.v("upi")) "" else PayloadBuilder.upi(it.v("upi"), it.v("payee"), it.v("amount"), it.v("reason")) },
    Kind("Phone", listOf(Field("phone", "Phone", KeyboardType.Phone))) { if (it.v("phone").isBlank()) "" else "tel:${it.v("phone").trim()}" },
    Kind(
        "Email",
        listOf(Field("email", "Email", KeyboardType.Email), Field("subject", "Subject"), Field("body", "Message", lines = 3)),
    ) { if (it.v("email").isBlank()) "" else PayloadBuilder.email(it.v("email"), it.v("subject"), it.v("body")) },
    Kind("Message", listOf(Field("phone", "Phone", KeyboardType.Phone), Field("body", "Message", lines = 3))) {
        if (it.v("phone").isBlank()) "" else PayloadBuilder.sms(it.v("phone"), it.v("body"))
    },
    Kind("Barcode", listOf(Field("barcode", "Number or text"))) { it.v("barcode") },
)

// All dark enough to stay scannable on white.
private val colors = listOf(
    "Black" to Color.Black, "Green" to Color(0xFF00574A), "Blue" to Color(0xFF0B3D91),
    "Purple" to Color(0xFF5B2A86), "Red" to Color(0xFF9B1C1C), "Brown" to Color(0xFF5C3A00),
)

private val mapSaver = listSaver<SnapshotStateMap<String, String>, String>(
    save = { m -> m.flatMap { listOf(it.key, it.value) } },
    restore = { l -> mutableStateMapOf<String, String>().apply { l.chunked(2).forEach { put(it[0], it[1]) } } },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateScreen(sharedText: String?, onSharedUsed: () -> Unit, onSettings: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var kindIndex by rememberSaveable { mutableStateOf(0) }
    val values = rememberSaveable(saver = mapSaver) { mutableStateMapOf() }
    var format by rememberSaveable { mutableStateOf("Code 128") }
    var colorIndex by rememberSaveable { mutableStateOf(0) }
    var savedContent by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(sharedText) {
        if (sharedText != null) {
            val isLink = PayloadParser.parse(sharedText).type.name == "LINK"
            kindIndex = if (isLink) 0 else 1
            values[if (isLink) "url" else "text"] = sharedText.trim()
            onSharedUsed()
        }
    }

    val kind = kinds[kindIndex]
    val isBarcode = kind.label == "Barcode"
    val content = kind.build(values)
    val codeFormat = if (isBarcode) format else "QR code"
    val result = rememberCode(content, codeFormat, colors[colorIndex].second.toArgb())
    val bitmap = result?.getOrNull()?.takeIf { content.isNotEmpty() }

    /** Codes go into history when they are actually used, not on every keystroke. */
    fun remember() {
        if ("$codeFormat$content" == savedContent) return
        savedContent = "$codeFormat$content"
        val p = PayloadParser.parse(content, codeFormat)
        app.scope.launch {
            app.db.scans().insert(Scan(content = content, format = codeFormat, type = p.type.name, title = p.title, source = "CREATED"))
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null && bitmap != null) app.scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { app.contentResolver.openOutputStream(uri, "wt")!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }.isSuccess
            }
            app.say(if (ok) "Picture saved" else "Couldn't save the picture")
        }
    }

    Scaffold(topBar = { TopAppBar({ Text("Create a code") }, actions = { SettingsButton(onSettings) }) }) { pad ->
        Box(Modifier.padding(pad).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).verticalScroll(rememberScrollState()).imePadding().padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Chips(kinds.map { it.label }, kind.label) { l -> kindIndex = kinds.indexOfFirst { it.label == l } }
                if (isBarcode) Chips(CodeImages.formats.keys.toList(), format) { format = it }
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    kind.fields.forEach { f ->
                        OutlinedTextField(
                            values.v(f.key), { values[f.key] = it }, Modifier.fillMaxWidth(), label = { Text(f.label) },
                            minLines = f.lines, singleLine = f.lines == 1, keyboardOptions = KeyboardOptions(keyboardType = f.keyboard),
                        )
                    }
                    if (kind.label == "Wi-Fi") {
                        val hidden = values.v("hidden") == "1"
                        Row(
                            Modifier.fillMaxWidth().selectable(hidden, role = Role.Checkbox) { values["hidden"] = if (hidden) "" else "1" },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(hidden, null, Modifier.padding(12.dp))
                            Text("Hidden network")
                        }
                    }
                }
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap.asImageBitmap(), "$codeFormat preview",
                            Modifier.widthIn(max = 280.dp).heightIn(max = 280.dp).clip(RoundedCornerShape(16.dp)),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            colors.forEachIndexed { i, (name, c) ->
                                Box(
                                    Modifier.size(48.dp).selectable(i == colorIndex, role = Role.RadioButton) { colorIndex = i }
                                        .semantics { contentDescription = name },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val ring = if (i == colorIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                    Box(Modifier.size(32.dp).border(if (i == colorIndex) 3.dp else 1.dp, ring, CircleShape).padding(5.dp).background(c, CircleShape))
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ remember(); scope.launch { context.shareBitmap(bitmap, "ScanIt code") } }) { Text("Share") }
                            OutlinedButton({ remember(); save.launch("ScanIt code.png") }) { Text("Save picture") }
                        }
                    } else {
                        val failed = content.isNotEmpty() && result?.isFailure == true
                        Text(
                            if (failed) problem(codeFormat) else "Fill in the details and your code appears here.",
                            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun problem(format: String) = when (format) {
    "EAN-13" -> "EAN-13 needs 12 digits, or 13 with a correct check digit."
    "EAN-8" -> "EAN-8 needs 7 digits, or 8 with a correct check digit."
    "UPC-A" -> "UPC-A needs 11 digits, or 12 with a correct check digit."
    "ITF" -> "ITF needs an even number of digits, up to 80."
    "Code 39", "Code 128" -> "$format takes up to 80 basic letters, digits and symbols."
    else -> "That's too long for one $format. Shorten it."
}

@Composable
private fun Chips(labels: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { labels.forEach { FilterChip(it == selected, { onSelect(it) }, { Text(it) }) } }
}
