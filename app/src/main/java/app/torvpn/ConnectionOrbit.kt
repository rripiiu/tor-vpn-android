package app.torvpn

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

private const val ORBIT_DOTS = 72
private const val ORBIT_PERIOD_MS = 3600
private val grayOrbit = Color(0xff777478)
private val graphiteOutline = Color(0xff373437)
private val statusStyle = TextStyle(fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
private val actionStyle = TextStyle(fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)

@Composable
internal fun OrbitWordmark() {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        ConceptMark(Modifier.size(34.dp))
        Spacer(Modifier.width(10.dp))
        Text("Tor VPN", fontWeight = FontWeight.Bold, fontSize = 25.sp)
    }
}

@Composable
internal fun ConnectionPage(session: Session, count: Int, notice: String, ready: Boolean, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motionEnabled = orbitMotionEnabled()
    val message = notice.ifEmpty { session.detail.ifEmpty {
        if (ready && count == 0) "Select at least one app in Apps before connecting." else ""
    } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short = maxHeight < 420.dp
        val diameter = minOf(maxWidth, if (short) 240.dp else 288.dp)
        val topGap = ((maxHeight - diameter - 72.dp) * .3f).coerceIn(16.dp, 72.dp)

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(topGap))
            OrbitPanel(session, diameter, ready && count > 0, motionEnabled, action)
            Spacer(Modifier.height(if (short) 16.dp else 20.dp))
            val rowShape = RoundedCornerShape(14.dp)
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .background(colors.surface, rowShape).border(1.dp, graphiteOutline, rowShape)
                .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Selected apps", Modifier.weight(1f), fontSize = 16.sp, color = colors.onSurface)
                Spacer(Modifier.width(12.dp))
                Text(count.toString(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            }
            val bootstrap = session.bootstrap?.takeUnless { session.phase == Phase.Connected }
            val detail = listOfNotNull(bootstrap?.let { "Tor bootstrap: $it%" }, message.takeIf { it.isNotBlank() })
                .joinToString("\n")
            // This region is below the action, so longer errors never move the touch target.
            Crossfade(detail, animationSpec = tween(175), label = "Connection detail",
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    .semantics { if (detail.isNotEmpty()) { contentDescription = detail; liveRegion = LiveRegionMode.Polite } }
            ) { line ->
                if (line.isNotEmpty()) {
                    Text(line, Modifier.clearAndSetSemantics { }, color = colors.onSurfaceVariant,
                        fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun OrbitPanel(session: Session, diameter: Dp, ready: Boolean, motionEnabled: Boolean, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val titleWidth = diameter * if (density.fontScale > 1.3f) .89f else .81f
    val titleWidthPx = with(density) { titleWidth.roundToPx().coerceAtLeast(1) }
    val titleHeight = with(density) {
        Phase.entries.maxOf { phase ->
            measurer.measure(AnnotatedString(phase.title), statusStyle,
                constraints = Constraints(maxWidth = titleWidthPx)).size.height
        }.toDp()
    }
    val connected = session.phase == Phase.Connected
    val timerHeight = 28.dp
    val titleOffset by animateDpAsState(if (connected) 0.dp else timerHeight * .68f, tween(175), label = "Status position")

    Box(Modifier.width(diameter).heightIn(min = diameter), contentAlignment = Alignment.Center) {
        OrbitDots(Modifier.matchParentSize(), session.phase, motionEnabled)
        Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ConceptMark(Modifier.size(47.dp))
            Spacer(Modifier.height(7.dp))
            Box(Modifier.width(titleWidth).height(titleHeight + timerHeight)) {
                Crossfade(session.phase.title, animationSpec = tween(175), label = "Connection status",
                    modifier = Modifier.fillMaxWidth().offset(y = titleOffset).height(titleHeight)
                        .semantics { contentDescription = session.phase.title; liveRegion = LiveRegionMode.Polite }
                ) { title ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(title, Modifier.background(colors.background).clearAndSetSemantics { },
                            color = colors.onSurface, style = statusStyle,
                            textAlign = TextAlign.Center)
                    }
                }
                if (connected) Box(Modifier.align(Alignment.BottomCenter)) { Timer(session.since) }
            }
            Spacer(Modifier.height(7.dp))
            OrbitAction(session.phase, diameter, ready, motionEnabled, action)
        }
    }
}

@Composable
private fun OrbitAction(phase: Phase, diameter: Dp, ready: Boolean, motionEnabled: Boolean, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = when (phase) {
        Phase.Disconnected -> "Connect"
        Phase.Connected -> "Disconnect"
        Phase.Disconnecting -> "Stopping"
        Phase.Failed -> "Retry"
        else -> "Cancel"
    }
    val stopping = phase == Phase.Disconnecting
    val enabled = when (phase) {
        Phase.Starting, Phase.Connecting, Phase.Reconnecting, Phase.Connected -> true
        Phase.Disconnecting -> false
        else -> ready
    }
    val density = LocalDensity.current
    val visualWidth = minOf(diameter, if (density.fontScale > 1.3f) 178.dp else 130.dp)
    val measurer = rememberTextMeasurer()
    val labelHeight = with(density) {
        listOf("Connect", "Disconnect", "Stopping", "Retry", "Cancel").maxOf { text ->
            val available = visualWidth - if (text == "Stopping") 29.dp else 12.dp
            measurer.measure(AnnotatedString(text), actionStyle,
                constraints = Constraints(maxWidth = available.roundToPx().coerceAtLeast(1))).size.height
        }.toDp()
    }
    val visualHeight = maxOf(40.dp, labelHeight + 8.dp)
    val background by animateColorAsState(if (enabled || stopping) colors.primary else colors.surface,
        tween(175), label = "Action color")
    val textColor = if (enabled || stopping) colors.onPrimary else colors.onSurfaceVariant
    val pill = RoundedCornerShape(50)

    Box(Modifier.width(visualWidth).height(maxOf(48.dp, visualHeight)).clip(pill)
        .clickable(enabled = enabled, role = Role.Button, onClick = action)
        .semantics {
            contentDescription = if (stopping) "Disconnecting" else label
            if (stopping) stateDescription = "In progress"
        }, contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxWidth().height(visualHeight).background(background, pill)
            .padding(horizontal = 6.dp).clearAndSetSemantics { },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (stopping) {
                if (motionEnabled) CircularProgressIndicator(Modifier.size(13.dp), color = textColor, strokeWidth = 2.dp)
                else Canvas(Modifier.size(13.dp)) {
                    drawArc(textColor, -90f, 90f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                }
                Spacer(Modifier.width(4.dp))
            }
            Crossfade(label, animationSpec = tween(175), label = "Action label") { text ->
                Text(text, color = textColor, style = actionStyle, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun ConceptMark(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier) {
        val inset = size.minDimension * .13f
        val span = size.minDimension - 2 * inset
        val stroke = Stroke(size.minDimension * .115f, cap = StrokeCap.Round)
        drawArc(colors.onSurface, 144f, 123f, false, Offset(inset, inset), Size(span, span), style = stroke)
        drawArc(colors.primary, -36f, 123f, false, Offset(inset, inset), Size(span, span), style = stroke)
        drawCircle(colors.primary, size.minDimension * .093f)
    }
}

@Composable
private fun OrbitDots(modifier: Modifier, phase: Phase, motionEnabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    val traveling = phase == Phase.Starting || phase == Phase.Connecting || phase == Phase.Reconnecting
    val connected = phase == Phase.Connected
    val position = remember { Animatable(.63f) }
    val accent by animateFloatAsState(if (traveling || connected) 1f else 0f, tween(190), label = "Orbit accent")
    val innerAccent by animateFloatAsState(if (connected) 1f else 0f, tween(190), label = "Inner arc accent")
    LaunchedEffect(traveling, motionEnabled) {
        if (traveling && motionEnabled) {
            val start = position.value % 1f
            position.snapTo(start)
            position.animateTo(start + 1f, infiniteRepeatable(tween(ORBIT_PERIOD_MS, easing = LinearEasing)))
        }
    }
    Canvas(modifier) {
        val radius = size.minDimension / 2 - 4.dp.toPx()
        if (radius <= 0f) return@Canvas
        fun point(deg: Double, r: Float): Offset {
            val radians = Math.toRadians(deg)
            return center + Offset((cos(radians) * r).toFloat(), (sin(radians) * r).toFloat())
        }
        val head = position.value * ORBIT_DOTS
        repeat(ORBIT_DOTS) { i ->
            val distance = (head - i + ORBIT_DOTS) % ORBIT_DOTS
            val glow = (1f - distance / 10f).coerceIn(0f, 1f) * accent
            drawCircle(lerp(grayOrbit, colors.primary, glow), (1.45f + glow * .45f).dp.toPx(),
                point(i * 360.0 / ORBIT_DOTS, radius))
        }
        for (start in listOf(31.0, 211.0)) {
            repeat(12) { i ->
                drawCircle(lerp(colors.onSurfaceVariant, colors.primary, innerAccent), 2.25.dp.toPx(),
                    point(start + i * 3.7, radius * .86f))
            }
        }
    }
}

@Composable
private fun orbitMotionEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun readScale() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    var enabled by remember(resolver) { mutableStateOf(readScale()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { enabled = readScale() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        enabled = readScale()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return enabled
}
private val digits = listOf(
    "111/101/101/101/111", "010/110/010/010/111", "111/001/111/100/111",
    "111/001/111/001/111", "101/101/111/001/001", "111/100/111/001/111",
    "111/100/111/101/111", "111/001/001/001/001", "111/101/111/101/111",
    "111/101/111/001/111"
).map { it.split('/') }

@Composable
private fun Timer(since: Long) {
    val elapsed by produceState(((SystemClock.elapsedRealtime() - since) / 1000).coerceAtLeast(0), since) {
        while (since > 0) {
            value = ((SystemClock.elapsedRealtime() - since) / 1000).coerceAtLeast(0)
            delay(1000 - (SystemClock.elapsedRealtime() - since).coerceAtLeast(0) % 1000)
        }
    }
    val value = "%02d:%02d:%02d".format(java.util.Locale.ROOT, elapsed / 3600, elapsed / 60 % 60, elapsed % 60)
    val ink = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.width(116.dp).height(28.dp)
        .semantics { contentDescription = "Connected duration $value" }) {
        val pitch = minOf(size.width / (value.length * 4 + 4), size.height / 6)
        val y = (size.height - pitch * 4) / 2
        value.forEachIndexed { index, char ->
            val x = size.width / 2 + pitch * (index * 4 - value.length * 2 + 1.5f)
            if (char == ':') {
                for (row in listOf(1, 3)) drawCircle(ink, pitch * .35f, Offset(x + pitch, y + row * pitch))
            } else {
                digits[char.digitToInt()].forEachIndexed { row, pixels ->
                    pixels.forEachIndexed { col, lit ->
                        if (lit == '1') drawCircle(ink, pitch * .35f, Offset(x + col * pitch, y + row * pitch))
                    }
                }
            }
        }
    }
}

