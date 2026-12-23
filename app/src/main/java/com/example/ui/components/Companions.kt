package com.example.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.example.R
import com.example.ui.theme.IsDarkAppearance

internal val Mint @Composable get() = if (IsDarkAppearance) Color(0xff83d8b8) else Color(0xff10816b)
internal val Gold @Composable get() = if (IsDarkAppearance) Color(0xffffdb73) else Color(0xffad540b)
internal val Lilac @Composable get() = if (IsDarkAppearance) Color(0xffb69bfa) else Color(0xff7751ce)
internal val Coral @Composable get() = if (IsDarkAppearance) Color(0xffffa585) else Color(0xffc0375e)

// Observe without consuming: nested menu buttons, long presses and scrolling keep their own gestures.
internal fun Modifier.springPress(): Modifier = composed {
    var down by remember { mutableStateOf(false) }
    val press = animateFloatAsState(if (down) 1f else 0f,
        if (down) tween(75) else spring(.55f, 650f), label = "press")
    graphicsLayer { scaleX = 1f - press.value * .023f; scaleY = 1f - press.value * .06f }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                down = true
                try { waitForUpOrCancellation() } finally { down = false }
            }
        }
}

internal enum class Pal(@param:DrawableRes val base: Int, @param:DrawableRes val light: Int = base,
                        @param:DrawableRes val part: Int = 0, @param:DrawableRes val lightPart: Int = part) {
    Guard(R.drawable.pal_guard_night, R.drawable.pal_guard_day, R.drawable.pal_hug_night, R.drawable.pal_hug_day),
    Server(R.drawable.pal_server, R.drawable.pal_server_light, R.drawable.pal_server_face),
    Terminal(R.drawable.pal_terminal, part = R.drawable.pal_prompt),
    Folder(R.drawable.pal_folder, part = R.drawable.pal_paper),
    Hermes(R.drawable.pal_hermes, R.drawable.pal_hermes_light, R.drawable.pal_plane, R.drawable.pal_plane_light),
    Gift(R.drawable.pal_gift, R.drawable.pal_gift_light, R.drawable.pal_lid),
    Chat(R.drawable.pal_headset), House(R.drawable.pal_house), Cloud(R.drawable.pal_cloud),
    Lock(R.drawable.pal_lock), Book(R.drawable.pal_book), Shield(R.drawable.pal_shield),
    Photo(R.drawable.pal_photo), Doc(R.drawable.pal_doc), MiniFolder(R.drawable.pal_folder_mini)
}

private val LocalGreetingEnabled = compositionLocalOf { true }

@Composable
internal fun CompanionPage(active: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    CompositionLocalProvider(LocalGreetingEnabled provides active) { Box(modifier, content = content) }
}

@Composable
internal fun rememberGreeting(pal: Pal, event: Any?, greet: Boolean): Animatable<Float, androidx.compose.animation.core.AnimationVector1D> {
    val playing = LocalGreetingEnabled.current && greet
    val lift = remember(pal) { Animatable(0f) }
    LaunchedEffect(pal, event, playing) {
        if (playing) {
            lift.snapTo(0f)
            lift.animateTo(-.22f, tween(90))
            lift.animateTo(1f, tween(if (pal == Pal.Guard) 420 else 245))
            lift.animateTo(0f, spring(.48f, if (pal == Pal.Guard) 48f else 155f))
        } else lift.snapTo(0f)
    }
    return lift
}

/** One finite greeting per event. Only the graphics layers change on animation frames. */
@Composable
internal fun CompanionArt(pal: Pal, modifier: Modifier, event: Any? = Unit, greet: Boolean = true) {
    val dark = IsDarkAppearance
    val part = if (dark) pal.part else pal.lightPart
    if (!greet) {
        // Static list illustrations need neither animation coroutines nor render layers.
        Box(modifier) {
            Image(painterResource(if (dark) pal.base else pal.light), null, Modifier.matchParentSize())
            if (part != 0) Image(painterResource(part), null, Modifier.matchParentSize())
            if (pal == Pal.Folder) Image(painterResource(R.drawable.pal_pocket), null, Modifier.matchParentSize())
        }
        return
    }
    val lift = rememberGreeting(pal, event, true)
    Box(modifier.graphicsLayer {
        rotationZ = lift.value * when (pal) {
            Pal.Guard -> 0f
            Pal.Cloud, Pal.Chat, Pal.Terminal -> 8f
            Pal.Server, Pal.Hermes -> -4f
            else -> -7f
        }
        translationY = -size.height * lift.value * if (pal == Pal.Guard) 0f else .046f
    }) {
        Image(painterResource(if (dark) pal.base else pal.light), null, Modifier.matchParentSize())
        if (part != 0) Image(painterResource(part), null, Modifier.matchParentSize().graphicsLayer {
            val t = lift.value
            when (pal) {
                Pal.Guard -> { translationY = -size.height * .029f * t; rotationZ = 2f * t }
                Pal.Server -> { translationY = -size.height * .062f * t; rotationZ = -6f * t }
                Pal.Folder -> { translationY = -size.height * .22f * t; rotationZ = 11f * t }
                Pal.Hermes -> { translationX = size.width * .13f * t; translationY = -size.height * .1f * t; rotationZ = 10f * t }
                Pal.Terminal -> { translationX = size.width * .045f * t; alpha = (1f - t * .8f).coerceIn(0f, 1f) }
                Pal.Gift -> { translationY = -size.height * .073f * t; rotationZ = 7f * t }
                else -> Unit
            }
        })
        if (pal == Pal.Folder) Image(painterResource(R.drawable.pal_pocket), null, Modifier.matchParentSize())
    }
}

@Composable
internal fun FaceSwitch(checked: Boolean) {
    val ink = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    Switch(checked, onCheckedChange = null, thumbContent = {
        Canvas(Modifier.size(16.dp)) {
            val w = size.width
            val line = w * .105f
            listOf(.26f, .74f).forEach { x ->
                drawLine(ink, Offset(w * x, w * .32f), Offset(w * x, w * .45f), line, StrokeCap.Round)
            }
            if (checked) drawArc(ink, 15f, 150f, false, Offset(w * .31f, w * .42f), Size(w * .38f, w * .34f), style = Stroke(line, cap = StrokeCap.Round))
            else drawLine(ink, Offset(w * .43f, w * .66f), Offset(w * .57f, w * .66f), line, StrokeCap.Round)
        }
    })
}

@Composable
internal fun RowScope.ArtChoice(pal: Pal, title: String, modifier: Modifier = Modifier, selected: Boolean = false,
                                enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.weight(1f).springPress().background(if (selected) colors.primaryContainer else colors.background, RoundedCornerShape(18.dp))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CompanionArt(pal, Modifier.size(58.dp, 52.dp))
            if (selected) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.CheckCircle, null,
                Modifier.align(Alignment.TopEnd).padding(end = 4.dp).size(18.dp), tint = colors.primary)
        }
        Text(title, color = when { !enabled -> colors.onSurfaceVariant; selected -> colors.onPrimaryContainer; else -> colors.onSurface },
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
