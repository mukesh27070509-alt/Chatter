@file:OptIn(ExperimentalFoundationApi::class)
package com.example.glasssms

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App() }
    }
}

// ---------- theme: follows the phone's light / dark mode ----------
val LocalDark = compositionLocalOf { true }
@Composable fun ink() = if (LocalDark.current) Color.White else Color(0xFF0F172A)

val Presets = linkedMapOf(
    "Aurora" to listOf(0xFF7C4DFFL, 0xFF00E5FFL, 0xFFFF4081L),
    "Sunset" to listOf(0xFFFF6D00L, 0xFFFF4081L, 0xFFFFC400L),
    "Ocean" to listOf(0xFF2979FFL, 0xFF00E5FFL, 0xFF1DE9B6L),
    "Mint" to listOf(0xFF00C853L, 0xFF64FFDAL, 0xFFB2FF59L)
)

/** Liquid-glass surface: translucent gradient + specular rim light. Adapts to light/dark. */
fun Modifier.glass(shape: Shape, tint: Color? = null): Modifier = composed {
    val d = LocalDark.current
    val t = tint ?: Color.White
    clip(shape)
        .background(Brush.verticalGradient(listOf(t.copy(if (d) .26f else .62f), t.copy(if (d) .08f else .30f))))
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.9f), Color.White.copy(.05f), Color.White.copy(.4f), Color.White.copy(.05f))), shape)
}

// ---------- spring helpers ----------
/** Tap = squash + bouncy release + haptic tick. Optional long-press. */
fun Modifier.springClickLong(onLong: (() -> Unit)?, onClick: () -> Unit): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val s by animateFloatAsState(if (pressed) .88f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press")
    val haptic = LocalHapticFeedback.current
    val cb by rememberUpdatedState(onClick)
    val lp by rememberUpdatedState(onLong)
    graphicsLayer { scaleX = s; scaleY = s }.pointerInput(onLong != null) {
        val longCb: ((Offset) -> Unit)? = if (onLong != null) ({ _: Offset ->
            haptic.performHapticFeedback(HapticFeedbackType.LongPress); lp?.invoke(); Unit
        }) else null
        detectTapGestures(
            onPress = { pressed = true; tryAwaitRelease(); pressed = false },
            onLongPress = longCb,
            onTap = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); cb() })
    }
}
fun Modifier.springClick(onClick: () -> Unit): Modifier = springClickLong(null, onClick)

/** Scroll "jelly": items stretch and wobble back on a spring while scrolling. */
@Composable
fun rememberJelly(): Pair<Animatable<Float, AnimationVector1D>, NestedScrollConnection> {
    val a = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val c = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                scope.launch {
                    a.snapTo((a.value + available.y * .06f).coerceIn(-28f, 28f))
                    a.animateTo(0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow))
                }
                return Offset.Zero
            }
        }
    }
    return a to c
}

fun Modifier.jelly(a: Animatable<Float, AnimationVector1D>, i: Int, st: LazyListState): Modifier = graphicsLayer {
    val rel = (i - st.firstVisibleItemIndex).coerceIn(0, 12)
    translationY = a.value * (1f + rel * .12f)
    scaleX = 1f - abs(a.value) * .0015f
}

// ---------- text ----------
@Composable
fun Text(s: String, modifier: Modifier = Modifier, size: TextUnit = 16.sp, weight: FontWeight = FontWeight.Normal,
         alpha: Float = 1f, maxLines: Int = Int.MAX_VALUE) =
    androidx.compose.foundation.text.BasicText(s, modifier,
        TextStyle(color = ink().copy(alpha), fontSize = size, fontWeight = weight), maxLines = maxLines)

@Composable
fun GlassField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier) {
    Box(modifier.glass(RoundedCornerShape(26.dp)).padding(horizontal = 18.dp, vertical = 13.dp)) {
        if (value.isEmpty()) Text(hint, alpha = .5f)
        BasicTextField(value, onChange, textStyle = TextStyle(color = ink(), fontSize = 16.sp),
            cursorBrush = SolidColor(ink()), modifier = Modifier.fillMaxWidth())
    }
}

// ---------- action sheet (message menu, chat menu) ----------
data class Act(val label: String, val danger: Boolean = false, val run: () -> Unit)
data class Sheet(val title: String, val acts: List<Act>)

@Composable
fun SheetHost(sheet: Sheet?, onDismiss: () -> Unit) {
    var last by remember { mutableStateOf<Sheet?>(null) }
    SideEffect { if (sheet != null) last = sheet }
    val cur = sheet ?: last
    AnimatedVisibility(sheet != null,
        enter = fadeIn() + slideInVertically(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)) { it },
        exit = fadeOut() + slideOutVertically { it }) {
        if (cur != null) Box(Modifier.fillMaxSize().background(Color.Black.copy(.4f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }, Alignment.BottomCenter) {
            Column(Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth().glass(RoundedCornerShape(28.dp))
                .pointerInput(Unit) { detectTapGestures { } }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(cur.title, Modifier.padding(8.dp), 14.sp, FontWeight.SemiBold, alpha = .6f, maxLines = 1)
                cur.acts.forEach { a ->
                    Text(a.label, Modifier.fillMaxWidth().springClick { onDismiss(); a.run() }
                        .glass(RoundedCornerShape(18.dp), if (a.danger) Color(0xFFFF5252) else null).padding(14.dp), 16.sp, FontWeight.Medium)
                }
                Text("Cancel", Modifier.fillMaxWidth().springClick(onDismiss).padding(12.dp), alpha = .7f)
            }
        }
    }
}

// ---------- wallpaper ----------
@Composable
fun Backdrop() {
    val d = LocalDark.current
    val ctx = LocalContext.current
    val w = Prefs.wall
    if (w == "system") { // the real phone wallpaper shows through the transparent window
        Box(Modifier.fillMaxSize().background(Color.Black.copy(if (d) .35f else .05f))); return
    }
    val bmp = remember(w, Prefs.rev) {
        if (w == "custom") BitmapFactory.decodeFile(File(ctx.filesDir, "wall.jpg").path)?.asImageBitmap() else null
    }
    if (bmp != null) {
        Box(Modifier.fillMaxSize()) {
            Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(if (d) .4f else .05f)))
        }; return
    }
    val cols = (Presets[w] ?: Presets["Aurora"]!!).map { Color(it) }
    val t by rememberInfiniteTransition(label = "float").animateFloat(0f, 1f,
        infiniteRepeatable(tween(9000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "t")
    val base = if (d) listOf(Color(0xFF0B1030), Color(0xFF1B0B3A), Color(0xFF062B3A))
               else listOf(Color(0xFFF3F6FF), Color(0xFFEDE7FF), Color(0xFFE3F6F9))
    val a = if (d) 1f else .55f
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(base))) {
        Box(Modifier.align(Alignment.TopStart).graphicsLayer { translationX = (t - .5f) * 200f; translationY = t * 120f }
            .size(380.dp).background(Brush.radialGradient(listOf(cols[0].copy(a), Color.Transparent)), CircleShape))
        Box(Modifier.align(Alignment.CenterEnd).graphicsLayer { translationX = (.5f - t) * 220f; translationY = (t - .5f) * 260f }
            .size(360.dp).background(Brush.radialGradient(listOf(cols[1].copy(a), Color.Transparent)), CircleShape))
        Box(Modifier.align(Alignment.BottomStart).graphicsLayer { translationX = t * 160f; translationY = (.5f - t) * 200f }
            .size(400.dp).background(Brush.radialGradient(listOf(cols[2].copy(a), Color.Transparent)), CircleShape))
    }
}

// ---------- app + navigation ----------
@Composable
fun App() {
    val ctx = LocalContext.current
    val act = ctx as Activity
    val dark = isSystemInDarkTheme()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Store.tick++ }
    LaunchedEffect(Unit) {
        Prefs.load(ctx)
        launcher.launch(buildList {
            add(Manifest.permission.SEND_SMS); add(Manifest.permission.RECEIVE_SMS); add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray())
        startOnline(ctx)
    }
    LaunchedEffect(Prefs.wall, dark) {
        if (Prefs.wall == "system") {
            act.window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            act.window.setBackgroundDrawable(ColorDrawable(0))
        } else {
            act.window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            act.window.setBackgroundDrawable(ColorDrawable(if (dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()))
        }
    }
    var open by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    val closeSettings = { showSettings = false; startOnline(ctx, kick = true) }
    BackHandler(showSettings) { closeSettings() }
    BackHandler(open != null && !showSettings) { open = null }
    CompositionLocalProvider(LocalDark provides dark) {
        Box(Modifier.fillMaxSize()) {
            Backdrop()
            AnimatedContent(open, label = "nav", transitionSpec = {
                val fwd = targetState != null
                val sp = spring<IntOffset>(Spring.DampingRatioLowBouncy, Spring.StiffnessMedium)
                (slideInHorizontally(sp) { if (fwd) it else -it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally(sp) { if (fwd) -it / 3 else it } + fadeOut())
            }) { o -> if (o == null) Threads({ open = it }, { showSettings = true }) else Chat(o) { open = null } }
            AnimatedVisibility(showSettings,
                enter = fadeIn() + scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), initialScale = .8f),
                exit = fadeOut() + scaleOut(targetScale = .9f)) { SettingsPanel { closeSettings() } }
        }
    }
}

// ---------- conversations ----------
data class Thr(val k: String, val addr: String, val last: Msg?)

@Composable
fun Threads(onOpen: (String) -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    val threads = remember(Store.tick) {
        val all = Store.all(ctx)
        val byKey = all.groupBy { key(it.address) }
        (Store.chats(ctx) + all.map { it.address }).distinctBy { key(it) }.map { a ->
            val last = byKey[key(a)]?.maxByOrNull { it.date }
            Thr(key(a), last?.address ?: a, last)
        }.sortedByDescending { it.last?.date ?: 0L }
    }
    val st = rememberLazyListState()
    val (jelly, conn) = rememberJelly()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
            Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Messages", Modifier.weight(1f), 26.sp, FontWeight.Bold)
                Box(Modifier.size(40.dp).springClick(onSettings).glass(CircleShape), Alignment.Center) { Text("⚙", size = 20.sp) }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(40.dp).springClick { onOpen("") }.glass(CircleShape), Alignment.Center) { Text("+", size = 24.sp) }
            }
            Spacer(Modifier.height(12.dp))
            if (threads.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No messages yet\nTap + to start", alpha = .6f) }
            LazyColumn(Modifier.nestedScroll(conn), st, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(threads, key = { _, t -> t.k }) { i, t ->
                    val name = Contacts.name(ctx, t.addr) ?: t.addr
                    Column(Modifier.fillMaxWidth()
                        .animateItemPlacement(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow))
                        .jelly(jelly, i, st)
                        .springClickLong({ sheet = Sheet(name, listOf(
                            Act("Clear chat") { Store.clearChat(ctx, t.addr) },
                            Act("Delete chat", true) { Store.deleteChat(ctx, t.addr) })) }) { onOpen(t.addr) }
                        .glass(RoundedCornerShape(22.dp)).padding(16.dp)) {
                        Row {
                            Text(name, Modifier.weight(1f), 17.sp, FontWeight.SemiBold, maxLines = 1)
                            if (t.last != null) Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t.last.date)), size = 12.sp, alpha = .6f)
                        }
                        Text(t.last?.body ?: "No messages", size = 14.sp, alpha = .7f, maxLines = 1)
                    }
                }
            }
        }
        SheetHost(sheet) { sheet = null }
    }
}

@Composable
fun Chat(initial: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var to by remember { mutableStateOf(initial) }
    var picked by remember { mutableStateOf(initial.isNotEmpty()) }
    var ch by remember { mutableIntStateOf(if (initial.startsWith("@")) 1 else 0) } // 0 SMS, 1 Online (while choosing recipient)
    var text by remember { mutableStateOf("") }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    val openedAt = remember { System.currentTimeMillis() }
    val st = rememberLazyListState()
    val (jelly, conn) = rememberJelly()
    val msgs = remember(Store.tick, to) {
        if (to.isEmpty()) emptyList() else Store.all(ctx).filter { key(it.address) == key(to) }.sortedByDescending { it.date }
    }
    val sugg = remember(to, picked, ch, Store.tick) { if (!picked && ch == 0) Contacts.search(ctx, to.trim()) else emptyList() }
    val showRow = !picked && (if (ch == 1) to.isNotBlank() else to.count { it.isDigit() } >= 3)

    fun doSend() {
        if (text.isBlank() || to.isBlank()) return
        if (ch == 1 && !to.startsWith("@")) to = "@" + Online.norm(to)
        picked = true
        val body = text.trim(); text = ""
        if (to.startsWith("@")) Store.sendOnline(ctx, to, body) else Store.send(ctx, to.trim(), body)
        scope.launch { st.animateScrollToItem(0) }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp)) {
            Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).springClick(onBack), Alignment.Center) { Text("‹", size = 28.sp) }
                if (!picked) GlassField(to, { to = it }, if (ch == 1) "Username" else "To: name or number", Modifier.weight(1f))
                else {
                    val title = Contacts.name(ctx, to) ?: to
                    Text(title, Modifier.weight(1f).padding(start = 8.dp), 18.sp, FontWeight.SemiBold, maxLines = 1)
                    Box(Modifier.size(40.dp).springClick {
                        sheet = Sheet(title, listOf(
                            Act("Clear chat") { Store.clearChat(ctx, to) },
                            Act("Delete chat", true) { Store.deleteChat(ctx, to); onBack() }))
                    }, Alignment.Center) { Text("⋮", size = 22.sp, weight = FontWeight.Bold) }
                }
            }
            AnimatedVisibility(showRow || sugg.isNotEmpty(),
                enter = expandVertically(spring(Spring.DampingRatioLowBouncy)) + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp).glass(RoundedCornerShape(22.dp)).padding(6.dp)) {
                    sugg.forEach { c ->
                        Column(Modifier.fillMaxWidth().springClick { to = c.number; picked = true }.padding(12.dp)) {
                            Text(c.name, size = 16.sp, weight = FontWeight.SemiBold)
                            Text(c.number, size = 13.sp, alpha = .6f)
                        }
                    }
                    if (showRow) Text(if (ch == 1) "Chat with @${Online.norm(to)}" else "Send to ${to.trim()}",
                        Modifier.fillMaxWidth().springClick { if (ch == 1) to = "@" + Online.norm(to); picked = true }.padding(12.dp),
                        15.sp, FontWeight.Medium)
                }
            }
            LazyColumn(Modifier.weight(1f).nestedScroll(conn).padding(vertical = 8.dp), st, reverseLayout = true,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(msgs, key = { _, m -> m.id }) { i, m ->
                    Bubble(m, m.id > openedAt, Modifier
                        .animateItemPlacement(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow))
                        .jelly(jelly, i, st)) {
                        sheet = Sheet("Message", listOf(
                            Act("Copy") { ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("message", m.body)) },
                            Act("Delete message", true) { Store.deleteMsg(ctx, m.id) }))
                    }
                }
            }
            if (!picked) Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("SMS (no internet)", "Online (username)").forEachIndexed { i, n ->
                    Text(n, Modifier.springClick { ch = i }
                        .glass(RoundedCornerShape(16.dp), if (ch == i) Color(0xFF40C4FF) else null)
                        .padding(horizontal = 14.dp, vertical = 7.dp), 13.sp, if (ch == i) FontWeight.Bold else FontWeight.Normal)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassField(text, { text = it }, "Message", Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(48.dp).springClick { doSend() }.glass(CircleShape, Color(0xFF40C4FF)), Alignment.Center) {
                    Text("↑", size = 22.sp, weight = FontWeight.Bold)
                }
            }
        }
        SheetHost(sheet) { sheet = null }
    }
}

@Composable
fun Bubble(m: Msg, fresh: Boolean, modifier: Modifier, onLong: () -> Unit) {
    val sc = remember { Animatable(if (fresh) .4f else 1f) }
    LaunchedEffect(Unit) { if (fresh) sc.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) }
    Column(modifier.fillMaxWidth().graphicsLayer {
        scaleX = sc.value; scaleY = sc.value; alpha = sc.value.coerceIn(0f, 1f)
        transformOrigin = TransformOrigin(if (m.sent) 1f else 0f, 1f)
    }, horizontalAlignment = if (m.sent) Alignment.End else Alignment.Start) {
        Text(m.body, Modifier.widthIn(max = 280.dp).springClickLong(onLong) {}
            .glass(RoundedCornerShape(22.dp), if (m.sent) Color(0xFF40C4FF) else null)
            .padding(horizontal = 16.dp, vertical = 10.dp), 16.sp)
        if (m.sent) Text((if (m.ch == 1) "Online · " else "") +
            when (m.status) { 0 -> "Sending…"; 1 -> "Sent"; 2 -> "Failed"; else -> "Delivered" },
            Modifier.padding(top = 2.dp, end = 6.dp), 11.sp, alpha = .55f)
    }
}

// ---------- settings ----------
@Composable
fun SettingsPanel(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }?.let { bmp ->
                val s = 1600f / maxOf(bmp.width, bmp.height)
                val b = if (s < 1) Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true) else bmp
                File(ctx.filesDir, "wall.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                Prefs.rev++; Prefs.set(ctx, "custom")
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.45f)).imePadding()
        .pointerInput(Unit) { detectTapGestures { onClose() } }, Alignment.Center) {
        Column(Modifier.statusBarsPadding().padding(24.dp).glass(RoundedCornerShape(30.dp))
            .pointerInput(Unit) { detectTapGestures { } }.padding(22.dp).verticalScroll(rememberScrollState())) {
            Text("Wallpaper", size = 22.sp, weight = FontWeight.Bold)
            Text("Colours follow your phone's light / dark mode.", Modifier.padding(top = 4.dp, bottom = 16.dp), 13.sp, alpha = .65f)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Presets.forEach { (n, c) ->
                    val sel = Prefs.wall == n
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(54.dp).springClick { Prefs.set(ctx, n) }.clip(CircleShape)
                            .background(Brush.linearGradient(c.map { Color(it) }))
                            .border(if (sel) 3.dp else 1.dp, Color.White.copy(if (sel) 1f else .4f), CircleShape))
                        Text(n, Modifier.padding(top = 4.dp), 11.sp, alpha = .7f)
                    }
                }
            }
            Option("System wallpaper", Prefs.wall == "system") { Prefs.set(ctx, "system") }
            Option("Choose a photo…", Prefs.wall == "custom") {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            Text("Online messages", Modifier.padding(top = 22.dp), 18.sp, FontWeight.Bold)
            Text("Chat with other Chatter users over the internet using just a username. No phone number or sign-up.",
                Modifier.padding(top = 2.dp, bottom = 8.dp), 12.sp, alpha = .6f)
            var srv by remember { mutableStateOf(Online.get(ctx, "server").ifEmpty { Online.DEFAULT_SERVER }) }
            var usr by remember { mutableStateOf(Online.get(ctx, "user")) }
            GlassField(srv, { srv = it; Online.set(ctx, "server", it.trim()) }, "Server address (https://…)", Modifier.fillMaxWidth())
            GlassField(usr, { usr = it; Online.set(ctx, "user", it) }, "Your username", Modifier.fillMaxWidth().padding(top = 8.dp))
            if (Online.norm(usr).isNotEmpty()) Text("You are @${Online.norm(usr)}", Modifier.padding(top = 6.dp, start = 8.dp), 13.sp, alpha = .7f)
        }
    }
}

@Composable
fun Option(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).springClick(onClick)
        .glass(RoundedCornerShape(18.dp), if (selected) Color(0xFF40C4FF) else null).padding(14.dp)) {
        Text(label, Modifier.weight(1f)); if (selected) Text("✓")
    }
}
