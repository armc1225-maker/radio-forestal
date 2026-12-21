package com.bitchat.android.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// Radio Forestal: mensajes rápidos de campo y botón de ubicación sobre el chat de bitchat.

private val QUICK_MESSAGES = listOf(
    "✅ Todo bien",
    "🚶 En camino",
    "📍 Llegué al punto",
    "⏳ Espera",
    "⚠️ Peligro",
    "🆘 Necesito apoyo"
)

@Composable
fun ForestalQuickBar(onSend: (String) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            ForestalChip("📍 Mi ubicación") {
                val text = forestalLocationText(ctx)
                if (text != null) onSend(text)
            }
        }
        items(QUICK_MESSAGES) { q ->
            ForestalChip(q) { onSend(q) }
        }
    }
}

@Composable
private fun ForestalChip(label: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Última ubicación conocida del teléfono como texto, o null (y un aviso) si no hay. */
fun forestalLocationText(ctx: Context): String? {
    val fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fine && !coarse) {
        Toast.makeText(ctx, "Activa el permiso de ubicación para compartirla", Toast.LENGTH_LONG).show()
        return null
    }
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    var best: Location? = null
    if (lm != null) {
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            val l: Location? = try {
                lm.getLastKnownLocation(provider)
            } catch (e: Exception) {
                null
            }
            if (l != null && (best == null || l.time > best.time)) best = l
        }
    }
    val loc = best
    if (loc == null) {
        Toast.makeText(ctx, "Todavía no hay ubicación. Activa el GPS y espera unos segundos.", Toast.LENGTH_LONG).show()
        return null
    }
    val ageMin = (System.currentTimeMillis() - loc.time) / 60000
    val coords = String.format(Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude)
    val acc = if (loc.hasAccuracy()) " (±${loc.accuracy.toInt()} m)" else ""
    val age = if (ageMin >= 2) " · hace $ageMin min" else ""
    return "📍 $coords$acc$age"
}
