package com.ridelink.ui

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.data.RideStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Raw packet log — for verifying the protocol on real hardware (e.g. the unknown byte 23). */
@Composable
fun LogScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val packets by RideStore.packets.collectAsStateWithLifecycle()
    val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    Column(modifier.fillMaxSize().padding(12.dp)) {
        Button(onClick = {
            val text = packets.joinToString("\n") { "${fmt.format(Date(it.time))} ${if (it.outgoing) "TX" else "RX"} ${it.hex}  ${it.note}" }
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share log"))
        }, modifier = Modifier.fillMaxWidth()) { Text("Share log") }
        LazyColumn {
            items(packets) { p ->
                Text(
                    "${fmt.format(Date(p.time))} ${if (p.outgoing) "→" else "←"} ${p.note}\n${p.hex}",
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                    color = if (p.outgoing) Color(0xFF90CAF9) else Color(0xFFA5D6A7),
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
        }
    }
}
