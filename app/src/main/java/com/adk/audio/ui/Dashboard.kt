package com.adk.audio.ui

import android.media.AudioDeviceInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adk.audio.*
import com.adk.audio.R
import com.adk.audio.data.*
import com.adk.audio.platform.*
import com.adk.audio.ui.theme.*

enum class Page(val title: Int, val icon: Glyph) {
    EQ(R.string.eq, Glyph.EQ), SPATIAL(R.string.spatial, Glyph.SPACE), SETTINGS(R.string.settings, Glyph.SETTINGS),
    DEVICES(R.string.profile_tab, Glyph.DEVICES)
}

internal val LocalUpdateBackdrop = staticCompositionLocalOf<(Boolean) -> Unit> { { _ -> } }
internal val LocalUpdateBackdropY = staticCompositionLocalOf { Float.NaN }

@Composable
fun Profile.label() = if (id == BASE) str(R.string.base) else name

@Composable
fun Output.typeName() = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> str(R.string.speaker)
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> str(R.string.earpiece)
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> str(R.string.wired)
    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> str(R.string.usb)
    AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> str(R.string.hdmi)
    AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_HEARING_AID -> str(R.string.bluetooth)
    else -> str(R.string.other, type)
}

@Composable
fun Routes.label(): String = when (evidence) {
    Evidence.EXPECTED -> str(R.string.expected)
    Evidence.PLAYER -> str(R.string.observed)
    Evidence.SELECTED -> str(R.string.output_selected)
    Evidence.UNKNOWN -> str(R.string.route)
}

@Composable
fun phaseText(phase: EffectPhase) = str(when (phase) {
    EffectPhase.OFF -> R.string.off
    EffectPhase.WAITING -> R.string.waiting
    EffectPhase.UNSUPPORTED -> R.string.unsupported
    EffectPhase.NO_CONTROL -> R.string.no_control
    EffectPhase.FAILED -> R.string.failure
    EffectPhase.DISABLED -> R.string.disabled
    EffectPhase.MISMATCH -> R.string.mismatch
    EffectPhase.CONFIRMED -> R.string.confirmed
})

data class Screen(val vm: AudioViewModel, val settings: Settings, val eq: EqualizerState,
    val routes: Routes, val profiles: List<Profile>, val profile: Profile, val graph: EqualizerState, val lights: Lights,
    val enable: (Boolean) -> Unit, val navigate: (Page) -> Unit)

@Composable
fun Dashboard(vm: AudioViewModel, settings: Settings, visible: Boolean, enable: (Boolean) -> Unit) {
    var page by rememberSaveable { mutableStateOf(Page.EQ) }
    var updateBackdrop by remember { mutableStateOf(false) }
    var updateBackdropY by remember { mutableFloatStateOf(Float.NaN) }
    val showUpdateBackdrop = remember { { on: Boolean -> updateBackdrop = on } }
    var deviceParent by rememberSaveable { mutableStateOf(Page.EQ) }
    val runtime = vm.runtime
    if (visible) DeviceRegistrationPrompt(runtime.registrations)
    val eq by runtime.audio.state.collectAsStateWithLifecycle()
    val routes by runtime.audio.routes.collectAsStateWithLifecycle()
    val profiles by runtime.profiles.collectAsStateWithLifecycle()
    val profile by runtime.selected.collectAsStateWithLifecycle()
    val failed by runtime.failed.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(resources, visible) {
        if (visible) runtime.errors.collect { snack.showSnackbar(resources.getString(it)) }
    }
    // Device readback may have fewer bands or hardware rounding. Only edit the source curve.
    val effective = remember(routes.earphoneKey, settings.earphones, profile) {
        routes.tunedProfile(profile, settings.earphones)
    }
    val graph = remember(effective.levels) { GraphicBands.preview(effective.levels) }
    val lights = rememberLights(vm,settings,visible,routes.key)
    val screen = Screen(vm, settings, eq, routes, profiles, profile, graph, lights, enable) { target ->
        if (target == Page.DEVICES) deviceParent = page
        page = if (page == Page.DEVICES && target == Page.EQ) deviceParent else target
    }
    BackHandler(page != Page.EQ) { page = if (page == Page.DEVICES) deviceParent else Page.EQ }
    val night = LocalNight.current
    val colors = MaterialTheme.colorScheme
    val holder = rememberSaveableStateHolder()
    val density = LocalDensity.current
    var bottom by remember { mutableStateOf(100.dp) }
    CompositionLocalProvider(LocalContentColor provides colors.onSurface, LocalUpdateBackdrop provides showUpdateBackdrop,
        LocalUpdateBackdropY provides updateBackdropY) {
        Box(Modifier.fillMaxSize().onSizeChanged { updateBackdropY = it.height * .46f }
            .background(colors.background).drawBehind {
            if (updateBackdrop) {
                val unit = size.minDimension
                val radius = unit * .34f
                val origin = Offset(size.width * .5f, size.height * .46f)
                listOf(Offset(-.070f, -.025f) to Color(0xFFB4E5A2),
                    Offset(.070f, .025f) to Color(0xFFFFBF3F)).forEach { (shift, color) ->
                    val center = origin + shift * unit
                    drawCircle(Brush.radialGradient(
                        0f to color.copy(if (night) .36f else .64f),
                        .55f to color.copy(if (night) .18f else .32f),
                        1f to color.copy(0f), center = center, radius = radius), radius, center)
                }
                return@drawBehind
            }
            if (lights.on && !lights.failed) return@drawBehind
            val m = size.minDimension
            fun halo(x: Float, y: Float, radius: Float, color: Color, opacity: Float) {
                val o = Offset(size.width*x, size.height*y)
                drawCircle(Brush.radialGradient(listOf(color.copy(if (night) opacity else opacity*.52f),
                    color.copy(0f)), o, radius*m), radius*m, o)
            }
            halo(.09f,.24f,.77f,GreenGlow,.21f)
            halo(.94f,.45f,.68f,RedGlow,.15f)
            halo(.73f,.79f,.92f,BlueGlow,.25f)
        }) {
            if (lights.on && !lights.failed && !updateBackdrop) OutputBackdrop(lights.frame)
            Box(Modifier.fillMaxSize().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
                val short = windowHeight() < 500.dp
                AnimatedContent(page, modifier = Modifier.fillMaxSize(),
                    transitionSpec = { (fadeIn(tween(180)) + slideInVertically { it/36 }) togetherWith fadeOut(tween(120)) },
                    label = "page") { target ->
                    holder.SaveableStateProvider(target.name) {
                        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            val wide = maxWidth >= 720.dp
                            val pad = if (maxWidth < 380.dp) 16.dp else 22.dp
                            val scroll = rememberScrollState()
                            Column(Modifier.widthIn(max = if (wide) 1024.dp else 580.dp).fillMaxSize()
                                // Keep the viewport edge to edge under the floating bar. Only
                                // the content tail needs clearance for the last control.
                                .then(if (target == Page.SETTINGS && updateBackdrop) Modifier else Modifier.verticalScroll(scroll))
                                .padding(horizontal = pad)
                                .padding(top = if (short) 6.dp else 15.dp, bottom = bottom + 12.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                if (failed) Text(str(R.string.storage_error), color = colors.error)
                                if (!short || target != Page.EQ) Header(target, screen)
                                when (target) {
                                    Page.SPATIAL -> SpatialPage(screen, wide)
                                    Page.EQ -> EqualizerPage(screen, wide && this@BoxWithConstraints.maxWidth >= 960.dp, effective)
                                    Page.DEVICES -> DevicesPage(screen, wide)
                                    Page.SETTINGS -> SettingsPage(screen, wide)
                                }
                            }
                        }
                    }
                }
                Box(Modifier.align(Alignment.BottomCenter)
                    .onSizeChanged { bottom = with(density) { it.height.toDp() } }
                    .navigationBarsPadding().padding(top = if (short) 6.dp else 14.dp),
                    contentAlignment = Alignment.Center) {
                    BottomBar(if (page == Page.DEVICES) deviceParent else page) { page = it }
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
        }
    }
}

@Composable
fun TwoColumns(wide: Boolean, first: @Composable ColumnScope.() -> Unit,
    second: @Composable ColumnScope.() -> Unit) {
    val spacing = Arrangement.spacedBy(16.dp)
    if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = spacing) {
        Column(Modifier.weight(1f), verticalArrangement = spacing, content = first)
        Column(Modifier.weight(1f), verticalArrangement = spacing, content = second)
    } else Column(Modifier.fillMaxWidth(), verticalArrangement = spacing) { first(); second() }
}

@Composable
private fun Header(page: Page, screen: Screen) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (page == Page.EQ) {
            Image(painterResource(R.drawable.adk_mark), str(R.string.app_name), Modifier.width(68.dp).height(30.dp).offset(y = (-1.33).dp),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface))
            Spacer(Modifier.width(7.dp))
            Text(str(R.string.wordmark), Modifier.offset(y = 1.dp), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.weight(1f))
            EqActions(screen)
        } else {
            if (page.ordinal > Page.SETTINGS.ordinal)
                IconAction(Glyph.BACK, str(R.string.back)) { screen.navigate(Page.EQ) }
            Text(str(page.title), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
fun EqActions(screen: Screen) {
    val label = str(R.string.visualization)
    IconToggleButton(checked = screen.lights.on, onCheckedChange = screen.lights.toggle,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.semantics { contentDescription = label }) {
        Mark(Glyph.WAVE, tint = when {
            screen.lights.failed -> MaterialTheme.colorScheme.error
            screen.lights.on -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurface
        })
    }
}

@Composable
internal fun BottomBar(page: Page, select: (Page) -> Unit) {
    val night = LocalNight.current
    val compact = windowHeight() < 500.dp
    val tight = windowWidth() < 360.dp || LocalDensity.current.fontScale > 1.05f
    val tabs = listOf(Page.EQ, Page.SPATIAL, Page.SETTINGS)
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(30.dp)
    BoxWithConstraints(Modifier.padding(horizontal = if (tight) 12.dp else 20.dp)
        .padding(top = 4.dp, bottom = if (compact) 5.dp else 9.dp)
        .widthIn(max = 400.dp).fillMaxWidth()
        .shadow(if (night) 0.dp else 12.dp, shape, spotColor = Ink.copy(.26f))
        .clip(shape).background(if (night) Color(0xf52a2c31) else Color(0xf6ffffff))
        .padding(if (compact) 4.dp else 8.dp)) {
        val width = maxWidth / tabs.size
        val labels = tabs.map { if (tight && it == Page.EQ) str(R.string.short_eq) else str(it.title) }
        val style = MaterialTheme.typography.labelSmall
        val height = if (compact) 48.dp else maxOf(60.dp, labelHeight(labels, width - 4.dp, style) + 33.dp)
        DragSelection(tabs.size, page.ordinal, { select(tabs[it]) }) { gesture, drag ->
            val x by animateDpAsState(width * (drag ?: page.ordinal.toFloat()),
                if (drag == null) tween(230, easing = FastOutSlowInEasing) else snap(), label = "nav")
            Box(Modifier.offset { IntOffset(x.roundToPx(), 0) }.width(width).height(height).clip(shape)
                .background(if (night) Color.White.copy(.13f) else Ink.copy(.08f)))
            Row(Modifier.fillMaxWidth().then(gesture).selectableGroup()) {
                tabs.forEach { item ->
                    val current = item == page
                    val label = str(item.title)
                    val ink = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(Modifier.weight(1f).height(height).clip(shape)
                        .selectable(current, interactionSource = null, indication = null, role = Role.Tab) { select(item) }
                        .semantics { contentDescription = label },
                        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                        Mark(item.icon, 21.dp, ink)
                        if (!compact) Text(labels[item.ordinal], color = ink, style = style,
                            textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
