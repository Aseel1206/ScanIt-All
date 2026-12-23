package com.scanitall.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.PersistableBundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.scanitall.app.ScanApp
import com.scanitall.app.core.LinkCheck
import com.scanitall.app.core.Payload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

fun Context.say(text: String) = (applicationContext as ScanApp).say(text)

fun Context.open(intent: Intent, problem: String = "No app on this phone can open that") {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        say(problem)
    } catch (_: SecurityException) {
        say(problem)
    }
}

fun Context.view(uri: Uri) = open(Intent(Intent.ACTION_VIEW, uri))

fun Context.copy(text: String, sensitive: Boolean = false) {
    val clip = ClipData.newPlainText("ScanIt All", text)
    if (sensitive && Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    // Android 13+ shows its own confirmation.
    if (Build.VERSION.SDK_INT < 33) say("Copied")
}

fun Context.shareText(text: String) =
    open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

/** A fresh file other apps can be given temporary access to. Older shared files are cleaned up. */
suspend fun Context.sharedFile(name: String): File = withContext(Dispatchers.IO) {
    val dir = File(cacheDir, "shared").apply { mkdirs() }
    val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000
    dir.listFiles()?.filter { it.lastModified() < dayAgo }?.forEach(File::delete)
    File(dir, safeFileName(name))
}

fun safeFileName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimStart('.').take(80).ifEmpty { "ScanIt" }

fun Context.shareFiles(files: List<File>, mime: String) {
    val uris = files.map { FileProvider.getUriForFile(this, "$packageName.files", it) }
    val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    intent.setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    open(Intent.createChooser(intent, null))
}

suspend fun Context.shareBitmap(bitmap: Bitmap, name: String) {
    val f = sharedFile("$name.png")
    withContext(Dispatchers.IO) { f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    shareFiles(listOf(f), "image/png")
}

private fun Context.joinWifi(w: Payload.Wifi) {
    if (Build.VERSION.SDK_INT >= 30 && !w.security.equals("WEP", true)) {
        val network = runCatching {
            WifiNetworkSuggestion.Builder().setSsid(w.ssid).setIsHiddenSsid(w.hidden).apply {
                if (w.password.isNotEmpty()) {
                    if (w.security.equals("SAE", true)) setWpa3Passphrase(w.password) else setWpa2Passphrase(w.password)
                }
            }.build()
        }.getOrNull()
        if (network != null) {
            return open(
                Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
                    .putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(network)),
            )
        }
    }
    if (w.password.isNotEmpty()) copy(w.password, sensitive = true)
    open(Intent(Settings.ACTION_WIFI_SETTINGS))
}

private fun Context.addContact(c: Payload.Contact) {
    val i = Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE)
        .putExtra(ContactsContract.Intents.Insert.NAME, c.name)
        .putExtra(ContactsContract.Intents.Insert.COMPANY, c.org)
        .putExtra(ContactsContract.Intents.Insert.JOB_TITLE, c.jobTitle)
        .putExtra(ContactsContract.Intents.Insert.POSTAL, c.address)
    listOf(
        ContactsContract.Intents.Insert.PHONE, ContactsContract.Intents.Insert.SECONDARY_PHONE,
        ContactsContract.Intents.Insert.TERTIARY_PHONE,
    ).zip(c.phones).forEach { (k, v) -> i.putExtra(k, v) }
    listOf(
        ContactsContract.Intents.Insert.EMAIL, ContactsContract.Intents.Insert.SECONDARY_EMAIL,
        ContactsContract.Intents.Insert.TERTIARY_EMAIL,
    ).zip(c.emails).forEach { (k, v) -> i.putExtra(k, v) }
    open(i)
}

private fun Context.addEvent(e: Payload.Event) {
    val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, e.name)
        .putExtra(CalendarContract.Events.EVENT_LOCATION, e.location)
        .putExtra(CalendarContract.Events.DESCRIPTION, e.description)
        .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, e.allDay)
    e.startMillis?.let { i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
    e.endMillis?.let { i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
    open(i)
}

private fun dial(number: String) = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
private fun search(q: String) = Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))

/** What can be done with a payload; the first entry is the main action. Everything needs a tap, nothing opens by itself. */
private fun Context.actionsFor(p: Payload): List<Pair<String, () -> Unit>> = when (p) {
    is Payload.Link -> listOf("Open link" to { view(Uri.parse(p.url)) })
    is Payload.Wifi -> buildList {
        add("Join network" to { joinWifi(p) })
        if (p.password.isNotEmpty()) add("Copy password" to { copy(p.password, sensitive = true) })
    }
    is Payload.Contact -> buildList {
        add("Add to contacts" to { addContact(p) })
        p.phones.firstOrNull()?.let { add("Call" to { open(dial(it)) }) }
        p.emails.firstOrNull()?.let { add("Email" to { open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", it, null))) }) }
    }
    is Payload.Phone -> listOf(
        "Call" to { open(dial(p.number)) },
        "Message" to { open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", p.number, null))) },
    )
    is Payload.Email -> listOf("Write email" to {
        open(
            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_EMAIL, arrayOf(p.to))
                .putExtra(Intent.EXTRA_SUBJECT, p.subject).putExtra(Intent.EXTRA_TEXT, p.body),
        )
    })
    is Payload.Sms -> listOf("Write message" to {
        open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", p.number, null)).putExtra("sms_body", p.body))
    })
    is Payload.Location -> listOf("Open in maps" to {
        val q = p.query.ifEmpty { "${p.lat},${p.lon}" }
        view(Uri.parse("geo:${p.lat},${p.lon}?q=" + Uri.encode(q)))
    })
    is Payload.Event -> listOf("Add to calendar" to { addEvent(p) })
    is Payload.Payment -> listOf(
        "Open payment app" to { view(Uri.parse(p.uri)) },
        "Copy UPI ID" to { copy(p.payeeId) },
    )
    is Payload.Product -> listOf(
        "Search the web" to { view(search(p.code)) },
        "Food details" to { view(Uri.parse("https://world.openfoodfacts.org/product/${p.code}")) },
    )
    is Payload.Text -> listOf("Search the web" to { view(search(p.text.take(300))) })
}

@Composable
fun PayloadContent(payload: Payload, raw: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (payload is Payload.Link) LinkWarnings(payload.url)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                payload.fields.forEach { (label, value) ->
                    Column {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            context.actionsFor(payload).forEachIndexed { i, (label, run) ->
                if (i == 0) Button(run) { Text(label) } else OutlinedButton(run) { Text(label) }
            }
            OutlinedButton({ context.copy(raw, sensitive = payload is Payload.Wifi) }) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
                Text("Copy", Modifier.padding(start = 8.dp))
            }
            OutlinedButton({ context.shareText(raw) }) {
                Icon(Icons.Outlined.Share, null, Modifier.size(18.dp))
                Text("Share", Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun LinkWarnings(url: String) {
    val warnings = LinkCheck.warnings(url)
    if (warnings.isEmpty()) return
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.WarningAmber, null)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Check before you open", style = MaterialTheme.typography.titleSmall)
                warnings.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
