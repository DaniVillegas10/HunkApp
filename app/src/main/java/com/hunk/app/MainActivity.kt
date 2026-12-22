package com.hunk.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { HunkTheme { AppRoot() } }
    }
}

private data class TabDef(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
fun AppRoot() {
    val app = HunkApp.instance
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var permTick by remember { mutableIntStateOf(0) }
    val requested by app.nav.requested.collectAsState()
    val preview by app.nav.preview.collectAsState()
    val navState by app.nav.state.collectAsState()

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permTick++
        app.gps.retryIfNeeded()
    }
    val ask = { launcher.launch(Perms.runtime().toTypedArray()) }

    // Pedir permisos la primera vez y conectar sola a la moto guardada.
    LaunchedEffect(Unit) {
        if (!Perms.btOk(ctx) || !Perms.has(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION)) ask()
        else if (app.store.autoConnect && app.store.deviceAddress != null &&
            app.ble.conn.value == Conn.OFF && app.ble.bluetoothOn
        ) {
            HunkService.start(ctx)
            app.ble.connectSaved()
        }
    }
    // Ir al mapa cuando se pide una ruta o hay navegación.
    LaunchedEffect(requested, preview != null, navState.active) {
        if (requested != null || preview != null || navState.active) tab = 1
    }

    val tabs = listOf(
        TabDef("Moto", Icons.Rounded.TwoWheeler),
        TabDef("Mapa", Icons.Rounded.Map),
        TabDef("Viajes", Icons.Rounded.Route),
        TabDef("Ajustes", Icons.Rounded.Settings)
    )

    Scaffold(
        containerColor = C.bg,
        bottomBar = {
            NavigationBar(containerColor = C.surface, tonalElevation = 0.dp) {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = C.accent, selectedTextColor = C.accent,
                            indicatorColor = C.accentDark, unselectedIconColor = C.muted, unselectedTextColor = C.muted
                        )
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).statusBarsPadding()) {
            when (tab) {
                0 -> HomeScreen(onGoMap = { tab = 1 }, needPermissions = { !Perms.btOk(ctx) }, askPermissions = { ask() })
                1 -> MapScreen()
                2 -> TripsScreen()
                else -> SettingsScreen(askPermissions = { ask() }, permTick = permTick)
            }
        }
    }
}
