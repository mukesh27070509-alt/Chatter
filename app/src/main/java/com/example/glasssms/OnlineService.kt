package com.example.glasssms

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

fun startOnline(ctx: Context, kick: Boolean = false) {
    if (!Online.configured(ctx)) return
    runCatching { ctx.startForegroundService(Intent(ctx, OnlineService::class.java)) }
    if (kick) OnlineService.kick()
}

/** Keeps one open connection to your relay server so online messages arrive instantly. */
class OnlineService : Service() {
    companion object {
        @Volatile private var conn: HttpURLConnection? = null
        fun kick() { runCatching { conn?.disconnect() } }
    }
    @Volatile private var running = true
    private var started = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("online", "Connection", NotificationManager.IMPORTANCE_MIN))
        startForeground(1, Notification.Builder(this, "online").setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Chatter online").setContentText("Connected for instant messages").build())
        if (!started) { started = true; Thread { loop() }.start() }
        return START_STICKY
    }

    override fun onDestroy() { running = false; kick() }

    private fun toast(t: String) = Handler(Looper.getMainLooper()).post { Toast.makeText(applicationContext, t, Toast.LENGTH_LONG).show() }

    private fun loop() {
        while (running) {
            val server = Online.server(this); val me = Online.user(this)
            if (server.isEmpty() || me.isEmpty()) { Thread.sleep(3000); continue }
            try {
                val c = URL("$server/stream?user=${Uri.encode(me)}&key=${Uri.encode(Online.key(this))}").openConnection() as HttpURLConnection
                conn = c; c.connectTimeout = 20000; c.readTimeout = 70000
                val code = c.responseCode
                if (code == 403) { toast("The username @$me is taken on this server. Pick another in settings."); Thread.sleep(20000) }
                else if (code == 200) c.inputStream.bufferedReader().forEachLine { if (it.startsWith("data:")) handle(it.substring(5).trim()) }
            } catch (_: Exception) {}
            Thread.sleep(2500)
        }
    }

    private fun handle(js: String) {
        val o = JSONObject(js)
        if (o.optString("type") == "del") { Store.deleteFrom(this, o.getLong("id"), "@" + o.getString("from")); return }
        val from = "@" + o.getString("from"); val body = o.getString("body")
        if (Store.add(this, Msg(o.getLong("id"), from, body, o.optLong("ts", System.currentTimeMillis()), false, 1, 1,
            o.optLong("rid", 0L), o.optString("rq", ""), !o.optBoolean("rm", false))))
            notifyMsg(this, from, body)
    }
}
