package com.alan.dashcam.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val CBg = Color(0xFF0E1116)
val CCard = Color(0xFF171C24)
val CCard2 = Color(0xFF1F2630)
val CLine = Color(0xFF2A3340)
val CAccent = Color(0xFF3DD6C6)
val CAccentDark = Color(0xFF06201D)
val CAccentSoft = Color(0xFF12302D)
val CMuted = Color(0xFF9AA4B2)
val CText = Color(0xFFEEF1F5)
val CWarn = Color(0xFFFFB020)
val CWarnBg = Color(0xFF3A2A0E)
val CDanger = Color(0xFFFF8A8A)
val CDangerBg = Color(0xFF2A1518)
val CGood = Color(0xFF4ADE80)

@Composable
fun DashTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = CAccent,
            onPrimary = CAccentDark,
            background = CBg,
            onBackground = CText,
            surface = CCard,
            onSurface = CText,
            error = CDanger,
        ),
    ) {
        Box(Modifier.fillMaxSize().background(CBg)) { content() }
    }
}

@Composable
fun CardBox(
    modifier: Modifier = Modifier,
    bg: Color = CCard,
    border: Color = CLine,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(16.dp))
            .padding(14.dp),
        content = content,
    )
}

@Composable
fun Tag(text: String, fg: Color = CAccent, bg: Color = CAccentSoft) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Bar(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(CCard2),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(6.dp)
                .background(CAccent),
        )
    }
}

@Composable
fun PrimaryBtn(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = CAccent,
            contentColor = CAccentDark,
            disabledContainerColor = CCard2,
            disabledContentColor = CMuted,
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun GhostBtn(text: String, modifier: Modifier = Modifier, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = if (danger) CDanger else CText
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (danger) CDanger.copy(alpha = 0.5f) else CLine),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = c, disabledContentColor = CMuted),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) { Text(text) }
}

fun fmtSize(b: Long): String = when {
    b >= 1L shl 30 -> "%.2f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.0f MB".format(b / 1048576.0)
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

fun fmtSpeed(bps: Long): String = if (bps <= 0) "" else "${fmtSize(bps)}/s"

val Pad16 = Modifier.padding(horizontal = 16.dp)
@Suppress("unused")
val CenterAlign = Alignment.CenterVertically
