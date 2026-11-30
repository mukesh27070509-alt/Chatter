package com.example.glasssms

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.PhoneLookup
import android.telephony.SmsManager
import android.widget.Toast
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** status: 0 sending, 1 sent, 2 failed, 3 delivered.  ch: 0 SMS, 1 online */
data class Msg(val id: Long, val address: String, val body: String, val date: Long, val sent: Boolean, val status: Int = 1, val ch: Int = 0, val replyId: Long = 0L, val replyText: String = "", val replyMine: Boolean = false)

/** Same person regardless of +91 / spaces. Online users are "@name". */
fun key(a: String) = if (a.startsWith("@")) a.lowercase() else a.filter { it.isDigit() }.takeLast(10).ifEmpty { a }

object Store {
    var tick by mutableIntStateOf(0)
    private fun sp(ctx: Context) = ctx.getSharedPreferences("sms", 0)
    private fun load(ctx: Context) = JSONArray(sp(ctx).getString("m", "[]"))
    private fun bump() { Handler(Looper.getMainLooper()).post { tick++ } }
    private fun save(ctx: Context, a: JSONArray) { sp(ctx).edit().putString("m", a.toString()).apply(); bump() }

    fun all(ctx: Context): List<Msg> {
        val a = load(ctx)
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Msg(o.optLong("i", o.getLong("d")), o.getString("a"), o.getString("b"), o.getLong("d"), o.getBoolean("s"), o.optInt("t", 1), o.optInt("c", 0),
                o.optLong("r", 0L), o.optString("q", ""), o.optBoolean("rm", false))
        }
    }

    fun chats(ctx: Context): List<String> {
        val a = JSONArray(sp(ctx).getString("c", "[]"))
        return (0 until a.length()).map { a.getString(it) }
    }

    @Synchronized fun ensureChat(ctx: Context, addr: String) {
        val l = chats(ctx)
        if (l.none { key(it) == key(addr) }) sp(ctx).edit().putString("c", JSONArray(l + addr).toString()).apply()
    }

    /** Returns false if a message with this id already exists. */
    @Synchronized fun add(ctx: Context, m: Msg): Boolean {
        val a = load(ctx)
        for (i in 0 until a.length()) { val o = a.getJSONObject(i); if (o.optLong("i") == m.id && o.getString("a") == m.address) return false }
        a.put(JSONObject().put("i", m.id).put("a", m.address).put("b", m.body).put("d", m.date).put("s", m.sent).put("t", m.status).put("c", m.ch)
            .put("r", m.replyId).put("q", m.replyText).put("rm", m.replyMine))
        ensureChat(ctx, m.address)
        if (!m.sent) setFlag(ctx, "a", m.address, false) // new incoming message un-archives the chat
        save(ctx, a)
        return true
    }

    @Synchronized fun setStatus(ctx: Context, id: Long, st: Int) {
        val a = load(ctx)
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.optLong("i") == id) { val cur = o.optInt("t", 1); if (st == 2 || (cur != 2 && st > cur)) o.put("t", st) }
        }
        save(ctx, a)
    }

    // ----- delete / clear -----
    private fun keep(ctx: Context, f: (JSONObject) -> Boolean) {
        val a = load(ctx); val b = JSONArray()
        for (i in 0 until a.length()) { val o = a.getJSONObject(i); if (f(o)) b.put(o) }
        save(ctx, b)
    }
    @Synchronized fun deleteMsg(ctx: Context, id: Long) = keep(ctx) { it.optLong("i") != id }
    /** The other person deleted message [id] in their chat with us. */
    @Synchronized fun deleteFrom(ctx: Context, id: Long, addr: String) =
        keep(ctx) { !(it.optLong("i") == id && key(it.getString("a")) == key(addr)) }

    /** Deletes here, and asks the server to delete it on the other phone too. */
    fun deleteForEveryone(context: Context, m: Msg) {
        val ctx = context.applicationContext
        deleteMsg(ctx, m.id)
        Thread {
            var err: String? = null
            try {
                val c = URL(Online.server(ctx) + "/delete").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.connectTimeout = 20000; c.readTimeout = 20000; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                val j = JSONObject().put("from", Online.user(ctx)).put("key", Online.key(ctx)).put("to", m.address).put("id", m.id)
                c.outputStream.use { it.write(j.toString().toByteArray()) }
                val t = (if (c.responseCode in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
                if (!t.trim().startsWith("{")) err = "Deleted here only. Update the server (server.js) to delete on the other phone too."
                else if (c.responseCode !in 200..299) err = runCatching { JSONObject(t).getString("error") }.getOrDefault("Server error")
            } catch (e: Exception) { err = "Deleted here, but the server can't be reached to delete it on the other phone." }
            if (err != null) Handler(Looper.getMainLooper()).post { Toast.makeText(ctx, err, Toast.LENGTH_LONG).show() }
        }.start()
    }

    // ----- pin / archive (stored as sets of chat keys) -----
    private fun flags(ctx: Context, k: String): Set<String> {
        val a = JSONArray(sp(ctx).getString("f$k", "[]"))
        return (0 until a.length()).map { a.getString(it) }.toSet()
    }
    fun pinned(ctx: Context) = flags(ctx, "p")
    fun archived(ctx: Context) = flags(ctx, "a")
    @Synchronized fun setFlag(ctx: Context, k: String, addr: String, on: Boolean) {
        val s = flags(ctx, k).toMutableSet()
        if (if (on) s.add(key(addr)) else s.remove(key(addr))) { sp(ctx).edit().putString("f$k", JSONArray(s.toList()).toString()).apply(); bump() }
    }
    fun togglePin(ctx: Context, addr: String) = setFlag(ctx, "p", addr, key(addr) !in pinned(ctx))
    fun toggleArchive(ctx: Context, addr: String) {
        val on = key(addr) !in archived(ctx)
        setFlag(ctx, "a", addr, on)
        if (on) setFlag(ctx, "p", addr, false) // archived chats are not pinned
    }
    /** Removes the messages but keeps the (empty) chat. */
    @Synchronized fun clearChat(ctx: Context, addr: String) = keep(ctx) { key(it.getString("a")) != key(addr) }
    /** Removes messages and the chat itself. */
    @Synchronized fun deleteChat(ctx: Context, addr: String) {
        clearChat(ctx, addr)
        sp(ctx).edit().putString("c", JSONArray(chats(ctx).filter { key(it) != key(addr) }).toString()).apply()
        setFlag(ctx, "p", addr, false); setFlag(ctx, "a", addr, false)
        bump()
    }

    // ----- SMS (cellular, no internet) -----
    fun send(ctx: Context, to: String, body: String, reply: Msg? = null) {
        val num = to.filter { it.isDigit() || it == '+' }
        val id = System.currentTimeMillis()
        add(ctx, Msg(id, num, body, id, true, 0, 0, reply?.id ?: 0L, reply?.body?.take(120) ?: "", reply?.sent ?: false))
        try {
            @Suppress("DEPRECATION")
            val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            val parts = sm.divideMessage(body)
            fun pi(kind: Int, i: Int) = PendingIntent.getBroadcast(
                ctx, (id % 100000).toInt() * 100 + kind * 10 + i % 10,
                Intent(ctx, SmsStatusReceiver::class.java).putExtra("id", id).putExtra("kind", kind),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            sm.sendMultipartTextMessage(num, null, parts,
                ArrayList(parts.indices.map { pi(0, it) }), ArrayList(parts.indices.map { pi(1, it) }))
        } catch (e: Exception) { setStatus(ctx, id, 2) }
    }

    // ----- Online (internet, username only) -----
    fun sendOnline(context: Context, to: String, body: String, reply: Msg? = null) {
        val ctx = context.applicationContext
        val addr = "@" + Online.norm(to)
        val id = System.currentTimeMillis()
        add(ctx, Msg(id, addr, body, id, true, 0, 1, reply?.id ?: 0L, reply?.body?.take(120) ?: "", reply?.sent ?: false))
        Thread {
            var err: String? = null; var delivered = false
            val server = Online.server(ctx); val me = Online.user(ctx)
            if (server.isBlank() || me.isBlank()) err = "Set the server address and your username in settings (gear icon)"
            else try {
                val c = URL("$server/send").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.connectTimeout = 20000; c.readTimeout = 20000; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                val j = JSONObject().put("from", me).put("key", Online.key(ctx)).put("to", addr).put("body", body).put("id", id)
                    .put("rid", reply?.id ?: 0L).put("rq", reply?.body?.take(120) ?: "").put("rm", reply?.sent ?: false)
                c.outputStream.use { it.write(j.toString().toByteArray()) }
                if (c.responseCode in 200..299) delivered = JSONObject(c.inputStream.bufferedReader().readText()).optBoolean("delivered")
                else err = runCatching { JSONObject(c.errorStream.bufferedReader().readText()).getString("error") }.getOrDefault("Server error ${c.responseCode}")
            } catch (e: Exception) { err = "Can't reach the server. Check the address and your internet." }
            Handler(Looper.getMainLooper()).post {
                setStatus(ctx, id, if (err != null) 2 else if (delivered) 3 else 1)
                if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
            }
        }.start()
    }
}

object Online {
    const val DEFAULT_SERVER = "https://chatter-cjbk.onrender.com"
    private fun sp(ctx: Context) = ctx.getSharedPreferences("online", 0)
    fun norm(s: String) = s.lowercase().removePrefix("@").filter { (it.isLetterOrDigit() && it.code < 128) || it in "_.-" }.take(32)
    fun get(ctx: Context, k: String) = sp(ctx).getString(k, "")!!
    fun set(ctx: Context, k: String, v: String) { sp(ctx).edit().putString(k, v).apply() }
    fun user(ctx: Context) = norm(get(ctx, "user"))
    fun server(ctx: Context): String {
        val s = get(ctx, "server").trim().ifEmpty { DEFAULT_SERVER }.trimEnd('/')
        return if (s.isEmpty() || s.startsWith("http")) s else "https://$s"
    }
    /** Secret generated once per install; stops other people from taking your username. */
    fun key(ctx: Context): String = sp(ctx).getString("key", null)
        ?: java.util.UUID.randomUUID().toString().also { sp(ctx).edit().putString("key", it).apply() }
    fun configured(ctx: Context) = server(ctx).isNotEmpty() && user(ctx).isNotEmpty()
}

data class Contact(val name: String, val number: String)

object Contacts {
    private val cache = HashMap<String, String>()
    fun ok(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun name(ctx: Context, number: String): String? {
        if (number.startsWith("@") || !ok(ctx)) return null
        return cache.getOrPut(key(number)) {
            runCatching {
                ctx.contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                    arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: ""
        }.ifEmpty { null }
    }

    fun search(ctx: Context, q: String): List<Contact> {
        if (q.isEmpty() || !ok(ctx)) return emptyList()
        val like = "%$q%"
        return runCatching {
            ctx.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
                "${Phone.DISPLAY_NAME} LIKE ? OR ${Phone.NUMBER} LIKE ?", arrayOf(like, like), "${Phone.DISPLAY_NAME} ASC")
                ?.use { c -> buildList { while (c.moveToNext() && size < 30) add(Contact(c.getString(0) ?: "", c.getString(1) ?: "")) } }
                ?.distinctBy { key(it.number) }?.take(5) ?: emptyList()
        }.getOrDefault(emptyList())
    }
}

object Prefs {
    var wall by mutableStateOf("Aurora")
    var rev by mutableIntStateOf(0)
    fun load(ctx: Context) { wall = ctx.getSharedPreferences("set", 0).getString("wall", "Aurora")!! }
    fun set(ctx: Context, w: String) { wall = w; ctx.getSharedPreferences("set", 0).edit().putString("wall", w).apply() }
}
