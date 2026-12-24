package app.bitcall.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/* Pixel versions of the stock controls, so nothing on screen breaks the look. */

/** Text entry on a little LCD panel. [icon] is a sprite name; [onClear] adds an ✕ while there's text. */
@Composable
fun PixelTextField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "", label: String? = null,
    icon: String? = null, singleLine: Boolean = true, minLines: Int = 1, onClear: (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default, keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None, error: Boolean = false,
) {
    val p = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val fill = if (p.dark) darken(p.surface, 0.6f) else lighten(p.surface, 0.4f)
    val line = when { error -> p.bad; focused -> Color(0xFFFFD147); else -> lighten(p.surface2, 0.2f) }
    Column(modifier) {
        if (label != null) Text(label.uppercase(), style = px(8, p.dim), modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
        BasicTextField(
            value, onValueChange, Modifier.fillMaxWidth().semantics { contentDescription = label ?: placeholder },
            textStyle = px(11, p.text).copy(shadow = null), singleLine = singleLine, minLines = minLines, interactionSource = source,
            cursorBrush = SolidColor(Color(0xFFFFD147)), keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxWidth().drawBehind { pixelPanel(fill, line, darken(p.bg, 0.7f), inset = true) }.heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (icon != null) PixelIcon(icon, size = 32.dp)
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty()) Text(placeholder, style = px(10, p.dim).copy(shadow = null))
                        inner()
                    }
                    if (onClear != null && value.isNotEmpty()) PixelIcon("close", Modifier.clickable(onClick = onClear), size = 32.dp, label = "Clear")
                }
            },
        )
    }
}

/** A chunky two-position switch. Set [onChange] to null when the whole row is already toggleable. */
@Composable
fun PixelSwitch(on: Boolean, onChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val step by animateIntAsState(if (on) 3 else 0, tween(120, easing = LinearEasing), label = "knob")
    val green = remember(p.good) { rampOf(p.good) }
    val off = remember(p.surface2) { rampOf(p.surface2) }
    Canvas(
        modifier.then(if (onChange != null) Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange) else Modifier)
            .padding(vertical = 8.dp).size(56.dp, 32.dp),
    ) {
        val a = ap().toFloat()
        pixelBlock(Color(0xFF0B0A1A), 0f, 0f, size.width, size.height, a)
        drawRect(if (on) green.shadow else off.shadow, Offset(2 * a, 2 * a), Size(size.width - 4 * a, size.height - 4 * a))
        val k = size.height - 4 * a
        val x = 2 * a + (size.width - 4 * a - k) * step / 3f
        val face = if (on) Color(0xFFFBF6FF) else Color(0xFF8179B0)
        drawRect(darken(face, 0.6f), Offset(x, 2 * a), Size(k, k))
        drawRect(face, Offset(x, 2 * a), Size(k, k - 2 * a))
        drawRect(lighten(face, 0.5f), Offset(x, 2 * a), Size(k, a))
        drawRect(if (on) green.mid else off.outline, Offset(x + k / 2 - a / 2, 2 * a + k / 2 - 3 * a), Size(a, 4 * a))
    }
}

/** A label with a pixel tick box; the whole row toggles. */
@Composable
fun PixelCheck(label: String, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier.toggleable(checked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PixelIcon(if (checked) "checkbox_on" else "checkbox_off")
        Text(label, style = px(10, p.text))
    }
}

/** A round-trip through one 48dp+ tappable icon, for bars and rows. */
@Composable
fun PixelIconButton(icon: String, label: String, modifier: Modifier = Modifier, size: Dp = 32.dp, ramp: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.size(maxOf(48.dp, size + 16.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        PixelIcon(icon, size = size, ramp = if (enabled) ramp else "steel", label = label)
    }
}

/**
 * A pop-up window with a title strip and real pixel buttons. [content] scrolls on its own unless
 * [scroll] is false (use that when it holds a LazyColumn). [cancel] = null hides the second button.
 */
@Composable
fun PixelDialog(
    title: String, onDismiss: () -> Unit, icon: String? = null,
    confirm: String? = "OK", onConfirm: () -> Unit = onDismiss, confirmEnabled: Boolean = true, danger: Boolean = false,
    cancel: String? = "CANCEL", scroll: Boolean = true, content: @Composable () -> Unit,
) {
    val p = LocalPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().drawBehind { pixelPanel(p.surface, lighten(p.surface2, 0.3f), darken(p.bg, 0.7f)) }.padding(ART_PX * 2)) {
            Row(
                Modifier.fillMaxWidth().drawBehind { drawRect(p.surface2) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) PixelIcon(icon)
                Text(title.uppercase(), style = px(12, p.text))
            }
            Column(Modifier.weight(1f, fill = false).then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(14.dp)) { content() }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (cancel != null) PixelButton(p.surface2, Modifier.weight(1f).heightIn(min = 52.dp), onClick = onDismiss) { Text(cancel, style = px(10, p.text)) }
                if (confirm != null) {
                    val c = if (!confirmEnabled) p.surface2 else if (danger) p.bad else p.good
                    PixelButton(c, Modifier.weight(1f).heightIn(min = 52.dp), enabled = confirmEnabled, onClick = onConfirm) {
                        Text(confirm, style = px(10, if (confirmEnabled) onColor(c) else p.dim))
                    }
                }
            }
        }
    }
}

/** Something to look at when there's nothing to list: Bit, a line, and what to do about it. */
@Composable
fun EmptyState(title: String, hint: String, modifier: Modifier = Modifier, anim: String = "sleep", action: String? = null, onAction: () -> Unit = {}) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BitSprite(anim, size = 128.dp)
        Text(title, style = px(13, p.text), textAlign = TextAlign.Center)
        Text(hint, style = px(9, p.dim), textAlign = TextAlign.Center)
        if (action != null) PixelButton(p.accent, Modifier.heightIn(min = 52.dp), onClick = onAction) {
            Text(action, style = px(10, onColor(p.accent)), modifier = Modifier.padding(horizontal = 18.dp))
        }
    }
}

/** Bit's speech bubble; its tail points down-left at whoever is talking. */
@Composable
fun SpeechBubble(text: String, modifier: Modifier = Modifier) {
    val ink = Color(0xFF2E2747)
    val paper = Color(0xFFFBF6FF)
    Box(
        modifier.drawBehind {
            val a = ap().toFloat()
            val body = size.height - 4 * a
            pixelBlock(ink, 0f, 0f, size.width, body, a)
            pixelBlock(paper, a, a, size.width - 2 * a, body - 2 * a, a, 1)
            drawRect(ink, Offset(6 * a, body - a), Size(7 * a, 2 * a)); drawRect(ink, Offset(5 * a, body + a), Size(5 * a, a)); drawRect(ink, Offset(4 * a, body + 2 * a), Size(4 * a, a))
            drawRect(paper, Offset(7 * a, body - a), Size(5 * a, a)); drawRect(paper, Offset(7 * a, body), Size(3 * a, a))
        }.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 16.dp),
    ) { Text(text, style = px(9, ink).copy(shadow = null)) }
}

/** One short message at the bottom of the screen; also handles "no app can do that". */
fun toast(context: android.content.Context, text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()

/** startActivity that can't crash: says so when no app on the phone handles it. */
fun safeStart(context: android.content.Context, intent: android.content.Intent): Boolean = runCatching {
    if (context !is android.app.Activity) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
    true
}.getOrElse { toast(context, "No app on this phone can do that."); false }
