package com.hunk.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private lateinit var ble: BleController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ble = BleController(this)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface { App(ble) } } }
    }

    override fun onDestroy() { ble.disconnect(); super.onDestroy() }
}

private val permissions = if (Build.VERSION.SDK_INT >= 31)
    arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(ble: BleController) {
    val state by ble.state.collectAsState()
    val connected = state.startsWith("Conect") && !state.startsWith("Conectando")
    var granted by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = it.values.all { ok -> ok }
    }
    LaunchedEffect(Unit) { launcher.launch(permissions) }

    Scaffold(topBar = { TopAppBar(title = { Text("Hunk 250R · Explorador BLE") }) }) { pad ->
        Column(Modifier.padding(pad).padding(12.dp).fillMaxSize()) {
            Text("Estado: $state")
            Spacer(Modifier.height(8.dp))
            when {
                !granted -> Button({ launcher.launch(permissions) }) { Text("Conceder permisos Bluetooth") }
                !ble.bluetoothOn -> Text("Activa el Bluetooth del teléfono")
                connected || state.startsWith("Conectando") -> DeviceScreen(ble)
                else -> ScanScreen(ble)
            }
        }
    }
}

@Composable
fun ScanScreen(ble: BleController) {
    val devices by ble.devices.collectAsState()
    val scanning by ble.scanning.collectAsState()
    var onlyNamed by remember { mutableStateOf(false) }
    var bondedList by remember { mutableStateOf(ble.bonded()) }

    Row {
        Button({ if (scanning) ble.stopScan() else ble.startScan() }) { Text(if (scanning) "Detener" else "Escanear") }
        Spacer(Modifier.width(12.dp))
        FilterChip(onlyNamed, { onlyNamed = !onlyNamed }, label = { Text("Solo con nombre") })
    }
    var filtro by remember { mutableStateOf("") }
    OutlinedTextField(filtro, { filtro = it }, label = { Text("Filtrar por nombre o dirección") },
        singleLine = true, modifier = Modifier.fillMaxWidth())
    fun coincide(d: FoundDevice) = filtro.isBlank() ||
        (d.name ?: "").contains(filtro, ignoreCase = true) || d.address.contains(filtro, ignoreCase = true)
    val bondedShown = bondedList.filter(::coincide).sortedBy { it.name ?: "~" }

    // Todo en UNA sola lista con scroll (vinculados + escaneo)
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Vinculados: ${bondedList.size} (mostrando ${bondedShown.size})", fontSize = 12.sp)
                Spacer(Modifier.width(8.dp))
                OutlinedButton({ bondedList = ble.bonded() }) { Text("Actualizar") }
            }
        }
        items(bondedShown) { d ->
            ListItem(
                headlineContent = { Text(d.name ?: "(sin nombre)") },
                supportingContent = { Text("${d.address}   tipo: ${d.tipo}") },
                modifier = Modifier.clickable { ble.connect(d.address) }
            )
            HorizontalDivider()
        }
        item {
            Text("Encontrados por escaneo (enciende la moto):",
                fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
        items(devices.values.filter { (!onlyNamed || it.name != null) && coincide(it) }.sortedByDescending { it.rssi }) { d ->
            ListItem(
                headlineContent = { Text(d.name ?: "(sin nombre)") },
                supportingContent = { Text("${d.address}   ${d.rssi} dBm") },
                modifier = Modifier.clickable { ble.connect(d.address) }
            )
            HorizontalDivider()
        }
    }
}

@Composable
fun ColumnScope.DeviceScreen(ble: BleController) {
    val chars by ble.chars.collectAsState()
    val log by ble.log.collectAsState()
    val ctx = LocalContext.current
    var selected by remember { mutableStateOf<CharInfo?>(null) }
    var hex by remember { mutableStateOf("") }

    Row {
        OutlinedButton({ ble.disconnect() }) { Text("Desconectar") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton({
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, log.joinToString("\n"))
            }
            ctx.startActivity(Intent.createChooser(send, "Exportar registro"))
        }) { Text("Exportar log") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton({ ble.clearLog() }) { Text("Limpiar") }
    }

    Row(Modifier.padding(top = 4.dp)) {
        Button({ ble.heroHandshake() }) { Text("Handshake Hero (como la app oficial)") }
    }
    Row {
        OutlinedButton({ ble.subscribeAll() }) { Text("Suscribir a todo") }
    }
    var msg by remember { mutableStateOf("2Prueba") }
    Row(Modifier.padding(top = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        OutlinedTextField(msg, { msg = it }, label = { Text("Mensaje (se envuelve en \\n…\\n)") },
            singleLine = true, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Button({ ble.sendText(msg) }) { Text("Enviar") }
    }
    Row {
        OutlinedButton({ msg = "2Prueba" }) { Text("Llamada") }
        Spacer(Modifier.width(6.dp))
        OutlinedButton({ msg = "503" }) { Text("Perdidas") }
        Spacer(Modifier.width(6.dp))
        OutlinedButton({ msg = "603" }) { Text("SMS") }
    }
    Text("Características (toca una):", modifier = Modifier.padding(top = 8.dp))
    LazyColumn(Modifier.weight(1f)) {
        items(chars) { c ->
            ListItem(
                headlineContent = { Text(c.char.uuid.toString(), fontSize = 12.sp, fontFamily = FontFamily.Monospace) },
                supportingContent = { Text("svc ${c.service.toString().take(8)}…  ${c.props}", fontSize = 11.sp) },
                colors = if (c == selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                else ListItemDefaults.colors(),
                modifier = Modifier.clickable { selected = c }
            )
        }
    }

    selected?.let { c ->
        Row {
            if (c.canRead) OutlinedButton({ ble.read(c) }) { Text("Leer") }
            Spacer(Modifier.width(8.dp))
            if (c.canNotify) OutlinedButton({ ble.subscribe(c) }) { Text("Suscribir") }
        }
        if (c.canWrite) Row {
            OutlinedTextField(hex, { hex = it }, label = { Text("Hex (ej. 01 FF)") }, singleLine = true,
                modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Button({ hex.hexToBytes()?.let { ble.write(c, it) } }) { Text("Enviar") }
        }
    }

    Text("Registro:", modifier = Modifier.padding(top = 8.dp))
    SelectionContainer(Modifier.weight(1f)) {
        LazyColumn(reverseLayout = true) {
            items(log.asReversed()) { Text(it, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
        }
    }
}
