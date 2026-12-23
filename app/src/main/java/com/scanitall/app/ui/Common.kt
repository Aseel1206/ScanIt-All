package com.scanitall.app.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.CurrencyRupee
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.scanitall.app.ScanApp
import com.scanitall.app.core.PayloadType
import com.scanitall.app.data.Settings
import com.scanitall.app.data.Toggle

private val Light = lightColorScheme(
    primary = Color(0xFF00695A), onPrimary = Color.White,
    primaryContainer = Color(0xFFB4F1E1), onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF4A635C), onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCE8DF), onSecondaryContainer = Color(0xFF06201A),
    tertiary = Color(0xFF7A5800), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDEA3), onTertiaryContainer = Color(0xFF261900),
    background = Color(0xFFF4FAF8), onBackground = Color(0xFF161D1B),
    surface = Color(0xFFF4FAF8), onSurface = Color(0xFF161D1B),
    surfaceVariant = Color(0xFFDAE5E1), onSurfaceVariant = Color(0xFF3F4946), outline = Color(0xFF6F7976),
    outlineVariant = Color(0xFFBEC9C5),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEEF5F2), surfaceContainer = Color(0xFFE8EFEC),
    surfaceContainerHigh = Color(0xFFE2EAE7), surfaceContainerHighest = Color(0xFFDDE4E1),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF4FE3C1), onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF005144), onPrimaryContainer = Color(0xFFB4F1E1),
    secondary = Color(0xFFB1CCC4), onSecondary = Color(0xFF1C352F),
    secondaryContainer = Color(0xFF334B45), onSecondaryContainer = Color(0xFFCCE8DF),
    tertiary = Color(0xFFF5BE48), onTertiary = Color(0xFF402D00),
    tertiaryContainer = Color(0xFF5C4200), onTertiaryContainer = Color(0xFFFFDEA3),
    background = Color(0xFF0E1514), onBackground = Color(0xFFDDE4E1),
    surface = Color(0xFF0E1514), onSurface = Color(0xFFDDE4E1),
    surfaceVariant = Color(0xFF3F4946), onSurfaceVariant = Color(0xFFBEC9C5), outline = Color(0xFF89938F),
    outlineVariant = Color(0xFF3F4946),
    surfaceContainerLowest = Color(0xFF09100E), surfaceContainerLow = Color(0xFF161D1B), surfaceContainer = Color(0xFF1A2120),
    surfaceContainerHigh = Color(0xFF252B2A), surfaceContainerHighest = Color(0xFF303634),
)

@Composable
fun AppTheme(dark: Boolean, settings: Settings, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = when {
        settings[Toggle.DYNAMIC_COLOR] && Build.VERSION.SDK_INT >= 31 ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
fun app(): ScanApp = LocalContext.current.applicationContext as ScanApp

fun iconFor(type: String): ImageVector = when (PayloadType.entries.firstOrNull { it.name == type }) {
    PayloadType.LINK -> Icons.Outlined.Link
    PayloadType.WIFI -> Icons.Outlined.Wifi
    PayloadType.CONTACT -> Icons.Outlined.Person
    PayloadType.PHONE -> Icons.Outlined.Phone
    PayloadType.EMAIL -> Icons.Outlined.Email
    PayloadType.SMS -> Icons.AutoMirrored.Outlined.Message
    PayloadType.LOCATION -> Icons.Outlined.Place
    PayloadType.EVENT -> Icons.Outlined.Event
    PayloadType.PAYMENT -> Icons.Outlined.CurrencyRupee
    PayloadType.PRODUCT -> Icons.Outlined.LocalOffer
    else -> Icons.AutoMirrored.Outlined.Notes
}

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
}

@Composable
fun SettingsButton(onClick: () -> Unit) {
    IconButton(onClick) { Icon(Icons.Outlined.Settings, "Settings") }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton({ onDismiss(); onConfirm() }) { Text(confirm, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
