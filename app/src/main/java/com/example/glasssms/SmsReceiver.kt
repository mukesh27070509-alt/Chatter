package com.example.glasssms

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony

fun notifyMsg(ctx: Context, from: String, body: String) {
    if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("msg", "Messages", NotificationManager.IMPORTANCE_HIGH))
    val pi = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    nm.notify(key(from).hashCode(), Notification.Builder(ctx, "msg")
        .setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(Contacts.name(ctx, from) ?: from).setContentText(body)
        .setContentIntent(pi).setAutoCancel(true).build())
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        parts.groupBy { it.originatingAddress ?: "Unknown" }.forEach { (addr, list) ->
            val body = list.joinToString("") { it.messageBody ?: "" }
            val now = System.currentTimeMillis()
            Store.add(ctx, Msg(now, addr, body, now, false))
            notifyMsg(ctx, addr, body)
        }
    }
}

/** Receives "sent" and "delivered" reports from the phone's SMS radio. */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val id = i.getLongExtra("id", 0)
        val ok = resultCode == Activity.RESULT_OK
        val st = if (i.getIntExtra("kind", 0) == 0) (if (ok) 1 else 2) else (if (ok) 3 else 1)
        Store.setStatus(ctx, id, st)
    }
}
