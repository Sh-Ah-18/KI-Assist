package de.jarvis.offline.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun VoiceConversationButton(enabled: Boolean, onStart: () -> Unit) {
    FilledTonalIconButton(
        onClick = onStart,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        )
    ) {
        Icon(Icons.Outlined.GraphicEq, contentDescription = "Sprachgespräch starten")
    }
}

@Composable
internal fun VoiceConversationPanel(
    listening: Boolean,
    speaking: Boolean,
    level: Float,
    transcript: String,
    onFinishInput: () -> Unit,
    onEnd: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (speaking) colors.secondary else colors.primary
    val title = when {
        listening -> "JARVIS hört zu"
        speaking -> "JARVIS antwortet"
        else -> "JARVIS verarbeitet deine Nachricht"
    }
    val pulse by rememberInfiniteTransition(label = "Sprachkreis").animateFloat(
        initialValue = 0.18f,
        targetValue = 0.82f,
        animationSpec = infiniteRepeatable(tween(if (speaking) 570 else 960), RepeatMode.Reverse),
        label = "Puls"
    )
    val signal by animateFloatAsState(if (listening) level else 0f, tween(130), label = "Mikrofonpegel")

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(start = 4.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(Modifier.size(78.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.matchParentSize()) {
                    val strength = if (listening) maxOf(signal, pulse * 0.42f) else pulse
                    val radius = size.minDimension * (0.32f + strength * 0.15f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = 0.42f), accent.copy(alpha = 0f)),
                            center = center,
                            radius = radius
                        ),
                        radius = radius
                    )
                    drawCircle(
                        color = accent.copy(alpha = 0.26f + strength * 0.5f),
                        radius = radius,
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                }
                if (listening) {
                    FilledIconButton(
                        onClick = onFinishInput,
                        modifier = Modifier.size(48.dp),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = accent,
                            contentColor = colors.onPrimary
                        )
                    ) {
                        Icon(Icons.Outlined.ArrowUpward, contentDescription = "Aufnahme senden")
                    }
                } else {
                    Icon(
                        if (speaking) Icons.Outlined.VolumeUp else Icons.Outlined.Mic,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(25.dp)
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = colors.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
                if (listening) {
                    Text("Tippe auf den Pfeil, wenn du fertig bist.", color = colors.onSurfaceVariant, fontSize = 12.sp)
                    if (transcript.isNotBlank()) {
                        Text(
                            transcript.takeLast(200),
                            color = colors.onSurface,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            IconButton(onClick = onEnd) {
                Icon(Icons.Outlined.Close, contentDescription = "Sprachgespräch beenden")
            }
        }
    }
}
