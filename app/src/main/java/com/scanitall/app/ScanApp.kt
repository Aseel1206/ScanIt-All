package com.scanitall.app

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import androidx.room.Room
import com.scanitall.app.data.AppDb
import com.scanitall.app.data.DocumentStore
import com.scanitall.app.data.SettingsRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel

/** A snackbar message, optionally with a button such as Undo. */
class Message(val text: String, val action: String? = null, val onAction: () -> Unit = {})

class ScanApp : Application() {
    val db by lazy { Room.databaseBuilder(this, AppDb::class.java, "scanit.db").build() }
    val settings by lazy { SettingsRepo(this) }
    val documents by lazy { DocumentStore(this, db.docs()) }

    /** For work that must finish even if the screen that started it is closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val messages = Channel<Message>(Channel.BUFFERED)

    fun say(text: String) { messages.trySend(Message(text)) }
}

class ScanTileService : TileService() {
    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_CODE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        TileServiceCompat.startActivityAndCollapse(
            this, PendingIntentActivityWrapper(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT, false),
        )
    }
}
