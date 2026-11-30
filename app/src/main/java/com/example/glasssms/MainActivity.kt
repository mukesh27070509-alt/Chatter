@file:OptIn(ExperimentalFoundationApi::class)
package com.example.glasssms

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.media.MediaRecorder
import android.database.Cursor
import org.json.JSONObject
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.math.abs
import kotlin.math.sqrt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App() }
    }
}

// ---------- theme: follows the phone's light / dark mode ----------
val LocalDark = compositionLocalOf { true }
object ActiveChat { var address by mutableStateOf("") }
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

// ---------- refraction physics ----------
/** Each glass button registers a "lens" (x, y, radius, strength). Android 13+ bends the pixels beneath it with a shader. */
object Lens {
    private val m = mutableStateMapOf<Int, FloatArray>()
    private var n = 0
    fun nextId() = n++
    fun put(id: Int, v: FloatArray) { m[id] = v }
    fun remove(id: Int) { m.remove(id) }
    fun packed(): FloatArray {
        val out = FloatArray(24)
        m.values.sortedByDescending { it[3] }.take(6).forEachIndexed { i, v -> v.copyInto(out, i * 4) }
        return out
    }
}

object LensFx { // only touched on Android 13+
    private val shader by lazy {
        android.graphics.RuntimeShader("""
            uniform shader content;
            uniform float4 lens[6];
            half4 main(float2 p) {
                float2 q = p;
                float2 ca = float2(0.0);
                for (int i = 0; i < 6; i++) {
                    float s = lens[i].w;
                    if (s > 0.001) {
                        float2 d = p - lens[i].xy;
                        float r = lens[i].z;
                        float dist = length(d);
                        if (dist < r) {
                            float t = dist / r;
                            q = lens[i].xy + d * (1.0 - s * (1.0 - t * t));
                            ca = d / max(dist, 0.001) * s * 6.0 * t * t * t;
                        }
                    }
                }
                half4 base = content.eval(q);
                half4 rr = content.eval(q + ca);
                half4 bb = content.eval(q - ca);
                return half4(rr.r, base.g, bb.b, base.a);
            }
        """)
    }
    fun effect(data: FloatArray): androidx.compose.ui.graphics.RenderEffect {
        shader.setFloatUniform("lens", data)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}

/**
 * Dynamic glass button: spring squash with overshoot, a specular highlight that slides to your finger,
 * and (Android 13+) real refraction that swells while pressed and settles with the spring.
 */
fun Modifier.glassButton(shape: Shape, tint: Color? = null, lens: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val cb by rememberUpdatedState(onClick)
    var pressed by remember { mutableStateOf(false) }
    var touch by remember { mutableStateOf(Offset(.3f, .2f)) }
    val p = animateFloatAsState(if (pressed) 1f else 0f, spring(Spring.DampingRatioMediumBouncy, 380f), label = "gp")
    val hx = animateFloatAsState(touch.x, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessLow), label = "hx")
    val hy = animateFloatAsState(touch.y, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessLow), label = "hy")
    val id = remember { Lens.nextId() }
    val holder = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val push = {
        val c = holder[0]
        if (lens && Build.VERSION.SDK_INT >= 33 && c != null && c.isAttached) {
            val pos = c.positionInRoot(); val w = c.size.width.toFloat(); val h = c.size.height.toFloat()
            Lens.put(id, floatArrayOf(pos.x + w / 2f, pos.y + h / 2f, sqrt(w * w + h * h) / 2f * .8f, (.09f + .36f * p.value).coerceIn(0f, .5f)))
        }
    }
    LaunchedEffect(Unit) { snapshotFlow { p.value }.collect { push() } }
    DisposableEffect(Unit) { onDispose { Lens.remove(id) } }
    this.onGloballyPositioned { holder[0] = it; push() }
        .graphicsLayer { val sc = 1f - .12f * p.value; scaleX = sc; scaleY = sc }
        .pointerInput(Unit) {
            detectTapGestures(
                onPress = { o ->
                    touch = Offset(o.x / size.width, o.y / size.height); pressed = true
                    tryAwaitRelease()
                    pressed = false; touch = Offset(.3f, .2f)
                },
                onTap = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); cb() })
        }
        .glass(shape, tint)
        .drawBehind {
            val a = .28f + .25f * p.value.coerceIn(0f, 1f)
            drawRect(Brush.radialGradient(listOf(Color.White.copy(a), Color.Transparent),
                center = Offset(hx.value * size.width, hy.value * size.height), radius = size.maxDimension * .75f))
        }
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
            cursorBrush = SolidColor(ink()), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), modifier = Modifier.fillMaxWidth())
    }
}

// ---------- overlays: action sheet + floating options menu (bottom-right) ----------
data class Act(val label: String, val danger: Boolean = false, val run: () -> Unit)
data class Sheet(val title: String, val acts: List<Act>)
data class FabItem(val icon: String, val label: String, val run: () -> Unit)

/** Anything that sits on top of the app. While one is open, the screen behind it blurs. */
object Overlay {
    var sheet by mutableStateOf<Sheet?>(null)
    var menu by mutableStateOf(false)
    var items by mutableStateOf<List<FabItem>>(emptyList())
    var fabBottom by mutableStateOf(0.dp)
}

@Composable
fun SheetHost(sheet: Sheet?, onDismiss: () -> Unit) {
    var last by remember { mutableStateOf<Sheet?>(null) }
    SideEffect { if (sheet != null) last = sheet }
    val cur = sheet ?: last
    AnimatedVisibility(sheet != null,
        enter = fadeIn() + slideInVertically(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)) { it },
        exit = fadeOut() + slideOutVertically { it }) {
        if (cur != null) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } }, Alignment.BottomCenter) {
            Column(Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth().glass(RoundedCornerShape(28.dp))
                .pointerInput(Unit) { detectTapGestures { } }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(cur.title, Modifier.padding(8.dp), 14.sp, FontWeight.SemiBold, alpha = .7f)
                cur.acts.forEach { a ->
                    Text(a.label, Modifier.fillMaxWidth().glassButton(RoundedCornerShape(18.dp), if (a.danger) Color(0xFFFF5252) else null, lens = false) { onDismiss(); a.run() }
                        .padding(14.dp), 16.sp, FontWeight.Medium)
                }
                Text("Cancel", Modifier.fillMaxWidth().springClick(onDismiss).padding(12.dp), alpha = .7f)
            }
        }
    }
}

@Composable
fun BoxScope.FabMenu(hidden: Boolean) {
    val items = Overlay.items
    val open = Overlay.menu
    if (hidden || items.isEmpty()) return
    val rot by animateFloatAsState(if (open) 45f else 0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "rot")
    Column(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().imePadding()
        .padding(end = 16.dp, bottom = 16.dp + Overlay.fabBottom),
        horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.forEachIndexed { i, fi ->
            AnimatedVisibility(open,
                enter = fadeIn() + scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), initialScale = .4f, transformOrigin = TransformOrigin(1f, 1f)) +
                    slideInVertically(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) { full -> full * (items.size - i) },
                exit = fadeOut() + scaleOut(targetScale = .5f, transformOrigin = TransformOrigin(1f, 1f))) {
                Text("${fi.icon}  ${fi.label}", Modifier.glassButton(RoundedCornerShape(26.dp)) { Overlay.menu = false; fi.run() }
                    .padding(horizontal = 20.dp, vertical = 13.dp), 15.sp, FontWeight.Medium)
            }
        }
        Box(Modifier.size(62.dp).glassButton(CircleShape, Color(0xFF40C4FF)) { Overlay.menu = !Overlay.menu }, Alignment.Center) {
            Text("+", Modifier.graphicsLayer { rotationZ = rot }, 30.sp, FontWeight.Light)
        }
    }
}

// ---------- wallpaper ----------
@Composable
fun Backdrop() {
    val d = LocalDark.current
    val ctx = LocalContext.current
    val chatAddr = ActiveChat.address
    val w = if (chatAddr.isNotBlank()) Store.chatWallpaper(ctx, chatAddr).ifBlank { Prefs.wall } else Prefs.wall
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
    val systemDark = isSystemInDarkTheme()
    val dark = when (Prefs.theme) { "light" -> false; "dark" -> true; else -> systemDark }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Store.tick++ }
    var signedIn by remember { mutableStateOf(Online.authenticated(ctx)) }
    LaunchedEffect(Unit) {
        Prefs.load(ctx)
        launcher.launch(buildList {
            add(Manifest.permission.SEND_SMS); add(Manifest.permission.RECEIVE_SMS); add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray())
        signedIn = Online.authenticated(ctx)
        if (signedIn) startOnline(ctx)
    }
    LaunchedEffect(Prefs.wall, Prefs.theme, dark) {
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
    BackHandler(open != null) { open = null }
    BackHandler(showSettings) { closeSettings() }
    BackHandler(Overlay.menu) { Overlay.menu = false }
    BackHandler(Overlay.sheet != null) { Overlay.sheet = null }

    val overlay = showSettings || Overlay.menu || Overlay.sheet != null
    val blurR by animateDpAsState(if (overlay) 22.dp else 0.dp, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessLow), label = "blur")
    val dim by animateFloatAsState(if (overlay) (if (Build.VERSION.SDK_INT >= 31) .28f else .55f) else 0f, label = "dim")
    val lensMod = if (Build.VERSION.SDK_INT >= 33) Modifier.graphicsLayer { renderEffect = LensFx.effect(Lens.packed()) } else Modifier

    CompositionLocalProvider(LocalDark provides dark) {
        Box(Modifier.fillMaxSize()) {
            // content layer: refraction shader inside, overlay blur outside
            Box(Modifier.fillMaxSize().blur(blurR)) {
                Box(Modifier.fillMaxSize().then(lensMod)) {
                    Backdrop()
                    if (!signedIn) {
                        LoginRegisterScreen { signedIn = true; startOnline(ctx, kick = true) }
                    } else {
                        AnimatedContent(open, label = "nav", transitionSpec = {
                            val fwd = targetState != null
                            val sp = spring<IntOffset>(Spring.DampingRatioLowBouncy, Spring.StiffnessMedium)
                            (slideInHorizontally(sp) { if (fwd) it else -it / 3 } + fadeIn()) togetherWith
                                (slideOutHorizontally(sp) { if (fwd) -it / 3 else it } + fadeOut())
                        }) { o -> if (o == null) Threads({ open = it }, { showSettings = true }) else Chat(o) { open = null } }
                    }
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(dim)))
            if (Overlay.menu) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { Overlay.menu = false } })
            FabMenu(hidden = showSettings || Overlay.sheet != null)
            SheetHost(Overlay.sheet) { Overlay.sheet = null }
            AnimatedVisibility(showSettings,
                enter = fadeIn() + scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), initialScale = .8f),
                exit = fadeOut() + scaleOut(targetScale = .9f)) { SettingsPanel(onClose = { closeSettings() }, onSignOut = { closeSettings(); Online.signOut(ctx); signedIn = false }) }
        }
    }
}

// ---------- account entry: username + password, backed by the relay server ----------
@Composable
fun LoginRegisterScreen(onSuccess: () -> Unit) {
    val ctx = LocalContext.current
    var register by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf(Online.get(ctx, "user")) }
    var password by remember { mutableStateOf("") }
    var server by remember { mutableStateOf(Online.get(ctx, "server").ifBlank { Online.DEFAULT_SERVER }) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 26.dp), verticalArrangement = Arrangement.Center) {
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(30.dp)).padding(24.dp)) {
            Text("Chatter", size = 32.sp, weight = FontWeight.Bold)
            Text(if (register) "Create your account" else "Welcome back", Modifier.padding(top = 4.dp, bottom = 22.dp), 15.sp, alpha = .7f)
            GlassField(username, { username = it }, "Username", Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp)).padding(horizontal = 18.dp, vertical = 13.dp)) {
                if (password.isEmpty()) Text("Password", alpha = .5f)
                BasicTextField(password, { password = it }, modifier = Modifier.fillMaxWidth(),
                    textStyle = TextStyle(color = ink(), fontSize = 16.sp), cursorBrush = SolidColor(ink()),
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, capitalization = KeyboardCapitalization.None))
            }
            Spacer(Modifier.height(10.dp))
            GlassField(server, { server = it.trim(); Online.set(ctx, "server", it.trim()) }, "Server URL", Modifier.fillMaxWidth())
            if (notice.isNotBlank()) Text(notice, Modifier.padding(top = 10.dp), 12.sp, alpha = .85f)
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().height(50.dp).glassButton(RoundedCornerShape(18.dp), Color(0xFF40C4FF), lens = false) {
                if (busy) return@glassButton
                val clean = Online.norm(username)
                if (clean.length < 3 || password.length < 8) { notice = "Use a 3–32 character username and a password of at least 8 characters."; return@glassButton }
                if (!server.startsWith("https://") && !server.startsWith("http://")) { notice = "Enter a valid server URL."; return@glassButton }
                Online.set(ctx, "server", server.trimEnd('/')); busy = true; notice = "Connecting…"
                Online.authenticate(ctx, register, clean, password) { ok, msg -> busy = false; notice = msg; if (ok) onSuccess() }
            }, Alignment.Center) { Text(if (busy) "Please wait…" else if (register) "Create account" else "Log in", size = 16.sp, weight = FontWeight.Bold) }
            Text(if (register) "Already registered? Log in" else "New to Chatter? Create an account",
                Modifier.fillMaxWidth().padding(top = 17.dp).springClick { register = !register; notice = "" }, 13.sp, alpha = .85f)
            Text("Passwords are securely hashed on the server. Never share your password.", Modifier.padding(top = 14.dp), 11.sp, alpha = .55f)
        }
    }
}

// ---------- conversations ----------
data class Thr(val k: String, val addr: String, val last: Msg?)

@Composable
fun Threads(onOpen: (String) -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var showArchived by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("All") }
    var newFolder by remember { mutableStateOf("") }
    var folderDialog by remember { mutableStateOf(false) }
    val pins = remember(Store.tick) { Store.pinned(ctx) }
    val arch = remember(Store.tick) { Store.archived(ctx) }
    val allThreads = remember(Store.tick) {
        val all = Store.all(ctx); val byKey = all.groupBy { key(it.address) }
        (Store.chats(ctx) + all.map { it.address }).distinctBy { key(it) }.map { a ->
            val last = byKey[key(a)]?.maxByOrNull { it.date }; Thr(key(a), last?.address ?: a, last)
        }
    }
    val archivedCount = allThreads.count { it.k in arch }
    val folders = remember(Store.tick) { Store.folderNames(ctx) }
    val threads = allThreads.filter { (it.k in arch) == showArchived }
        .filter { folder == "All" || Store.folder(ctx, it.addr) == folder }
        .filter { t -> query.isBlank() || (Contacts.name(ctx, t.addr) ?: t.addr).contains(query, true) || Store.all(ctx).any { key(it.address) == t.k && it.body.contains(query, true) } }
        .sortedWith(compareByDescending<Thr> { it.k in pins }.thenByDescending { Store.isUnread(ctx, it.addr) }.thenByDescending { it.last?.date ?: 0L })
    val openNow by rememberUpdatedState(onOpen); val settingsNow by rememberUpdatedState(onSettings)
    BackHandler(showArchived) { showArchived = false }
    LaunchedEffect(showArchived, archivedCount) {
        Overlay.fabBottom = 0.dp; Overlay.menu = false
        Overlay.items = listOf(FabItem("✎", "New chat") { openNow("") },
            if (!showArchived) FabItem("🗄", "Archived ($archivedCount)") { showArchived = true } else FabItem("‹", "All chats") { showArchived = false },
            FabItem("📁", "New folder") { folderDialog = true }, FabItem("⚙", "Settings") { settingsNow() })
    }
    if (folderDialog) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { folderDialog = false }) {
            Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(20.dp)) {
                Text("Create chat folder", size = 19.sp, weight = FontWeight.Bold)
                GlassField(newFolder, { newFolder = it }, "Folder name", Modifier.fillMaxWidth().padding(top = 12.dp))
                Text("Create", Modifier.fillMaxWidth().padding(top = 12.dp).springClick { Store.addFolder(ctx, newFolder); folder = newFolder.trim(); newFolder = ""; folderDialog = false }.glass(RoundedCornerShape(14.dp)).padding(12.dp), weight = FontWeight.SemiBold)
            }
        }
    }
    val st = rememberLazyListState(); val (jelly, conn) = rememberJelly()
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
        Text(if (showArchived) "Archived chats" else "Messages", Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(horizontal = 22.dp, vertical = 14.dp), 25.sp, FontWeight.Bold)
        GlassField(query, { query = it }, "Search conversations and messages", Modifier.fillMaxWidth().padding(top = 10.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            folders.forEach { f -> Text(f, Modifier.springClick { folder = f }.glass(RoundedCornerShape(18.dp), if (folder == f) Color(0xFF40C4FF) else null).padding(horizontal = 13.dp, vertical = 8.dp), 12.sp, FontWeight.Medium) }
            if (!showArchived) Text("Archived", Modifier.springClick { showArchived = true }.glass(RoundedCornerShape(18.dp)).padding(horizontal = 13.dp, vertical = 8.dp), 12.sp)
        }
        if (threads.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) { Text(if (showArchived) "No archived chats" else "No matching conversations", alpha = .6f) }
        LazyColumn(Modifier.weight(1f).nestedScroll(conn), st, contentPadding = PaddingValues(bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(threads, key = { _, t -> t.k }) { i, t ->
                val name = Contacts.name(ctx, t.addr) ?: t.addr; val isArch = t.k in arch
                Column(Modifier.fillMaxWidth().animateItemPlacement(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)).jelly(jelly, i, st)
                    .springClickLong({ Overlay.sheet = Sheet(name, buildList {
                        if (!isArch) add(Act(if (t.k in pins) "Unpin" else "Pin to top") { Store.togglePin(ctx, t.addr) })
                        add(Act(if (isArch) "Unarchive" else "Archive") { Store.toggleArchive(ctx, t.addr) })
                        add(Act(if (Store.isMuted(ctx, t.addr)) "Unmute conversation" else "Mute conversation") { Store.toggleMute(ctx, t.addr) })
                        add(Act(if (Store.isUnread(ctx, t.addr)) "Mark as read" else "Mark as unread") { Store.toggleUnread(ctx, t.addr) })
                        add(Act("Move to folder") { Overlay.sheet = Sheet("Move to folder", Store.folderNames(ctx).map { f -> Act(f) { Store.setFolder(ctx, t.addr, f) } }) })
                        add(Act("Clear chat") { Store.clearChat(ctx, t.addr) })
                        add(Act("Delete chat", true) { Store.deleteChat(ctx, t.addr) })
                    }) }) { Store.setUnread(ctx, t.addr, false); onOpen(t.addr) }
                    .glass(RoundedCornerShape(22.dp)).padding(15.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text((if (t.k in pins) "📌 " else "") + (if (Store.isUnread(ctx, t.addr)) "● " else "") + (if (Store.isMuted(ctx, t.addr)) "🔕 " else "") + name, Modifier.weight(1f), 16.sp, FontWeight.SemiBold, maxLines = 1)
                        t.last?.let { Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it.date)), size = 11.sp, alpha = .6f) }
                    }
                    Text(t.last?.body ?: "No messages", size = 13.sp, alpha = .7f, maxLines = 1)
                    Text(Store.folder(ctx, t.addr), size = 10.sp, alpha = .45f)
                }
            }
        }
    }
}

@Composable
fun Chat(initial: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var to by remember { mutableStateOf(initial) }
    SideEffect { ActiveChat.address = if (initial.isNotBlank()) to else "" }
    DisposableEffect(Unit) { onDispose { ActiveChat.address = "" } }
    var picked by remember { mutableStateOf(initial.isNotEmpty()) }
    var ch by remember { mutableIntStateOf(if (initial.startsWith("@")) 1 else 0) }
    var text by remember { mutableStateOf(if (initial.isNotEmpty()) Store.draft(ctx, initial) else "") }
    val selectedIds = remember { mutableStateListOf<Long>() }
    var searchMessages by remember { mutableStateOf(false) }
    var messageQuery by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<Msg?>(null) }
    var attachMenu by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var voiceFile by remember { mutableStateOf<File?>(null) }
    val st = rememberLazyListState()
    val (jelly, conn) = rememberJelly()
    val msgs = remember(Store.tick, to, messageQuery) {
        if (to.isEmpty()) emptyList() else Store.all(ctx).filter { key(it.address) == key(to) && (messageQuery.isBlank() || it.body.contains(messageQuery, true)) }.sortedByDescending { it.date }
    }
    val sugg = remember(to, picked, ch, Store.tick) { if (!picked && ch == 0) Contacts.search(ctx, to.trim()) else emptyList() }
    val showRow = !picked && (if (ch == 1) to.isNotBlank() else to.count { it.isDigit() } >= 3)
    val pinned = remember(Store.tick, to) { key(to) in Store.pinned(ctx) }
    val archived = remember(Store.tick, to) { key(to) in Store.archived(ctx) }
    val toNow by rememberUpdatedState(to)
    val backNow by rememberUpdatedState(onBack)
    val imageVideoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) sendPickedMedia(ctx, uri, to, ch)
    }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }; sendPickedMedia(ctx, uri, to, ch) }
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) sendPickedMedia(ctx, uri, to, ch)
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceRecording(ctx) { r, f -> recorder = r; voiceFile = f; recording = true }
    }
    DisposableEffect(recorder, voiceFile) {
        val activeRecorder = recorder
        val activeFile = voiceFile
        onDispose { runCatching { activeRecorder?.stop() }; runCatching { activeRecorder?.release() }; activeFile?.delete() }
    }

    LaunchedEffect(picked, ch, pinned, archived, Store.tick) {
        Overlay.fabBottom = 74.dp; Overlay.menu = false
        Overlay.items = if (!picked) listOf(FabItem("⇄", if (ch == 0) "Use Online (username)" else "Use SMS (no internet)") { ch = 1 - ch })
        else listOf(
            FabItem("📌", if (pinned) "Unpin" else "Pin") { Store.togglePin(ctx, toNow) },
            FabItem("🗄", if (archived) "Unarchive" else "Archive") { Store.toggleArchive(ctx, toNow); if (!archived) backNow() },
            FabItem("🔕", if (Store.isMuted(ctx, toNow)) "Unmute" else "Mute") { Store.toggleMute(ctx, toNow) },
            FabItem("◷", "Disappearing messages") { Overlay.sheet = Sheet("Disappearing messages", listOf(Act("Off") { Store.setDisappearing(ctx, toNow, 0) }, Act("24 hours") { Store.setDisappearing(ctx, toNow, 86400) }, Act("7 days") { Store.setDisappearing(ctx, toNow, 604800) }, Act("90 days") { Store.setDisappearing(ctx, toNow, 7776000) })) },
            FabItem("🔔", "Notification sound") { Overlay.sheet = Sheet("Notification sound", listOf("default", "chime", "bell", "silent").map { sound -> Act(sound) { Store.setNotificationSound(ctx, toNow, sound) } }) },
            FabItem("🎨", "Chat wallpaper") { Overlay.sheet = Sheet("Chat wallpaper", listOf(Act("Use app wallpaper") { Store.setChatWallpaper(ctx, toNow, "") }, *Presets.keys.map { preset -> Act(preset) { Store.setChatWallpaper(ctx, toNow, preset) } }.toTypedArray())) },
            FabItem("🚫", if (Store.isBlocked(ctx, toNow)) "Unblock user" else "Block user") { Store.toggleBlock(ctx, toNow); if (!Store.isBlocked(ctx, toNow)) backNow() },
            FabItem("⚑", "Report user") { Store.reportUser(ctx, toNow) },
            FabItem("🧹", "Clear chat") { Overlay.sheet = Sheet("Remove all messages in this chat?", listOf(Act("Clear chat", true) { Store.clearChat(ctx, toNow) })) },
            FabItem("🗑", "Delete chat") { Overlay.sheet = Sheet("Delete this chat?", listOf(Act("Delete chat", true) { Store.deleteChat(ctx, toNow); backNow() })) })
    }

    LaunchedEffect(text, to) { if (to.isNotBlank()) Store.saveDraft(ctx, to, text) }

    fun doSend() {
        if (text.isBlank() || to.isBlank()) return
        if (ch == 1 && !to.startsWith("@")) to = "@" + Online.norm(to)
        picked = true
        val typed = text.trim()
        // Quote only the selected message's visible text. If it was itself a reply,
        // strip its older quote so reply chains never repeat the previous message.
        val outgoing = if (replyTo != null && to.startsWith("@")) {
            val selectedText = replyDisplayText(replyTo!!.body)
            val sender = if (replyTo!!.sent) "You" else "@${Online.norm(to)}"
            "↪ $sender: $selectedText\n$typed"
        } else typed
        text = ""; Store.saveDraft(ctx, to, ""); replyTo = null
        if (to.startsWith("@")) Store.sendOnline(ctx, to, outgoing) else Store.send(ctx, to.trim(), typed)
        scope.launch { st.animateScrollToItem(0) }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp)) {
        Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).glassButton(CircleShape, onClick = onBack), Alignment.Center) { Text("‹", size = 28.sp) }
            if (!picked) GlassField(to, { to = it }, if (ch == 1) "Username" else "To: name or number", Modifier.weight(1f).padding(start = 8.dp))
            else Text((if (pinned) "📌 " else "") + (Contacts.name(ctx, to) ?: to), Modifier.weight(1f).padding(start = 10.dp), 18.sp, FontWeight.SemiBold, maxLines = 1)
        }
        AnimatedVisibility(showRow || sugg.isNotEmpty(), enter = expandVertically(spring(Spring.DampingRatioLowBouncy)) + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp).glass(RoundedCornerShape(22.dp)).padding(6.dp)) {
                sugg.forEach { c -> Column(Modifier.fillMaxWidth().springClick { to = c.number; picked = true }.padding(12.dp)) { Text(c.name, size = 16.sp, weight = FontWeight.SemiBold); Text(c.number, size = 13.sp, alpha = .6f) } }
                if (showRow) Text(if (ch == 1) "Chat with @${Online.norm(to)}" else "Send to ${to.trim()}", Modifier.fillMaxWidth().springClick { if (ch == 1) to = "@" + Online.norm(to); picked = true }.padding(12.dp), 15.sp, FontWeight.Medium)
            }
        }
        LazyColumn(Modifier.weight(1f).nestedScroll(conn).padding(vertical = 8.dp), st, reverseLayout = true, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(msgs, key = { _, m -> m.id }) { i, m ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (selectedIds.isNotEmpty()) Text(if (m.id in selectedIds) "☑" else "□", Modifier.padding(8.dp).springClick { if (m.id in selectedIds) selectedIds.remove(m.id) else selectedIds.add(m.id) }, 20.sp)
                Bubble(m, m.id > System.currentTimeMillis() - 5000, Modifier.weight(1f).animateItemPlacement(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)).jelly(jelly, i, st).swipeToReply { if (selectedIds.isEmpty()) replyTo = m else if (m.id in selectedIds) selectedIds.remove(m.id) else selectedIds.add(m.id) }, onTap = { if (selectedIds.isNotEmpty()) { if (m.id in selectedIds) selectedIds.remove(m.id) else selectedIds.add(m.id) } }) {
                    val online = m.ch == 1 || m.address.startsWith("@")
                    Overlay.sheet = Sheet("Message", buildList {
                        add(Act("Reply") { replyTo = m })
                        add(Act("Select message") { selectedIds.add(m.id) })
                        add(Act("Copy") { ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("message", m.body)) })
                        if (online) { add(Act("Delete for me") { Store.deleteMsg(ctx, m.id) }); add(Act("Delete for everyone", true) { Store.deleteForEveryone(ctx, m) }) }
                        else add(Act("Delete", true) { Store.deleteMsg(ctx, m.id) })
                    })
                }
                }
            }
        }
        AnimatedVisibility(selectedIds.isNotEmpty(), enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).glass(RoundedCornerShape(16.dp)).padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Text("Copy", Modifier.springClick { val chosen = msgs.filter { it.id in selectedIds }.joinToString("\n") { it.body }; ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("messages", chosen)); selectedIds.clear() }.padding(8.dp))
                Text("Delete", Modifier.springClick { selectedIds.toList().forEach { Store.deleteMsg(ctx, it) }; selectedIds.clear() }.padding(8.dp))
                Text("Cancel", Modifier.springClick { selectedIds.clear() }.padding(8.dp))
            }
        }
        AnimatedVisibility(replyTo != null, enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) + fadeIn(tween(120)), exit = shrinkVertically(tween(130)) + fadeOut(tween(90))) {
            replyTo?.let { quoted ->
                Row(Modifier.fillMaxWidth().padding(bottom = 7.dp).glass(RoundedCornerShape(15.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(3.dp).height(36.dp).clip(CircleShape).background(Color(0xFF40C4FF)))
                    Column(Modifier.weight(1f).padding(start = 9.dp)) {
                        Text(if (quoted.sent) "You" else (Contacts.name(ctx, to) ?: to), size = 12.sp, weight = FontWeight.Bold, alpha = .95f)
                        Text(replyDisplayText(quoted.body), size = 13.sp, alpha = .72f, maxLines = 1)
                    }
                    Text("×", Modifier.springClick { replyTo = null }.padding(horizontal = 8.dp), size = 22.sp)
                }
            }
        }
        AnimatedVisibility(attachMenu && ch == 1, enter = expandVertically(spring(Spring.DampingRatioNoBouncy)) + fadeIn(), exit = shrinkVertically(tween(130)) + fadeOut(tween(100))) {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).glass(RoundedCornerShape(20.dp)).padding(8.dp)) {
                // WhatsApp-like attachment order: Document, Gallery, Audio.
                AttachmentOption("📄", "Document") { attachMenu = false; documentPicker.launch(arrayOf("*/*")) }
                AttachmentOption("🖼", "Gallery · Photos and videos") { attachMenu = false; imageVideoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
                AttachmentOption("🎵", "Audio") { attachMenu = false; audioPicker.launch("audio/*") }
            }
        }
        if (Store.isBlocked(ctx, to)) Text("This user is blocked. Unblock them from chat options to send messages.", Modifier.fillMaxWidth().padding(8.dp), 12.sp, alpha = .7f)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            if (ch == 1) Box(Modifier.size(44.dp).glassButton(CircleShape, if (attachMenu) Color(0xFF40C4FF) else null) { attachMenu = !attachMenu }, Alignment.Center) { Text("＋", size = 25.sp) }
            GlassField(text, { text = it }, "Message", Modifier.weight(1f))
            if (text.isNotBlank()) {
                Box(Modifier.size(48.dp).glassButton(CircleShape, Color(0xFF40C4FF)) { doSend() }, Alignment.Center) { Text("↑", size = 22.sp, weight = FontWeight.Bold) }
            } else if (ch == 1) {
                Box(Modifier.size(48.dp).glassButton(CircleShape, if (recording) Color(0xFFFF5252) else Color(0xFF40C4FF)) {
                    if (!recording) micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    else {
                        runCatching { recorder?.stop() }; runCatching { recorder?.release() }; recorder = null; recording = false
                        voiceFile?.let { f -> Store.sendOnlineMedia(ctx, to, f.readBytes(), "Voice message.m4a", "audio/mp4"); f.delete() }; voiceFile = null
                    }
                }, Alignment.Center) { Text(if (recording) "■" else "🎙", size = 21.sp) }
            }
        }
        if (recording) Text("Recording voice message · tap stop to send", Modifier.fillMaxWidth().padding(top = 5.dp), 11.sp, alpha = .7f)
        if (ch == 0) Text("Attachments and voice messages require an Online chat", Modifier.fillMaxWidth().padding(top = 4.dp), 10.sp, alpha = .5f)
    }
}

@Composable
fun AttachmentOption(icon: String, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().springClick(onClick).padding(horizontal = 10.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).glass(CircleShape), Alignment.Center) { Text(icon, size = 18.sp) }
        Text(label, Modifier.padding(start = 12.dp), 14.sp, FontWeight.Medium)
    }
}

private fun sendPickedMedia(ctx: android.content.Context, uri: Uri, to: String, channel: Int) {
    if (channel != 1 || to.isBlank()) return
    runCatching {
        val name = ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "Attachment"
        val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Can't read this file")
        Store.sendOnlineMedia(ctx, to, bytes, name, mime)
    }.onFailure { android.widget.Toast.makeText(ctx, "Couldn't read attachment: ${it.message}", android.widget.Toast.LENGTH_LONG).show() }
}

@Suppress("DEPRECATION")
private fun startVoiceRecording(ctx: android.content.Context, onStarted: (MediaRecorder, File) -> Unit) {
    runCatching {
        val file = File(ctx.cacheDir, "voice-${System.currentTimeMillis()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC); r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC); r.setAudioEncodingBitRate(96000); r.setAudioSamplingRate(44100)
        r.setOutputFile(file.absolutePath); r.prepare(); r.start(); onStarted(r, file)
    }.onFailure { android.widget.Toast.makeText(ctx, "Couldn't start recording: ${it.message}", android.widget.Toast.LENGTH_LONG).show() }
}

fun Modifier.swipeToReply(onReply: () -> Unit): Modifier = composed {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val cb by rememberUpdatedState(onReply)
    graphicsLayer { translationX = offset.value }
        .pointerInput(Unit) {
            detectHorizontalDragGestures(
                onHorizontalDrag = { _, amount -> scope.launch { offset.snapTo((offset.value + amount).coerceIn(0f, 92.dp.toPx())) } },
                onDragEnd = { val trigger = offset.value > 58.dp.toPx(); scope.launch { offset.animateTo(0f, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) }; if (trigger) cb() },
                onDragCancel = { scope.launch { offset.animateTo(0f, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) } }
            )
        }
}

/** Text shown when quoting a message. A reply quotes its own text, not its ancestor quote. */
private fun replyDisplayText(body: String): String {
    if (body.startsWith("CHATTER_MEDIA:")) {
        return runCatching { JSONObject(body.removePrefix("CHATTER_MEDIA:")).optString("name", "Attachment") }
            .getOrDefault("Attachment")
    }
    val visible = if (body.startsWith("↪ ") && body.contains("\n")) body.substringAfter("\n") else body
    return visible.trim().ifEmpty { "Message" }
}

@Composable
fun Bubble(m: Msg, fresh: Boolean, modifier: Modifier, onTap: () -> Unit = {}, onLong: () -> Unit) {
    val ctx = LocalContext.current
    val sc = remember { Animatable(if (fresh) .4f else 1f) }
    LaunchedEffect(Unit) { if (fresh) sc.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) }
    Column(modifier.fillMaxWidth().graphicsLayer {
        scaleX = sc.value; scaleY = sc.value; alpha = sc.value.coerceIn(0f, 1f)
        transformOrigin = TransformOrigin(if (m.sent) 1f else 0f, 1f)
    }, horizontalAlignment = if (m.sent) Alignment.End else Alignment.Start) {
        val media = remember(m.body) { if (m.body.startsWith("CHATTER_MEDIA:")) runCatching { JSONObject(m.body.removePrefix("CHATTER_MEDIA:")) }.getOrNull() else null }
        if (media != null) {
            val label = media.optString("name", "Attachment")
            val kind = media.optString("kind", "file")
            Row(Modifier.widthIn(max = 290.dp).springClickLong(onLong) {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(media.optString("url")))) }
            }.glass(RoundedCornerShape(20.dp), if (m.sent) Color(0xFF40C4FF) else null).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(when (kind) { "image" -> "🖼"; "video" -> "▶"; "audio" -> "♫"; else -> "📄" }, size = 25.sp)
                Column(Modifier.weight(1f).padding(start = 10.dp)) { Text(label, size = 14.sp, weight = FontWeight.SemiBold, maxLines = 1); Text(kind.uppercase() + " · Tap to open", size = 10.sp, alpha = .65f) }
            }
        } else {
            val isReply = m.body.startsWith("↪ ") && m.body.contains("\n")
            Column(Modifier.widthIn(max = 290.dp).springClickLong(onLong, onTap)
                .glass(RoundedCornerShape(21.dp), if (m.sent) Color(0xFF40C4FF) else null).padding(horizontal = 14.dp, vertical = 9.dp)) {
                if (isReply) {
                    val quote = m.body.substringBefore("\n").removePrefix("↪ ")
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(3.dp).height(30.dp).clip(CircleShape).background(if (m.sent) Color.White.copy(.9f) else Color(0xFF40C4FF)))
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(quote.substringBefore(": ").take(40), size = 11.sp, weight = FontWeight.Bold)
                            Text(quote.substringAfter(": ", quote).take(85), size = 12.sp, alpha = .72f, maxLines = 1)
                        }
                    }
                    Text(m.body.substringAfter("\n"), size = 15.sp)
                } else Text(m.body, size = 16.sp)
            }
        }
        if (m.sent) Text((if (m.ch == 1) "Online · " else "") +
            when (m.status) { 0 -> "Sending…"; 1 -> "Sent"; 2 -> "Failed"; else -> "Delivered" },
            Modifier.padding(top = 2.dp, end = 6.dp), 11.sp, alpha = .55f)
    }
}

// ---------- settings ----------
@Composable
fun SettingsPanel(onClose: () -> Unit, onSignOut: () -> Unit) {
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
    Box(Modifier.fillMaxSize().imePadding().pointerInput(Unit) { detectTapGestures { onClose() } }, Alignment.Center) {
        Column(Modifier.statusBarsPadding().padding(24.dp).glass(RoundedCornerShape(30.dp))
            .pointerInput(Unit) { detectTapGestures { } }.padding(22.dp).verticalScroll(rememberScrollState())) {
            Text("Appearance", size = 22.sp, weight = FontWeight.Bold)
            Text("Theme", Modifier.padding(top = 8.dp), 13.sp, alpha = .7f)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) { listOf("system", "light", "dark").forEach { mode -> Text(mode.replaceFirstChar { it.uppercase() }, Modifier.weight(1f).springClick { Prefs.setTheme(ctx, mode) }.glass(RoundedCornerShape(14.dp), if (Prefs.theme == mode) Color(0xFF40C4FF) else null).padding(10.dp), 12.sp) } }
            Text("Wallpaper", Modifier.padding(top = 18.dp), 22.sp, FontWeight.Bold)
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
            Text("Profile QR sharing", Modifier.padding(top = 22.dp), 18.sp, FontWeight.Bold)
            val profilePayload = "chatter://profile/@${Online.user(ctx)}"
            val qrBitmap = remember(profilePayload) { runCatching { val matrix = QRCodeWriter().encode(profilePayload, BarcodeFormat.QR_CODE, 420, 420); Bitmap.createBitmap(420, 420, Bitmap.Config.ARGB_8888).also { b -> for (x in 0 until 420) for (y in 0 until 420) b.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE) } }.getOrNull() }
            qrBitmap?.let { Image(it.asImageBitmap(), null, Modifier.size(150.dp).align(Alignment.CenterHorizontally).padding(8.dp)) }
            Text("Share profile", Modifier.fillMaxWidth().springClick { val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, profilePayload); ctx.startActivity(Intent.createChooser(send, "Share Chatter profile")) }.glass(RoundedCornerShape(15.dp)).padding(12.dp), 14.sp, FontWeight.SemiBold)
            Text("Online account", Modifier.padding(top = 22.dp), 18.sp, FontWeight.Bold)
            Text("Signed in as @${Online.user(ctx)}", Modifier.padding(top = 4.dp, bottom = 8.dp), 13.sp, alpha = .7f)
            var srv by remember { mutableStateOf(Online.get(ctx, "server").ifEmpty { Online.DEFAULT_SERVER }) }
            GlassField(srv, { srv = it; Online.set(ctx, "server", it.trim()) }, "Server address (https://…)", Modifier.fillMaxWidth())
            Text("Log out", Modifier.fillMaxWidth().padding(top = 14.dp).springClick(onSignOut)
                .glass(RoundedCornerShape(16.dp)).padding(14.dp), 14.sp, FontWeight.SemiBold)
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
