package com.hunk.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

object Perms {
    fun runtime(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_CONNECT) }
        add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.READ_PHONE_STATE); add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.READ_CONTACTS); add(Manifest.permission.ANSWER_PHONE_CALLS)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun has(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    fun btOk(c: Context) =
        if (Build.VERSION.SDK_INT >= 31) has(c, Manifest.permission.BLUETOOTH_CONNECT) && has(c, Manifest.permission.BLUETOOTH_SCAN)
        else true

    fun notifAccess(c: Context) = NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName)
}

@Composable
fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o) }
    }
    return tick
}

@Composable
fun SettingsScreen(askPermissions: () -> Unit, permTick: Int) {
    val app = HunkApp.instance
    val ctx = LocalContext.current
    val resume = rememberResumeTick()
    var autoConnect by remember { mutableStateOf(app.store.autoConnect) }
    var autoTrips by remember { mutableStateOf(app.store.autoTrips) }
    var showDiag by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(Modifier.padding(horizontal = 4.dp)) {
                Text("CONFIGURACIÓN", color = C.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Ajustes", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = C.text)
            }
        }

        item { SectionLabel("Permisos") }
        item {
            val rows = remember(permTick, resume) {
                listOf(
                    Triple("Bluetooth", "Conectar con la moto", Perms.btOk(ctx)),
                    Triple("Ubicación", "Mapa, viajes y estacionamiento", Perms.has(ctx, Manifest.permission.ACCESS_FINE_LOCATION)),
                    Triple("Teléfono", "Llamadas hacia el tablero", Perms.has(ctx, Manifest.permission.READ_PHONE_STATE)),
                    Triple("Registro de llamadas", "Mostrar el número que llama", Perms.has(ctx, Manifest.permission.READ_CALL_LOG)),
                    Triple("Contactos", "Mostrar el nombre de quien llama", Perms.has(ctx, Manifest.permission.READ_CONTACTS)),
                    Triple("Contestar llamadas", "Botones del manubrio", Perms.has(ctx, Manifest.permission.ANSWER_PHONE_CALLS)),
                    Triple("Acceso a notificaciones", "Contar mensajes sin leer", Perms.notifAccess(ctx))
                )
            }
            Panel {
                rows.forEachIndexed { i, (t, d, ok) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(if (ok) Icons.Rounded.Check else Icons.Rounded.Close, if (ok) C.green else C.amber, 32)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t, fontWeight = FontWeight.Medium)
                            Text(d, color = C.muted, fontSize = 12.sp)
                        }
                    }
                    if (i < rows.lastIndex) HorizontalDivider(color = C.line)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = askPermissions, shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = C.accent)
                    ) { Text("Conceder permisos") }
                    OutlinedButton(
                        onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Notificaciones") }
                }
                Spacer(Modifier.height(8.dp))
                TextButton({ ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) {
                    Text("Quitar límite de batería (recomendado)")
                }
            }
        }

        item { SectionLabel("Comportamiento") }
        item {
            Panel {
                SettingRow("Conectar al abrir la app", "Se conecta sola a la moto elegida", autoConnect) {
                    autoConnect = it; app.store.autoConnect = it
                }
                HorizontalDivider(color = C.line)
                SettingRow("Grabar viajes automáticamente", "Y guardar dónde dejaste la moto", autoTrips) {
                    autoTrips = it; app.store.autoTrips = it
                }
                HorizontalDivider(color = C.line)
                var fwdMusic by remember { mutableStateOf(app.store.forwardMusic) }
                SettingRow("Mostrar la música en el tablero", "Título y artista de Spotify u otra app", fwdMusic) {
                    fwdMusic = it; app.store.forwardMusic = it
                }
            }
        }

        item { SectionLabel("Personalización") }
        item {
            var owner by remember { mutableStateOf(app.store.ownerName) }
            var onCluster by remember { mutableStateOf(app.store.nameOnCluster) }
            var alertSec by remember { mutableIntStateOf(app.store.alertSeconds) }
            Panel {
                OutlinedTextField(
                    owner, { owner = it.take(18); app.store.ownerName = owner },
                    label = { Text("Tu nombre o apodo (máx. 18)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)
                )
                Text("También aparece pequeño arriba en la app, junto a HUNK 250R.", color = C.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(6.dp))
                SettingRow("Mostrar mi nombre en el tablero", "Pequeño, cuando no suena música ni hay ruta", onCluster) {
                    onCluster = it; app.store.nameOnCluster = it; if (it) app.music.push(true)
                }
                var msgMode by remember { mutableIntStateOf(app.store.messageMode) }
                Text("Mensajes en el tablero", color = C.muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(msgMode == 1, { msgMode = 1; app.store.messageMode = 1 }, label = { Text("En música") })
                    FilterChip(msgMode == 0, { msgMode = 0; app.store.messageMode = 0 }, label = { Text("Solo ícono") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(msgMode == 2, { msgMode = 2; app.store.messageMode = 2 }, label = { Text("Como llamada") })
                    FilterChip(msgMode == 3, { msgMode = 3; app.store.messageMode = 3 }, label = { Text("Aviso (experimental)") })
                }
                Text(
                    "En música: quién escribe y el texto se desplazan en la pantalla de música (sin logo de llamada); " +
                            "solo se ve si el tablero está en esa pantalla. Como llamada: sale sobre cualquier pantalla pero con el " +
                            "dibujo de llamada. Experimental: como llamada pero en estado de reposo, para probar si el tablero omite el logo.",
                    color = C.muted, fontSize = 12.sp
                )
                Spacer(Modifier.height(6.dp))
                Text("Duración del aviso en el tablero", color = C.muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 8, 12, 20).forEach { s ->
                        FilterChip(alertSec == s, { alertSec = s; app.store.alertSeconds = s }, label = { Text("$s s") })
                    }
                }
                Text("Pasado ese tiempo el tablero vuelve a la ruta o a la música.", color = C.muted, fontSize = 12.sp)
            }
        }

        item { SectionLabel("Botones del manubrio") }
        item {
            val learning by app.phone.learning.collectAsState()
            var trig by remember { mutableIntStateOf(app.store.volTrigger) }
            var vsec by remember { mutableIntStateOf(app.store.volSeconds) }
            val last by app.phone.lastBikeEvent.collectAsState()
            Panel {
                Text("Modo volumen", fontWeight = FontWeight.Medium)
                Text(
                    "Con música, mantén 3 s (o toca dos veces) el botón del círculo o play/pausa y entra al modo volumen. " +
                            "Siguiente y anterior suben y bajan el volumen; sale solo o con el botón de atrás.",
                    color = C.muted, fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (trig == 0) "Botón que lo activa: círculo o play/pausa (automático)" else "Botón que lo activa: código $trig",
                    color = C.text, fontSize = 13.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        { if (learning) app.phone.learning.value = false else app.phone.startLearning() },
                        shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = C.accent)
                    ) { Text(if (learning) "Presiona el botón en la moto…" else "Aprender botón") }
                    if (trig != 0) OutlinedButton({ app.store.volTrigger = 0; trig = 0 }, shape = RoundedCornerShape(12.dp)) { Text("Automático") }
                }
                if (learning) Text("Presiona ahora, en la moto, el botón que quieras usar.", color = C.amber, fontSize = 12.sp)
                else if (last != null) Text("Último: $last", color = C.muted, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                Text("El modo volumen termina solo tras", color = C.muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3, 5, 8).forEach { s ->
                        FilterChip(vsec == s, { vsec = s; app.store.volSeconds = s }, label = { Text("$s s") })
                    }
                }
            }
        }

        item { SectionLabel("Tipo de tablero") }
        item {
            var music by remember { mutableStateOf(app.store.clusterMusic) }
            Panel {
                Text(
                    "Cambia el formato de la navegación y de las llamadas. Si en el tablero ves solo la hora de llegada " +
                            "o algo incompleto, prueba el otro tipo (abajo, en Diagnóstico, hay botones de prueba).",
                    color = C.muted, fontSize = 12.sp
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(music, { music = true; app.store.clusterMusic = true }, label = { Text("Con música") })
                    FilterChip(!music, { music = false; app.store.clusterMusic = false }, label = { Text("Estándar") })
                }
            }
        }

        item { SectionLabel("Kilometraje y servicio") }
        item {
            var odo by remember { mutableStateOf("%.0f".format(app.store.odometerM / 1000)) }
            var interval by remember { mutableIntStateOf(app.store.serviceIntervalKm) }
            Panel {
                OutlinedTextField(
                    odo, { v ->
                        odo = v.filter { it.isDigit() }.take(7)
                        odo.toDoubleOrNull()?.let { app.store.odometerM = it * 1000 }
                    },
                    label = { Text("Kilometraje actual (km)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text("Servicio cada", color = C.muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1000, 2000, 3000, 5000).forEach { km ->
                        FilterChip(interval == km, { interval = km; app.store.serviceIntervalKm = km }, label = { Text("$km km") })
                    }
                }
            }
        }

        item { SectionLabel("Avanzado") }
        item {
            Panel(onClick = { showDiag = !showDiag }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Rounded.Terminal, C.muted, 36)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Diagnóstico", fontWeight = FontWeight.Medium)
                        Text("Registro Bluetooth y mensajes de prueba", color = C.muted, fontSize = 12.sp)
                    }
                    Icon(if (showDiag) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = C.muted)
                }
            }
        }
        if (showDiag) item { Diagnostics() }

        item {
            Text(
                "Datos de mapas © OpenStreetMap · Rutas por OSRM · Búsqueda por Nominatim. " +
                        "Proyecto personal no afiliado a Hero MotoCorp.",
                color = C.muted, fontSize = 11.sp, modifier = Modifier.padding(8.dp)
            )
        }
    }
}

@Composable
private fun SettingRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(sub, color = C.muted, fontSize = 12.sp)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = C.accent, checkedThumbColor = androidx.compose.ui.graphics.Color.White))
    }
}

@Composable
private fun Diagnostics() {
    val app = HunkApp.instance
    val ctx = LocalContext.current
    val log by app.ble.log.collectAsState()
    var msg by remember { mutableStateOf("2Prueba") }
    // Repite el paquete cada segundo durante 12 s (la app oficial reenvía la navegación sin parar).
    fun hold(pkt: ByteArray, key: String) {
        app.scope.launch { repeat(12) { app.ble.send(pkt, key); kotlinx.coroutines.delay(1000) } }
    }

    Panel(color = C.surface2) {
        Text("Enviar mensaje (se envuelve en \\n … \\n)", color = C.muted, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(msg, { msg = it }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp))
            Spacer(Modifier.width(8.dp))
            Button({ app.ble.sendText(msg) }, shape = RoundedCornerShape(12.dp)) { Text("Enviar") }
        }
        Spacer(Modifier.height(8.dp))
        Text("Llamadas", color = C.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ app.ble.send(Cluster.incoming("Prueba")) }, { Text("Tipo 2") })
            AssistChip({ app.ble.send(Cluster.incomingMusic("Prueba")) }, { Text("Tipo 7 (música)") })
            AssistChip({ app.ble.send(Cluster.noCall()) }, { Text("Colgar") })
        }
        Text("Navegación (giro a la izquierda en 250 m)", color = C.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ hold(Cluster.nav(Maneuver.TURN_LEFT, 800.0, 14, 35, 1, false, music = false), "t") }, { Text("Estándar 12 s") })
            AssistChip({ hold(Cluster.nav(Maneuver.TURN_LEFT, 800.0, 14, 35, 1, false, music = true, street = "Avenida Prueba"), "t") }, { Text("Música 12 s") })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ app.ble.send(Cluster.nav(Maneuver.ROUNDABOUT_RIGHT, 1500.0, 14, 35, 2, false, music = app.store.clusterMusic)) }, { Text("Glorieta") })
            AssistChip({ app.ble.send(Cluster.nav(Maneuver.TURN_RIGHT, 80.0, 9, 5, 1, false, music = app.store.clusterMusic)) }, { Text("Der. 80 m") })
        }
        Text("Otros", color = C.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ app.ble.send(Cluster.missed(3)) }, { Text("Perdidas 3") })
            AssistChip({ app.ble.send(Cluster.unread(3)) }, { Text("SMS 3") })
            AssistChip({ app.ble.send(Cluster.music("Cancion de prueba", "Artista", true, 'g')) }, { Text("Música (sesión 0)") })
            AssistChip({ app.ble.send(Cluster.music("Cancion de prueba", "Artista", true, 'g', session = false)) }, { Text("Música (sesión 1)") })
            AssistChip({ app.music.push() }, { Text("Reenviar lo que suena") })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ app.phone.messageAlert("Prueba", "Este es un mensaje de prueba largo para ver como se desplaza") }, { Text("Aviso de mensaje") })
            AssistChip({ app.ble.send(Cluster.noticeIdle("Prueba reposo")) }, { Text("Aviso estado 0") })
            AssistChip({ app.phone.clearCluster() }, { Text("Limpiar todo") })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, log.joinToString("\n")) }
                ctx.startActivity(Intent.createChooser(i, "Exportar registro"))
            }, shape = RoundedCornerShape(12.dp)) { Text("Exportar") }
            OutlinedButton({ app.ble.clearLog() }, shape = RoundedCornerShape(12.dp)) { Text("Limpiar log") }
        }
        Spacer(Modifier.height(8.dp))
        SelectionContainer {
            Column(Modifier.heightIn(max = 260.dp)) {
                log.takeLast(60).asReversed().forEach {
                    Text(it, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = C.muted)
                }
            }
        }
    }
}
