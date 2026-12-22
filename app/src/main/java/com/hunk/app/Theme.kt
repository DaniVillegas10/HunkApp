package com.hunk.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object C {
    val bg = Color(0xFF0B0D10)
    val surface = Color(0xFF14181D)
    val surface2 = Color(0xFF1B2128)
    val line = Color(0xFF262E37)
    val text = Color(0xFFE9EEF3)
    val muted = Color(0xFF8793A1)
    val accent = Color(0xFFFF6B1A)
    val accentDark = Color(0xFF3A1A08)
    val teal = Color(0xFF2DD4BF)
    val green = Color(0xFF34D399)
    val red = Color(0xFFFF5470)
    val amber = Color(0xFFFBBF24)
}

private val scheme = darkColorScheme(
    primary = C.accent, onPrimary = Color.White,
    secondary = C.teal, onSecondary = Color.Black,
    background = C.bg, onBackground = C.text,
    surface = C.surface, onSurface = C.text,
    surfaceVariant = C.surface2, onSurfaceVariant = C.muted,
    outline = C.line, error = C.red,
    primaryContainer = C.accentDark, onPrimaryContainer = Color(0xFFFFD9C2),
    secondaryContainer = C.surface2, onSecondaryContainer = C.text
)

@Composable
fun HunkTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Tarjeta base con borde sutil. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    color: Color = C.surface,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val m = modifier.clip(RoundedCornerShape(24.dp))
    Surface(
        modifier = if (onClick != null) m.clickable { onClick() } else m,
        color = color,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, C.line)
    ) { Column(Modifier.padding(16.dp), content = content) }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), modifier = modifier.padding(start = 4.dp, top = 4.dp),
        color = C.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp
    )
}

@Composable
fun IconBadge(icon: ImageVector, tint: Color = C.accent, size: Int = 40) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) { Icon(icon, null, tint = tint, modifier = Modifier.size((size * 0.55f).dp)) }
}

/** Mosaico con icono, valor y subtítulo; opcionalmente con interruptor. */
@Composable
fun Tile(
    icon: ImageVector, title: String, value: String, tint: Color,
    modifier: Modifier = Modifier,
    checked: Boolean? = null, onChecked: ((Boolean) -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    Panel(modifier, onClick = onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, tint, 38)
            Spacer(Modifier.weight(1f))
            if (checked != null && onChecked != null) {
                Switch(
                    checked = checked, onCheckedChange = onChecked,
                    colors = SwitchDefaults.colors(checkedTrackColor = tint, checkedThumbColor = Color.White)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(title, fontSize = 12.sp, color = C.muted)
    }
}

fun fmtDist(m: Double): String = when {
    m >= 10000 -> "%.0f km".format(m / 1000)
    m >= 1000 -> "%.1f km".format(m / 1000)
    else -> "${m.toInt()} m"
}

fun fmtDur(sec: Double): String {
    val min = (sec / 60).toInt()
    return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
}

fun ago(ms: Long): String {
    val m = (System.currentTimeMillis() - ms) / 60000
    return when {
        m < 1 -> "hace un momento"
        m < 60 -> "hace $m min"
        m < 1440 -> "hace ${m / 60} h"
        else -> "hace ${m / 1440} d"
    }
}
