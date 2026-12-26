package com.ridelink.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridelink.data.ServiceStatus
import com.ridelink.data.ServiceUrgency
import java.util.Locale

data class UrgencyStyle(val label: String, val container: Color, val content: Color, val bar: Color)

@Composable
fun urgencyStyle(urgency: ServiceUrgency): UrgencyStyle {
    val cs = MaterialTheme.colorScheme
    return when (urgency) {
        ServiceUrgency.OVERDUE -> UrgencyStyle("Overdue", cs.errorContainer, cs.onErrorContainer, cs.error)
        ServiceUrgency.DUE_SOON -> UrgencyStyle("Due soon", cs.primaryContainer, cs.onPrimaryContainer, cs.primary)
        ServiceUrgency.OK -> UrgencyStyle("Good", cs.tertiaryContainer, cs.onTertiaryContainer, cs.tertiary)
        ServiceUrgency.NEEDS_BASELINE -> UrgencyStyle("Set baseline", cs.secondaryContainer, cs.onSecondaryContainer, cs.secondary)
    }
}

@Composable
fun StatusPill(label: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes iconRes: Int? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    onClick: (() -> Unit)? = null,
) {
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (iconRes != null) {
                    Icon(
                        painterResource(iconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier,
            colors = CardDefaults.cardColors(containerColor = containerColor),
            shape = MaterialTheme.shapes.medium,
        ) { content() }
    } else {
        Card(
            modifier = modifier,
            colors = CardDefaults.cardColors(containerColor = containerColor),
            shape = MaterialTheme.shapes.medium,
        ) { content() }
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun SegmentedBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(color)
        )
    }
}

fun formatDuration(ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(0L)
    val h = totalMin / 60L
    val m = totalMin % 60L
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

fun formatKm(km: Double): String = if (km >= 100.0) "${km.toInt()} km" else "%.1f km".format(Locale.US, km)

fun formatDueLine(st: ServiceStatus): String = when (st.urgency) {
    ServiceUrgency.NEEDS_BASELINE -> "Tap to set last service odometer"
    ServiceUrgency.OVERDUE -> {
        val parts = buildList {
            if (st.kmRemaining != null && st.kmRemaining <= 0) add("${-st.kmRemaining} km overdue")
            if (st.daysRemaining != null && st.daysRemaining <= 0) add("${-st.daysRemaining}d overdue")
        }
        parts.joinToString(" · ").ifEmpty { "Overdue" }
    }
    else -> {
        val parts = buildList {
            if (st.kmRemaining != null) add("in ${st.kmRemaining} km")
            if (st.daysRemaining != null) add("${st.daysRemaining}d")
        }
        parts.joinToString(" · ").ifEmpty {
            st.nextDueKm?.let { "Due at $it km" } ?: "Scheduled"
        }
    }
}
