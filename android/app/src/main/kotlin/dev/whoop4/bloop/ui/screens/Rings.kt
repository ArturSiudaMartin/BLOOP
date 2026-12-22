// The score rings: Home's small dials and the big ring on each tab.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.whoop4.bloop.ui.theme.BloopColors

/** A Home-screen dial: ring with the score inside and a caps label under it; tap to open that tab. */
@Composable
internal fun Dial(label: String, color: Color, fraction: Double?, text: String?, unit: String?, onClick: () -> Unit) =
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(6.dp)) {
        Ring(color, 100.dp, fraction, text, unit)
        Spacer(Modifier.height(8.dp))
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = BloopColors.OnSurface)
    }

@Composable
internal fun BigRing(label: String, color: Color, fraction: Double?, text: String?) =
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val unit = if (text?.endsWith("%") == true) "%" else null
        Ring(color, 210.dp, fraction, text?.removeSuffix("%"), unit)
        Spacer(Modifier.height(10.dp))
        Text(label.uppercase(), style = MaterialTheme.typography.titleLarge, color = color.takeIf { fraction != null } ?: BloopColors.Muted,
            textAlign = TextAlign.Center)
    }

/** Ring filled to [fraction] with a soft glow; with no value it stays empty and shows "—". */
@Composable
private fun Ring(color: Color, size: Dp, fraction: Double?, text: String?, unit: String? = null) = Box(contentAlignment = Alignment.Center) {
    Canvas(Modifier.size(size)) {
        val w = this.size.minDimension * 0.075f
        val tl = Offset(w * 1.5f, w * 1.5f)
        val sz = Size(this.size.width - 3 * w, this.size.height - 3 * w)
        drawArc(Color.White.copy(alpha = 0.07f), 0f, 360f, false, style = Stroke(w), topLeft = tl, size = sz)
        if (fraction != null) {
            val sweep = 360f * fraction.toFloat().coerceIn(0f, 1f)
            drawArc(color.copy(alpha = 0.18f), -90f, sweep, false, style = Stroke(w * 2.6f, cap = StrokeCap.Round), topLeft = tl, size = sz)
            drawArc(color, -90f, sweep, false, style = Stroke(w, cap = StrokeCap.Round), topLeft = tl, size = sz)
        }
    }
    val big = size > 120.dp
    Row(verticalAlignment = Alignment.Top) {
        Text(text ?: "—", style = if (big) MaterialTheme.typography.displayLarge else MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp),
            color = if (text == null) BloopColors.Muted else BloopColors.OnSurface)
        if (text != null && unit != null) Text(unit, style = if (big) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.labelSmall,
            color = BloopColors.OnSurface, modifier = Modifier.padding(top = if (big) 10.dp else 6.dp))
    }
}
