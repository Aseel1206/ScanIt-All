package com.scanitall.app.ui

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.scanitall.app.data.Settings
import com.scanitall.app.data.Toggle
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: Settings, onBack: () -> Unit) {
    val app = app()
    var clearing by rememberSaveable { mutableStateOf(false) }

    @Composable
    fun toggle(t: Toggle, title: String, body: String? = null) {
        val on = settings[t]
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = body?.let { { Text(it) } },
            trailingContent = { Switch(on, null) },
            modifier = Modifier.toggleable(on, role = Role.Switch) { v -> app.scope.launch { app.settings.set(t, v) } },
        )
    }

    Scaffold(topBar = { TopAppBar({ Text("Settings") }, navigationIcon = { BackButton(onBack) }) }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState())) {
            Header("Scanning")
            toggle(Toggle.VIBRATE, "Vibrate when a code is found")
            toggle(Toggle.BEEP, "Beep when a code is found")
            toggle(Toggle.AUTO_ZOOM, "Zoom in automatically", "Helps with small or faraway codes")
            toggle(Toggle.AUTO_COPY, "Copy results automatically")
            toggle(Toggle.HINDI, "Read Hindi text", "Also covers Marathi, Nepali and Sanskrit, along with English")
            Header("Appearance")
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "Same as phone", "light" to "Light", "dark" to "Dark").forEach { (k, label) ->
                    FilterChip(settings.theme == k, { app.scope.launch { app.settings.setTheme(k) } }, { Text(label) })
                }
            }
            if (Build.VERSION.SDK_INT >= 31) toggle(Toggle.DYNAMIC_COLOR, "Use wallpaper colours")
            Header("History")
            toggle(Toggle.SAVE_HISTORY, "Save scanned codes", "When off, results disappear once you close them")
            ListItem(
                headlineContent = { Text("Clear history", color = MaterialTheme.colorScheme.error) },
                supportingContent = { Text("Removes all codes and saved text. Documents are kept.") },
                modifier = Modifier.clickable { clearing = true },
            )
            Header("About")
            ListItem(
                headlineContent = { Text("ScanIt All ${app.packageManager.getPackageInfo(app.packageName, 0).versionName}") },
                supportingContent = { Text("Codes and text are read on your phone. Scans and documents are stored only in this app.") },
            )
        }
    }
    if (clearing) {
        ConfirmDialog("Clear all history?", "This also removes favourites and notes, and can't be undone.", "Clear", { clearing = false }) {
            app.scope.launch { app.db.scans().clear(); app.say("History cleared") }
        }
    }
}

@Composable
private fun Header(text: String) = Text(
    text, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
)
