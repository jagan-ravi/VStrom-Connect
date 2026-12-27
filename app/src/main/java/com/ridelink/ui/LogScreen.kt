package com.ridelink.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.R
import com.ridelink.data.RideStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Raw BLE packet log with highlighted candidate telemetry bytes [23], [25], [26], [27] for 0x37 frames. */
@Composable
fun LogScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val packets by RideStore.packets.collectAsStateWithLifecycle()
    val fmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    val fileFmt = remember { SimpleDateFormat("yyyyMMdd-HHmm", Locale.US) }
    val cs = MaterialTheme.colorScheme

    fun formatExport(): String = buildString {
        appendLine("Stromrider V-Strom SX Packet Log")
        appendLine("Exported: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        appendLine("Frames: ${packets.size}")
        appendLine("---")
        packets.forEach { p ->
            val extra = p.raw?.let { candidateBytes(it) }?.let { " | $it" }.orEmpty()
            appendLine("${fmt.format(Date(p.time))} ${if (p.outgoing) "TX" else "RX"} ${p.hex}  ${p.note}$extra")
        }
    }

    val saveTxt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(formatExport().toByteArray(Charsets.UTF_8)) }
        }.onSuccess {
            Toast.makeText(ctx, "Packet log saved", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(ctx, "Failed to save log", Toast.LENGTH_SHORT).show()
        }
    }

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Telemetry verification", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Incoming 0x37 frames decode b[25] as engine temperature (°C) and show b[23], b[26], b[27] (dec) to inspect fuel/status bytes on longer rides.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { saveTxt.launch("stromrider-log-${fileFmt.format(Date())}.txt") },
                enabled = packets.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) {
                Text("Export .txt")
            }
            OutlinedButton(
                onClick = {
                    ctx.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, formatExport()),
                            "Share packet log",
                        )
                    )
                },
                enabled = packets.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) {
                Icon(painterResource(R.drawable.ic_share), contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Share")
            }
        }
        if (packets.isEmpty()) {
            Text(
                "No packets captured yet. Connect to your V-Strom SX cluster to inspect live TX/RX frames.",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(packets) { p ->
                val accent = if (p.outgoing) cs.primary else cs.tertiary
                Card(
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "${if (p.outgoing) "TX →" else "RX ←"} ${p.note}",
                                style = MaterialTheme.typography.labelMedium,
                                color = accent,
                            )
                            Text(
                                fmt.format(Date(p.time)),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        Text(p.hex, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = cs.onSurface)
                        if (!p.outgoing) {
                            p.raw?.let { candidateBytes(it) }?.let { bytesNote ->
                                Text(bytesNote, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = cs.secondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun candidateBytes(raw: ByteArray): String? {
    if (raw.size != 30 || raw[1] != '7'.code.toByte()) return null
    fun u(i: Int) = raw[i].toInt() and 0xFF
    return "temp=${u(25)}°C  b[23]=${u(23)}  b[26]=${u(26)}  b[27]=${u(27)}"
}
