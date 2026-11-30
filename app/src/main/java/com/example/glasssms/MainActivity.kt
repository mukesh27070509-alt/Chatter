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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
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
@Composable fun ink() = if (LocalDark.current) Color.White else Color(0xFF0F172A)

val Presets = linkedMapOf(
    "Aurora" to listOf(0xFF7C4DFFL, 0xFF00E5FFL, 0xFFFF4081L),
    "Sunset" to listOf(0xFFFF6D00L, 0xFFFF4081L, 0xFFFFC400L),
    "Ocean" to listOf(0xFF2979FFL, 0xFF00E5FFL, 0xFF1DE9B6L),
    "Mint" to listOf(0xFF00C853L, 0xFF64FFDAL, 0xFFB2FF59L)
)

/** Shared slow clock that drives the fluid drift of every glass surface's light. */
@Composable
fun rememberFlow(): State<Float> =
    rememberInfiniteTransition(label = "flow").animateFloat(0f, 1f,
        infiniteRepeatable(tween(7000, easing = LinearEasing), RepeatMode.Restart), label = "flowT")

/**
 * Liquid-glass surface.
 *  - translucency: body tint + soft forward-scattering haze (light diffusing inside the glass)
 *  - reflection: a bright specular streak on the top-left and a faint environment reflection at the bottom
 *  - optics: lens-like bevelled edge (bright inner rim where light bends in, dark outer rim, caustic glow)
 *  - fluid: the highlight drifts slowly like light moving through liquid
 */
fun Modifier.glass(shape: Shape, tint: Color? = null): Modifier = composed {
    val d = LocalDark.current
    val t = tint ?: Color.White
    val flow = rememberFlow()
    clip(shape)
        .background(Brush.verticalGradient(listOf(t.copy(if (d) .24f else .58f), t.copy(if (d) .07f else .28f))))
        .drawWithContent {
            val w = size.width; val h = size.height; val m = size.minDimension
            val ph = flow.value * 6.2831853f
            val dx = kotlin.math.sin(ph) * .06f; val dy = kotlin.math.cos(ph) * .04f
            // scattering: wide, soft haze blobs that bleed light through the glass
            drawRect(Brush.radialGradient(listOf(Color.White.copy(if (d) .13f else .30f), Color.Transparent),
                center = Offset(w * (.28f + dx), h * (.30f + dy)), radius = maxOf(w, h) * .65f))
            drawRect(Brush.radialGradient(listOf(t.copy(if (d) .10f else .16f), Color.Transparent),
                center = Offset(w * (.80f - dx), h * (.85f - dy)), radius = maxOf(w, h) * .55f))
            drawContent()
            // reflection: specular streak across the upper half + soft floor reflection
            val sh = Path().apply {
                moveTo(0f, 0f); lineTo(w * (.62f + dx), 0f); lineTo(w * (.30f + dx), h * .52f); lineTo(0f, h * .52f); close()
            }
            drawPath(sh, Brush.linearGradient(listOf(Color.White.copy(if (d) .20f else .38f), Color.Transparent),
                start = Offset(0f, 0f), end = Offset(w * .5f, h * .6f)))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(if (d) .07f else .14f)),
                startY = h * .72f, endY = h))
            // optics: bevelled lens edge. Light refracts in at the rim, so the rim is bright with a dark inner shadow.
            val edge = (m * .10f).coerceIn(3f, 12f)
            drawOutline(shape.createOutline(size, layoutDirection, this),
                Brush.linearGradient(listOf(Color.White.copy(.95f), Color.White.copy(.10f), Color.White.copy(.45f), Color.White.copy(.08f)),
                    start = Offset.Zero, end = Offset(w, h)), style = Stroke(edge * .45f))
            drawOutline(shape.createOutline(size, layoutDirection, this),
                Brush.linearGradient(listOf(Color.Transparent, Color.Black.copy(if (d) .30f else .12f), Color.Transparent),
                    start = Offset(w, 0f), end = Offset(0f, h)), style = Stroke(edge * 1.6f))
        }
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
                            float rim = smoothstep(0.55, 1.0, t);
                            q = lens[i].xy + d * (1.0 - s * (1.0 - t * t) - s * 0.6 * rim * rim);
                            ca = d / max(dist, 0.001) * s * 8.0 * rim * rim;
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
    val p = animateFloatAsState(if (pressed) 1f else 0f, spring(Spring.DampingRatioLowBouncy, 260f), label = "gp")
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
        .graphicsLayer { val v = p.value; scaleX = 1f - .08f * v + .03f * v; scaleY = 1f - .12f * v }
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

/** Text the way people type a sentence: first letter capital, everything after it lower-case. */
fun sentenceCase(t: String) = if (t.isEmpty()) t else t.substring(0, 1).uppercase() + t.substring(1).lowercase()

@Composable
fun GlassField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier, sentence: Boolean = false) {
    Box(modifier.glass(RoundedCornerShape(26.dp)).padding(horizontal = 18.dp, vertical = 13.dp)) {
        if (value.isEmpty()) Text(hint, alpha = .5f)
        BasicTextField(value, { onChange(if (sentence) sentenceCase(it) else it) },
            textStyle = TextStyle(color = ink(), fontSize = 16.sp),
            keyboardOptions = KeyboardOptions(capitalization = if (sentence) KeyboardCapitalization.Sentences else KeyboardCapitalization.None),
            cursorBrush = SolidColor(ink()), modifier = Modifier.fillMaxWidth())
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
                    AnimatedContent(open, label = "nav", transitionSpec = {
                        val fwd = targetState != null
                        val sp = spring<IntOffset>(Spring.DampingRatioLowBouncy, Spring.StiffnessMedium)
                        (slideInHorizontally(sp) { if (fwd) it else -it / 3 } + fadeIn()) togetherWith
                            (slideOutHorizontally(sp) { if (fwd) -it / 3 else it } + fadeOut())
                    }) { o -> if (o == null) Threads({ open = it }, { showSettings = true }) else Chat(o) { open = null } }
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(dim)))
            if (Overlay.menu) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { Overlay.menu = false } })
            FabMenu(hidden = showSettings || Overlay.sheet != null)
            SheetHost(Overlay.sheet) { Overlay.sheet = null }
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
    var showArchived by remember { mutableStateOf(false) }
    val pins = remember(Store.tick) { Store.pinned(ctx) }
    val arch = remember(Store.tick) { Store.archived(ctx) }
    val allThreads = remember(Store.tick) {
        val all = Store.all(ctx)
        val byKey = all.groupBy { key(it.address) }
        (Store.chats(ctx) + all.map { it.address }).distinctBy { key(it) }.map { a ->
            val last = byKey[key(a)]?.maxByOrNull { it.date }
            Thr(key(a), last?.address ?: a, last)
        }
    }
    val archivedCount = allThreads.count { it.k in arch }
    val threads = allThreads.filter { (it.k in arch) == showArchived }
        .sortedWith(compareByDescending<Thr> { it.k in pins }.thenByDescending { it.last?.date ?: 0L })
    val openNow by rememberUpdatedState(onOpen)
    val settingsNow by rememberUpdatedState(onSettings)
    BackHandler(showArchived) { showArchived = false }
    LaunchedEffect(showArchived, archivedCount) {
        Overlay.fabBottom = 0.dp; Overlay.menu = false
        Overlay.items = listOf(FabItem("✎", "New chat") { openNow("") },
            if (!showArchived) FabItem("🗄", "Archived ($archivedCount)") { showArchived = true }
            else FabItem("‹", "All chats") { showArchived = false },
            FabItem("⚙", "Settings") { settingsNow() })
    }
    val st = rememberLazyListState()
    val (jelly, conn) = rememberJelly()
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
        Text(if (showArchived) "Archived" else "Messages",
            Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(horizontal = 22.dp, vertical = 16.dp), 26.sp, FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        if (threads.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text(if (showArchived) "No archived chats" else "No messages yet\nTap + to start", alpha = .6f)
        }
        LazyColumn(Modifier.nestedScroll(conn), st, contentPadding = PaddingValues(bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(threads, key = { _, t -> t.k }) { i, t ->
                val name = Contacts.name(ctx, t.addr) ?: t.addr
                val isArch = t.k in arch
                Column(Modifier.fillMaxWidth()
                    .animateItemPlacement(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow))
                    .jelly(jelly, i, st)
                    .springClickLong({
                        Overlay.sheet = Sheet(name, buildList {
                            if (!isArch) add(Act(if (t.k in pins) "Unpin" else "Pin to top") { Store.togglePin(ctx, t.addr) })
                            add(Act(if (isArch) "Unarchive" else "Archive") { Store.toggleArchive(ctx, t.addr) })
                            add(Act("Clear chat") { Store.clearChat(ctx, t.addr) })
                            add(Act("Delete chat", true) { Store.deleteChat(ctx, t.addr) })
                        })
                    }) { onOpen(t.addr) }
                    .glass(RoundedCornerShape(22.dp)).padding(16.dp)) {
                    Row {
                        Text((if (t.k in pins) "📌 " else "") + name, Modifier.weight(1f), 17.sp, FontWeight.SemiBold, maxLines = 1)
                        if (t.last != null) Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t.last.date)), size = 12.sp, alpha = .6f)
                    }
                    Text(t.last?.body ?: "No messages", size = 14.sp, alpha = .7f, maxLines = 1)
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
    var picked by remember { mutableStateOf(initial.isNotEmpty()) }
    var ch by remember { mutableIntStateOf(if (initial.startsWith("@")) 1 else 0) } // 0 SMS, 1 Online (while choosing recipient)
    var text by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<Msg?>(null) }
    val openedAt = remember { System.currentTimeMillis() }
    val st = rememberLazyListState()
    val (jelly, conn) = rememberJelly()
    val msgs = remember(Store.tick, to) {
        if (to.isEmpty()) emptyList() else Store.all(ctx).filter { key(it.address) == key(to) }.sortedByDescending { it.date }
    }
    val sugg = remember(to, picked, ch, Store.tick) { if (!picked && ch == 0) Contacts.search(ctx, to.trim()) else emptyList() }
    val showRow = !picked && (if (ch == 1) to.isNotBlank() else to.count { it.isDigit() } >= 3)
    val pinned = remember(Store.tick, to) { key(to) in Store.pinned(ctx) }
    val archived = remember(Store.tick, to) { key(to) in Store.archived(ctx) }
    val toNow by rememberUpdatedState(to)
    val backNow by rememberUpdatedState(onBack)

    LaunchedEffect(picked, ch, pinned, archived) {
        Overlay.fabBottom = 74.dp; Overlay.menu = false
        Overlay.items = if (!picked) listOf(
            FabItem("⇄", if (ch == 0) "Use Online (username)" else "Use SMS (no internet)") { ch = 1 - ch })
        else listOf(
            FabItem("📌", if (pinned) "Unpin" else "Pin") { Store.togglePin(ctx, toNow) },
            FabItem("🗄", if (archived) "Unarchive" else "Archive") { Store.toggleArchive(ctx, toNow); if (!archived) backNow() },
            FabItem("🧹", "Clear chat") {
                Overlay.sheet = Sheet("Remove all messages in this chat?", listOf(Act("Clear chat", true) { Store.clearChat(ctx, toNow) }))
            },
            FabItem("🗑", "Delete chat") {
                Overlay.sheet = Sheet("Delete this chat?", listOf(Act("Delete chat", true) { Store.deleteChat(ctx, toNow); backNow() }))
            })
    }

    fun doSend() {
        if (text.isBlank() || to.isBlank()) return
        if (ch == 1 && !to.startsWith("@")) to = "@" + Online.norm(to)
        picked = true
        val body = text.trim(); text = ""
        val rp = replyTo; replyTo = null
        if (to.startsWith("@")) Store.sendOnline(ctx, to, body, rp) else Store.send(ctx, to.trim(), body, rp)
        scope.launch { st.animateScrollToItem(0) }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp)) {
        Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).glassButton(CircleShape, onClick = onBack), Alignment.Center) { Text("‹", size = 28.sp) }
            if (!picked) GlassField(to, { to = it }, if (ch == 1) "Username" else "To: name or number", Modifier.weight(1f).padding(start = 8.dp))
            else Text((if (pinned) "📌 " else "") + (Contacts.name(ctx, to) ?: to), Modifier.weight(1f).padding(start = 10.dp), 18.sp, FontWeight.SemiBold, maxLines = 1)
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
                    .jelly(jelly, i, st), onReply = { replyTo = m }) {
                    val online = m.ch == 1 || m.address.startsWith("@")
                    Overlay.sheet = Sheet("Message", buildList {
                        add(Act("Reply") { replyTo = m })
                        add(Act("Copy") { ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("message", m.body)) })
                        if (online) {
                            add(Act("Delete for me") { Store.deleteMsg(ctx, m.id) })
                            add(Act("Delete for everyone", true) { Store.deleteForEveryone(ctx, m) })
                        } else add(Act("Delete", true) { Store.deleteMsg(ctx, m.id) })
                    })
                }
            }
        }
        AnimatedVisibility(replyTo != null,
            enter = expandVertically(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically() + fadeOut()) {
            val r = replyTo
            if (r != null) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).glass(RoundedCornerShape(20.dp)).padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(3.dp).height(32.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF40C4FF)))
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(if (r.sent) "Replying to yourself" else "Replying to " + (Contacts.name(ctx, r.address) ?: r.address), size = 12.sp, weight = FontWeight.SemiBold, alpha = .75f, maxLines = 1)
                    Text(r.body, size = 14.sp, alpha = .65f, maxLines = 1)
                }
                Box(Modifier.size(36.dp).springClick { replyTo = null }, Alignment.Center) { Text("✕", size = 16.sp, alpha = .7f) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassField(text, { text = it }, "Message", Modifier.weight(1f), sentence = true)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(50.dp).glassButton(CircleShape, Color(0xFF40C4FF)) { doSend() }, Alignment.Center) {
                Text("↑", size = 22.sp, weight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun Bubble(m: Msg, fresh: Boolean, modifier: Modifier, onReply: () -> Unit, onLong: () -> Unit) {
    val sc = remember { Animatable(if (fresh) .4f else 1f) }
    LaunchedEffect(Unit) { if (fresh) sc.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val swipe = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val reply by rememberUpdatedState(onReply)
    val trigger = 150f
    Box(modifier.fillMaxWidth()) {
        // reply icon that grows out as the bubble is dragged right
        val prog = (swipe.value / trigger).coerceIn(0f, 1f)
        Box(Modifier.align(Alignment.CenterStart).padding(start = 6.dp).size(34.dp)
            .graphicsLayer { alpha = prog; scaleX = .4f + .6f * prog; scaleY = .4f + .6f * prog; translationX = swipe.value * .25f }
            .glass(CircleShape, Color(0xFF40C4FF)), Alignment.Center) { Text("↩", size = 16.sp) }
        Column(Modifier.fillMaxWidth()
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { armed = false },
                    onDragEnd = {
                        if (armed) reply()
                        scope.launch { swipe.animateTo(0f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)) }
                    },
                    onDragCancel = { scope.launch { swipe.animateTo(0f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)) } },
                    onHorizontalDrag = { change, dx ->
                        change.consume()
                        // rubber-band resistance so the drag feels like pulling liquid
                        val next = (swipe.value + dx * (1f - (swipe.value / (trigger * 1.8f)).coerceIn(0f, .85f))).coerceIn(0f, trigger * 1.8f)
                        scope.launch { swipe.snapTo(next) }
                        val now = next >= trigger
                        if (now && !armed) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        armed = now
                    })
            }
            .graphicsLayer {
                translationX = swipe.value
                scaleX = sc.value; scaleY = sc.value; alpha = sc.value.coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(if (m.sent) 1f else 0f, 1f)
            }, horizontalAlignment = if (m.sent) Alignment.End else Alignment.Start) {
            Column(Modifier.widthIn(max = 280.dp).springClickLong(onLong) {}
                .glass(RoundedCornerShape(22.dp), if (m.sent) Color(0xFF40C4FF) else null)
                .padding(horizontal = 16.dp, vertical = 10.dp)) {
                if (m.replyId != 0L || m.replyText.isNotEmpty()) Row(Modifier.padding(bottom = 6.dp).height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(ink().copy(.55f)))
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(if (m.replyMine) "You" else "Them", size = 11.sp, weight = FontWeight.SemiBold, alpha = .7f, maxLines = 1)
                        Text(m.replyText, size = 13.sp, alpha = .65f, maxLines = 2)
                    }
                }
                Text(m.body, size = 16.sp)
            }
            if (m.sent) Text((if (m.ch == 1) "Online · " else "") +
                when (m.status) { 0 -> "Sending…"; 1 -> "Sent"; 2 -> "Failed"; else -> "Delivered" },
                Modifier.padding(top = 2.dp, end = 6.dp), 11.sp, alpha = .55f)
        }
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
    Box(Modifier.fillMaxSize().imePadding().pointerInput(Unit) { detectTapGestures { onClose() } }, Alignment.Center) {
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
