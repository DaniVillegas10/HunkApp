package com.hunk.app

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun HomeScreen(onGoMap: () -> Unit, needPermissions: () -> Boolean, askPermissions: () -> Unit) {
    val app = HunkApp.instance
    val ctx = LocalContext.current
    val conn by app.ble.conn.collectAsState()
    val name by app.ble.deviceName.collectAsState()
    val retrying by app.ble.retrying.collectAsState()
    val missed by app.phone.missed.collectAsState()
    val unread by app.phone.unread.collectAsState()
    val live by app.trips.live.collectAsState()
    val ver by app.trips.version.collectAsState()
    var showPicker by remember { mutableStateOf(false) }
    var fwdCalls by remember { mutableStateOf(app.store.forwardCalls) }
    var fwdMsgs by remember { mutableStateOf(app.store.forwardMessages) }
    var handlebar by remember { mutableStateOf(app.store.handlebar) }

    fun connect() {
        if (needPermissions()) { askPermissions(); return }
        if (app.store.deviceAddress == null) { showPicker = true; return }
        HunkService.start(ctx)
        app.ble.connectSaved()
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(Modifier.padding(horizontal = 4.dp)) {
                Text("HUNK 250R", color = C.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Tu moto", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = C.text)
            }
        }

        // ---- Tarjeta principal de conexión ----
        item {
            val ready = conn == Conn.READY
            val busy = conn == Conn.CONNECTING || conn == Conn.HANDSHAKE
            val tint = if (ready) C.green else if (busy) C.amber else C.muted
            val status = when (conn) {
                Conn.READY -> "Conectada"
                Conn.HANDSHAKE -> "Sincronizando…"
                Conn.CONNECTING -> if (retrying) "Buscando tu moto…" else "Conectando…"
                Conn.OFF -> "Desconectada"
            }
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF2B1608), Color(0xFF14181D), Color(0xFF0F1318))))
            ) {
                Column(Modifier.padding(22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PulseIcon(tint, busy)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(status, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.text)
                            Text(
                                name ?: "Ninguna moto elegida",
                                color = C.muted, fontSize = 13.sp, maxLines = 1
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (conn == Conn.OFF) {
                            Button(
                                onClick = { connect() }, modifier = Modifier.weight(1f).height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = C.accent)
                            ) { Icon(Icons.Rounded.Bluetooth, null); Spacer(Modifier.width(8.dp)); Text("Conectar", fontWeight = FontWeight.SemiBold) }
                        } else {
                            OutlinedButton(
                                onClick = { app.ble.disconnect(); HunkService.stop(ctx) },
                                modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(16.dp)
                            ) { Text("Desconectar") }
                        }
                        OutlinedButton(
                            onClick = { showPicker = true }, modifier = Modifier.height(50.dp),
                            shape = RoundedCornerShape(16.dp)
                        ) { Icon(Icons.Rounded.SwapHoriz, null); Spacer(Modifier.width(6.dp)); Text("Cambiar") }
                    }
                }
            }
        }

        // ---- Viaje en curso / resumen ----
        item {
            val l = live
            if (l != null) {
                Panel(color = C.surface2) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(Icons.Rounded.Speed, C.teal)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Viaje en curso", fontWeight = FontWeight.SemiBold)
                            Text("${fmtDist(l.distanceM)} · máx ${l.maxKmh.toInt()} km/h", color = C.muted, fontSize = 13.sp)
                        }
                        Text("${l.kmh.toInt()}", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = C.teal)
                        Text(" km/h", color = C.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 14.dp))
                    }
                }
            }
        }

        // ---- Funciones del tablero ----
        item { SectionLabel("En el tablero") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile(Icons.Rounded.Phone, "Llamadas", if (fwdCalls) "Activas" else "Apagadas", C.green,
                    Modifier.weight(1f), checked = fwdCalls,
                    onChecked = { fwdCalls = it; app.store.forwardCalls = it })
                Tile(Icons.Rounded.Message, "Mensajes sin leer", "$unread", C.teal,
                    Modifier.weight(1f), checked = fwdMsgs,
                    onChecked = { fwdMsgs = it; app.store.forwardMessages = it })
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile(Icons.Rounded.PhoneMissed, "Perdidas · toca para limpiar", "$missed", C.red,
                    Modifier.weight(1f), onClick = { app.phone.resetMissed() })
                Tile(Icons.Rounded.SportsMotorsports, "Botones del manubrio", if (handlebar) "Activos" else "Apagados", C.accent,
                    Modifier.weight(1f), checked = handlebar,
                    onChecked = { handlebar = it; app.store.handlebar = it })
            }
        }

        // ---- Estacionamiento ----
        item {
            val parking = remember(ver, conn) { app.store.parking }
            if (parking != null) {
                SectionLabel("Estacionamiento")
                Spacer(Modifier.height(6.dp))
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(Icons.Rounded.LocalParking, C.amber, 46)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Tu moto quedó aquí", fontWeight = FontWeight.SemiBold)
                            Text(ago(parking.time), color = C.muted, fontSize = 13.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                app.nav.requested.value = Place("Mi moto", parking.lat, parking.lon)
                                onGoMap()
                            },
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = C.surface2, contentColor = C.text)
                        ) { Icon(Icons.Rounded.Navigation, null); Spacer(Modifier.width(6.dp)); Text("Cómo llegar") }
                        OutlinedButton(onClick = { app.store.parking = null; app.trips.version.value++ }, shape = RoundedCornerShape(14.dp)) {
                            Text("Borrar")
                        }
                    }
                }
            }
        }
    }

    if (showPicker) {
        DevicePicker(
            onDismiss = { showPicker = false },
            onPick = { d ->
                showPicker = false
                if (needPermissions()) { askPermissions(); return@DevicePicker }
                HunkService.start(ctx)
                app.ble.connect(d.address, d.name)
            }
        )
    }
}

@Composable
private fun PulseIcon(tint: Color, pulsing: Boolean) {
    val t = rememberInfiniteTransition(label = "pulse")
    val s by t.animateFloat(1f, 1.45f, infiniteRepeatable(tween(1100), RepeatMode.Restart), label = "s")
    val a by t.animateFloat(0.5f, 0f, infiniteRepeatable(tween(1100), RepeatMode.Restart), label = "a")
    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
        if (pulsing) Box(Modifier.size(60.dp).scale(s).alpha(a).clip(CircleShape).background(tint))
        Box(Modifier.size(60.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.TwoWheeler, null, tint = tint, modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
fun DevicePicker(onDismiss: () -> Unit, onPick: (FoundDevice) -> Unit) {
    val ctx = LocalContext.current
    val ble = HunkApp.instance.ble
    var filter by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(ble.bonded()) }
    val scanning by ble.scanning.collectAsState()
    val found by ble.found.collectAsState()

    DisposableEffect(Unit) { onDispose { ble.stopScan() } }

    val all = (list + found.values.filter { f -> list.none { it.address == f.address } })
        .filter { filter.isBlank() || (it.name ?: "").contains(filter, true) || it.address.contains(filter, true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.surface,
        title = { Text("Elige tu moto", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    filter, { filter = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Buscar por nombre o dirección") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    shape = RoundedCornerShape(14.dp)
                )
                Text(
                    "Vinculados: ${list.size}  ·  Si no aparece, vincúlala en Ajustes › Bluetooth del teléfono.",
                    color = C.muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp)
                )
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(all, key = { it.address }) { d ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(d) }
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconBadge(Icons.Rounded.Bluetooth, if (d.tipo == "BLE" || d.tipo == "dual") C.teal else C.muted, 36)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(d.name ?: "(sin nombre)", fontWeight = FontWeight.Medium)
                                Text("${d.address} · ${d.tipo}", color = C.muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ if (scanning) ble.stopScan() else ble.startScan() }) { Text(if (scanning) "Detener búsqueda" else "Buscar cerca") }
        },
        dismissButton = {
            Row {
                TextButton({ list = ble.bonded() }) { Text("Actualizar") }
                TextButton({ ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("Ajustes BT") }
                TextButton(onDismiss) { Text("Cerrar") }
            }
        }
    )
}
