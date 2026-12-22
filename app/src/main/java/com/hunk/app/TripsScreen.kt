package com.hunk.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos

@Composable
fun TripsScreen() {
    val app = HunkApp.instance
    val ver by app.trips.version.collectAsState()
    var local by remember { mutableIntStateOf(0) }
    val trips = remember(ver, local) { app.store.trips() }
    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm", Locale("es", "MX")) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(Modifier.padding(horizontal = 4.dp)) {
                Text("HISTORIAL", color = C.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Viajes", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = C.text)
            }
        }
        item {
            val total = trips.sumOf { it.distanceM }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile(Icons.Rounded.Route, "Recorrido total", fmtDist(total), C.accent, Modifier.weight(1f))
                Tile(Icons.Rounded.History, "Viajes guardados", "${trips.size}", C.teal, Modifier.weight(1f))
            }
        }
        if (trips.isEmpty()) {
            item {
                Panel {
                    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        IconBadge(Icons.Rounded.TwoWheeler, C.muted, 56)
                        Spacer(Modifier.height(12.dp))
                        Text("Aún no hay viajes", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Se graban solos cuando sales con la moto conectada y aparecen aquí al apagarla.",
                            color = C.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        }
        items(trips, key = { it.id }) { t ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(84.dp).background(C.surface2, RoundedCornerShape(16.dp))) { RouteSketch(t.points) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(fmt.format(Date(t.start)).replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.SemiBold)
                        Text("${fmtDist(t.distanceM)} · ${fmtDur(t.durationMs / 1000.0)}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.accent)
                        Text("Prom ${t.avgKmh.toInt()} km/h · máx ${t.maxKmh.toInt()} km/h", color = C.muted, fontSize = 12.sp)
                    }
                    IconButton({ app.store.deleteTrip(t.id); local++ }) { Icon(Icons.Rounded.Delete, null, tint = C.muted) }
                }
            }
        }
    }
}

@Composable
private fun RouteSketch(points: List<Pt>) {
    Canvas(Modifier.fillMaxSize().padding(10.dp)) {
        if (points.size < 2) return@Canvas
        val minLat = points.minOf { it.lat }; val maxLat = points.maxOf { it.lat }
        val minLon = points.minOf { it.lon }; val maxLon = points.maxOf { it.lon }
        val kx = cos(Math.toRadians((minLat + maxLat) / 2))
        val w = ((maxLon - minLon) * kx).coerceAtLeast(1e-6)
        val h = (maxLat - minLat).coerceAtLeast(1e-6)
        val s = minOf(size.width / w, size.height / h).toFloat()
        val ox = (size.width - (w * s).toFloat()) / 2
        val oy = (size.height - (h * s).toFloat()) / 2
        fun map(p: Pt) = Offset(ox + ((p.lon - minLon) * kx * s).toFloat(), oy + ((maxLat - p.lat) * s).toFloat())
        val path = Path()
        points.forEachIndexed { i, p -> val o = map(p); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        drawPath(path, C.accent, style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(C.green, 7f, map(points.first()))
        drawCircle(C.red, 7f, map(points.last()))
    }
}
