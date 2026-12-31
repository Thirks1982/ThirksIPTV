package com.thirks.iptv

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.gson.Gson
import java.text.DateFormat
import java.util.Date

internal data class GuideReminder(
    val id: String, val channel: String, val programme: String, val start: Long, val end: Long, val lead: Int, val dueAt: Long = 0L
) {
    val notifyAt get() = if (dueAt > 0L) dueAt else start - lead * 60_000L
    companion object {
        fun of(channel: Channel, programme: Prog, lead: Int): GuideReminder {
            val id = streamKey(LiveIdentity.source(channel) + "|" + programme.start + "|" + programme.title)
            return GuideReminder(id, LiveIdentity.displayName(channel), programme.title, programme.start, programme.stop, lead)
        }
    }
}

internal object GuideReminders {
    private const val WINDOW = 5 * 60_000L
    private const val CHANNEL = "programme_reminders"
    private val gson = Gson()
    val revision = mutableIntStateOf(0)
    private fun prefs(context: Context) = context.getSharedPreferences("guide_reminders", 0)
    fun lead(context: Context) = prefs(context).getInt("lead", 5)
    fun list(context: Context): List<GuideReminder> = runCatching {
        gson.fromJson(prefs(context).getString("items", "[]"), Array<GuideReminder>::class.java)
            .filterNotNull().sortedBy { it.start }
    }.getOrDefault(emptyList())

    fun put(context: Context, reminder: GuideReminder) {
        val scheduled = reminder.copy(dueAt = maxOf(System.currentTimeMillis(), reminder.start - reminder.lead * 60_000L))
        write(context, (list(context).filterNot { it.id == reminder.id } + scheduled).sortedBy { it.start })
        prefs(context).edit().putInt("lead", reminder.lead).apply()
        schedule(context)
    }

    fun cancel(context: Context, id: String) {
        write(context, list(context).filterNot { it.id == id })
        schedule(context)
    }

    private fun write(context: Context, items: List<GuideReminder>) {
        prefs(context).edit().putString("items", gson.toJson(items)).apply()
        revision.intValue++
    }

    private fun alarm(context: Context): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, GuideReminderReceiver::class.java).setAction("com.thirks.iptv.PROGRAMME_REMINDER"),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun schedule(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val pending = alarm(context)
        manager.cancel(pending)
        val now = System.currentTimeMillis()
        val next = list(context).filter { it.start > now || deliveryDue(it, now) }
            .minByOrNull { it.notifyAt } ?: return
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(next.notifyAt, now), pending)
    }

    fun deliveryDue(reminder: GuideReminder, now: Long) =
        now >= reminder.notifyAt && now < reminder.end && now <= reminder.start + WINDOW

    fun deliver(context: Context) {
        val now = System.currentTimeMillis()
        val reminders = list(context)
        val due = reminders.filter { it.notifyAt <= now }
        if (due.isNotEmpty()) write(context, reminders - due.toSet())
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Programme reminders", NotificationManager.IMPORTANCE_DEFAULT))
        }
        for (reminder in due.filter { deliveryDue(it, now) }) {
            val open = PendingIntent.getActivity(context, 21,
                Intent(context, MainActivity::class.java).setAction("com.thirks.iptv.OPEN_GUIDE")
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            @Suppress("DEPRECATION")
            val notification = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context)
            runCatching {
                notifications.notify(reminder.id, 21, notification.setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(reminder.programme)
                    .setContentText(reminder.channel + " · " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(reminder.start)))
                    .setContentIntent(open).setAutoCancel(true).build())
            }
        }
        schedule(context)
    }
}

class GuideReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = GuideReminders.deliver(context)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun GuideReminderEditor(reminder: GuideReminder, saved: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    var lead by remember(reminder.id) { mutableIntStateOf(reminder.lead) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { close() }
    val manager = context.getSystemService(NotificationManager::class.java)
    AlertDialog(onDismissRequest = close, title = { Text(if (saved) "Edit reminder" else "Set reminder") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(reminder.programme + " · " + reminder.channel)
            Text("Notification lead time")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(0, 1, 5, 10, 15, 30, 60).forEach { minutes ->
                    DetailCommand({ lead = minutes }, selected = minutes == lead) {
                        Text(if (minutes == 0) "At start" else "$minutes min")
                    }
                }
            }
            Text("Android may delay notifications while the device is idle.")
            if (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) Text("Notifications are disabled on this device.")
            if (saved) DetailCommand({ GuideReminders.cancel(context, reminder.id); close() }) { Text("Cancel reminder") }
        }
    }, confirmButton = { DetailCommand({
        GuideReminders.put(context, reminder.copy(lead = lead))
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else close()
    }) { Text("Save reminder") } }, dismissButton = { DetailCommand(close) { Text("Close") } })
}

@Composable internal fun GuideReminderList(close: () -> Unit) {
    val context = LocalContext.current
    val list = remember(GuideReminders.revision.intValue) { GuideReminders.list(context) }
    var edit by remember { mutableStateOf<GuideReminder?>(null) }
    val current = edit
    if (current != null) GuideReminderEditor(current, true) { edit = null }
    else AlertDialog(onDismissRequest = close, title = { Text("Programme reminders") }, text = {
        LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (list.isEmpty()) item { Text("No programme reminders") }
            items(list, key = { it.id }) { reminder ->
                DetailCommand({ edit = reminder }) { Text(reminder.programme + " · " + reminder.channel + " · " +
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(reminder.start))) }
            }
        }
    }, confirmButton = { DetailCommand(close) { Text("Close") } })
}
