package com.hunk.app

import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyRow
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun Maneuver.icon(): ImageVector = when (this) {
    Maneuver.TURN_LEFT -> Icons.Rounded.TurnLeft
    Maneuver.TURN_RIGHT -> Icons.Rounded.TurnRight
    Maneuver.SLIGHT_LEFT, Maneuver.KEEP_LEFT -> Icons.Rounded.TurnSlightLeft
    Maneuver.SLIGHT_RIGHT, Maneuver.KEEP_RIGHT -> Icons.Rounded.TurnSlightRight
    Maneuver.SHARP_LEFT -> Icons.Rounded.TurnSharpLeft
    Maneuver.SHARP_RIGHT -> Icons.Rounded.TurnSharpRight
    Maneuver.STRAIGHT -> Icons.Rounded.Straight
    Maneuver.MERGE -> Icons.Rounded.Merge
    Maneuver.RAMP_LEFT -> Icons.Rounded.RampLeft
    Maneuver.RAMP_RIGHT -> Icons.Rounded.RampRight
    Maneuver.ROUNDABOUT_LEFT -> Icons.Rounded.RoundaboutLeft
    Maneuver.ROUNDABOUT_RIGHT -> Icons.Rounded.RoundaboutRight
    Maneuver.UTURN_LEFT -> Icons.Rounded.UTurnLeft
    Maneuver.UTURN_RIGHT -> Icons.Rounded.UTurnRight
    Maneuver.FORK_LEFT -> Icons.Rounded.ForkLeft
    Maneuver.FORK_RIGHT -> Icons.Rounded.ForkRight
    Maneuver.ARRIVE -> Icons.Rounded.Flag
    Maneuver.WRONG_ROUTE -> Icons.Rounded.Warning
    Maneuver.FERRY -> Icons.Rounded.DirectionsBoat
}

@Composable
fun MapScreen() {
    val app = HunkApp.instance
    val nav by app.nav.state.collectAsState()
    val preview by app.nav.preview.collectAsState()
    val fix by app.gps.fix.collectAsState()
    val requested by app.nav.requested.collectAsState()
    val conn by app.ble.conn.collectAsState()
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var follow by remember { mutableStateOf(true) }
    var recenter by remember { mutableIntStateOf(0) }
    var favTick by remember { mutableIntStateOf(0) }

    // Mantener presionado un punto del mapa => calcular el viaje hasta ahí.
    val onLongPress: (Pt) -> Unit = { pt ->
        if (!nav.active) {
            results = emptyList(); msg = null; query = ""
            app.nav.planTo(Place("Punto seleccionado", pt.lat, pt.lon))
            scope.launch {
                try {
                    val n = Routing.reverse(pt)
                    if (n.isNotBlank()) app.nav.renamePreview(pt.lat, pt.lon, n)
                } catch (e: Exception) { }
            }
        }
    }

    DisposableEffect(Unit) {
        app.gps.acquire("map")
        onDispose { app.gps.release("map") }
    }
    LaunchedEffect(requested) {
        requested?.let { app.nav.planTo(it); app.nav.requested.value = null }
    }
    LaunchedEffect(nav.active) { if (nav.active) follow = true }

    fun search() {
        if (query.isBlank()) return
        scope.launch {
            searching = true; msg = null
            try {
                results = Routing.search(query.trim(), fix?.pt)
                if (results.isEmpty()) msg = "Sin resultados para “$query”"
            } catch (e: Exception) { msg = "No se pudo buscar (¿hay internet?)" }
            searching = false
        }
    }

    val route = if (nav.active) nav.route else preview?.route
    val dest = if (nav.active) nav.dest else preview?.dest

    Box(Modifier.fillMaxSize()) {
        OsmMap(
            Modifier.fillMaxSize(), route, dest, fix,
            follow = follow && (nav.active || preview == null && fix != null && recenter > 0),
            recenter = recenter, navigating = nav.active, onPan = { follow = false }, onLongPress = onLongPress,
            progIdx = if (nav.active) nav.idx else 0, snap = if (nav.active) nav.snap else null
        )

        // ---------- Buscador ----------
        if (!nav.active && preview == null) {
            Column(Modifier.align(Alignment.TopCenter).padding(12.dp)) {
                Surface(shape = RoundedCornerShape(20.dp), color = C.surface, tonalElevation = 6.dp, shadowElevation = 8.dp) {
                    OutlinedTextField(
                        query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("¿A dónde vamos?") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = C.muted) },
                        trailingIcon = {
                            if (searching) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = C.accent)
                            else if (query.isNotEmpty()) IconButton({ query = ""; results = emptyList(); msg = null }) { Icon(Icons.Rounded.Close, null) }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() }),
                        shape = RoundedCornerShape(20.dp),
                        colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = C.line, focusedBorderColor = C.accent)
                    )
                }
                msg?.let {
                    Spacer(Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(14.dp), color = C.surface2) {
                        Text(it, Modifier.padding(12.dp), color = C.amber, fontSize = 13.sp)
                    }
                }
                if (results.isEmpty() && query.isBlank()) {
                    val favs = remember(favTick) { app.store.favorites() }
                    val parking = remember(favTick) { app.store.parking }
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (parking != null) item {
                            AssistChip(
                                onClick = { app.nav.planTo(Place("Mi moto", parking.lat, parking.lon)) },
                                label = { Text("Mi moto") },
                                leadingIcon = { Icon(Icons.Rounded.LocalParking, null, Modifier.size(18.dp), tint = C.amber) },
                                colors = AssistChipDefaults.assistChipColors(containerColor = C.surface)
                            )
                        }
                        items(favs) { f ->
                            AssistChip(
                                onClick = { app.nav.planTo(f) },
                                label = { Text(f.title, maxLines = 1) },
                                leadingIcon = { Icon(Icons.Rounded.Star, null, Modifier.size(18.dp), tint = C.amber) },
                                colors = AssistChipDefaults.assistChipColors(containerColor = C.surface)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(14.dp), color = C.surface.copy(alpha = 0.92f)) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.TouchApp, null, Modifier.size(18.dp), tint = C.accent)
                            Spacer(Modifier.width(8.dp))
                            Text("Mantén presionado en el mapa para elegir un punto", color = C.muted, fontSize = 12.sp)
                        }
                    }
                }
                if (results.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(20.dp), color = C.surface, shadowElevation = 8.dp) {
                        LazyColumn(Modifier.heightIn(max = 300.dp)) {
                            items(results) { p ->
                                Row(
                                    Modifier.fillMaxWidth().clickable {
                                        results = emptyList(); query = ""; app.nav.planTo(p)
                                    }.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconBadge(Icons.Rounded.Place, C.accent, 36)
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(p.subtitle, color = C.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                HorizontalDivider(color = C.line)
                            }
                        }
                    }
                }
            }
        }

        // ---------- Panel de navegación ----------
        if (nav.active) {
            val step = nav.step
            Surface(
                Modifier.align(Alignment.TopCenter).padding(12.dp).fillMaxWidth(),
                shape = RoundedCornerShape(24.dp), color = C.surface, shadowElevation = 10.dp
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(68.dp).clip(RoundedCornerShape(20.dp)).background(C.accent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (nav.rerouting) Icons.Rounded.Sync else (step?.m ?: Maneuver.STRAIGHT).icon(),
                            null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(42.dp)
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (nav.arrived) "Llegaste" else if (nav.rerouting) "Recalculando…" else fmtDist(nav.toNext),
                            fontSize = 30.sp, fontWeight = FontWeight.Bold, color = C.text
                        )
                        Text(
                            if (nav.arrived) "Has llegado a tu destino" else step?.text ?: "",
                            color = C.muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Surface(
                Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth(),
                shape = RoundedCornerShape(24.dp), color = C.surface, shadowElevation = 10.dp
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Stat("Llegada", SimpleDateFormat("HH:mm", Locale.US).format(Date(nav.etaMs)))
                        Stat("Restante", fmtDist(nav.remaining))
                        Stat("Tiempo", fmtDur(((nav.etaMs - System.currentTimeMillis()) / 1000.0).coerceAtLeast(0.0)))
                        Stat("Velocidad", "${nav.kmh.toInt()} km/h")
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Bluetooth, null, Modifier.size(16.dp),
                            tint = if (conn == Conn.READY) C.green else C.muted
                        )
                        Text(
                            if (conn == Conn.READY) "  Mostrando en el tablero" else "  Moto no conectada",
                            color = if (conn == Conn.READY) C.green else C.muted, fontSize = 12.sp, modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { app.nav.stop() }, shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = C.red)
                        ) { Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(6.dp)); Text("Terminar") }
                    }
                }
            }
        }

        // ---------- Vista previa de ruta ----------
        preview?.let { p ->
            Surface(
                Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp), color = C.surface, shadowElevation = 12.dp
            ) {
                Column(Modifier.padding(20.dp)) {
                    val isFav = remember(p.dest, favTick) { app.store.isFavorite(p.dest) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.dest.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (p.dest.subtitle.isNotBlank())
                                Text(p.dest.subtitle, color = C.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton({ app.store.toggleFavorite(p.dest); favTick++ }) {
                            Icon(if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorito", tint = if (isFav) C.amber else C.muted)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    when {
                        p.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = C.accent)
                            Spacer(Modifier.width(12.dp)); Text("Calculando ruta…", color = C.muted)
                        }
                        p.error != null -> Text(p.error, color = C.amber, fontSize = 13.sp)
                        p.route != null -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                                Stat("Distancia", fmtDist(p.route.distance))
                                Stat("Tiempo", fmtDur(p.route.duration))
                            }
                            if (conn != Conn.READY) {
                                Spacer(Modifier.height(8.dp))
                                Text("La moto no está conectada: la ruta se verá solo en el teléfono.", color = C.amber, fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton({ app.nav.cancelPreview() }, shape = RoundedCornerShape(16.dp), modifier = Modifier.height(50.dp)) { Text("Cancelar") }
                        Button(
                            onClick = { app.nav.start() }, enabled = p.route != null,
                            modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = C.accent)
                        ) { Icon(Icons.Rounded.Navigation, null); Spacer(Modifier.width(8.dp)); Text("Iniciar", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }

        // ---------- Botón recentrar ----------
        if (preview == null) {
            SmallFloatingActionButton(
                onClick = { follow = true; recenter++ },
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = if (nav.active) 168.dp else 24.dp),
                containerColor = C.surface, contentColor = if (follow) C.accent else C.text
            ) { Icon(Icons.Rounded.MyLocation, null) }
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.text)
        Text(label, fontSize = 11.sp, color = C.muted)
    }
}

@Composable
private fun OsmMap(
    modifier: Modifier, route: Route?, dest: Place?, me: Fix?,
    follow: Boolean, recenter: Int, navigating: Boolean, onPan: () -> Unit, onLongPress: (Pt) -> Unit,
    progIdx: Int = 0, snap: Pt? = null
) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val panCallback by rememberUpdatedState(onPan)
    val longCallback by rememberUpdatedState(onLongPress)
    val events = remember {
        MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?) = false
            override fun longPressHelper(p: GeoPoint?): Boolean {
                if (p != null) longCallback(Pt(p.latitude, p.longitude))
                return true
            }
        })
    }

    val map = remember {
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            overlayManager.tilesOverlay.setColorFilter(TilesOverlay.INVERT_COLORS)
            controller.setZoom(15.0)
            isTilesScaledToDpi = true
            setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_MOVE) panCallback(); false }
        }
    }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) map.onResume()
            if (e == Lifecycle.Event.ON_PAUSE) map.onPause()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); map.onPause(); map.onDetach() }
    }

    val line = remember(route) {
        route?.let { r ->
            Polyline(map).apply {
                setPoints(r.pts.map { GeoPoint(it.lat, it.lon) })
                outlinePaint.color = AColor.parseColor("#FF6B1A")
                outlinePaint.strokeWidth = 18f
                outlinePaint.strokeCap = Paint.Cap.ROUND
            }
        }
    }
    val destMarker = remember(dest) {
        dest?.let {
            Marker(map).apply {
                position = GeoPoint(it.lat, it.lon); title = it.title
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
        }
    }
    val dot = remember {
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL; setColor(AColor.parseColor("#2DD4BF")); setSize(46, 46)
            setStroke(8, AColor.WHITE)
        }
    }

    // Ajustar la vista a la ruta al previsualizar; centrar en mi posición al inicio.
    LaunchedEffect(route, navigating) {
        if (route != null && !navigating) {
            map.post {
                try {
                    map.zoomToBoundingBox(BoundingBox.fromGeoPoints(route.pts.map { GeoPoint(it.lat, it.lon) }), true, 160)
                } catch (e: Exception) { }
            }
        }
    }
    LaunchedEffect(navigating) { if (navigating) map.controller.setZoom(17.5) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(me != null, recenter) {
        if (me != null && (first || recenter > 0)) {
            map.controller.animateTo(GeoPoint(me.lat, me.lon))
            if (first) map.controller.setZoom(16.0)
            first = false
        }
    }

    AndroidView(factory = { map }, modifier = modifier, update = { m ->
        m.overlays.clear()
        m.overlays.add(events)
        line?.let { l ->
            // Como en Google Maps: la línea se va recortando conforme avanzas
            if (navigating && route != null) {
                val pts = ArrayList<GeoPoint>(maxOf(2, route.pts.size - progIdx))
                snap?.let { pts.add(GeoPoint(it.lat, it.lon)) }
                for (i in (progIdx + 1) until route.pts.size) pts.add(GeoPoint(route.pts[i].lat, route.pts[i].lon))
                if (pts.size >= 2) l.setPoints(pts)
            }
            m.overlays.add(l)
        }
        destMarker?.let { m.overlays.add(it) }
        me?.let { f ->
            m.overlays.add(Marker(m).apply {
                position = GeoPoint(f.lat, f.lon); icon = dot
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setInfoWindow(null)
            })
            if (follow) {
                m.controller.animateTo(GeoPoint(f.lat, f.lon))
                m.mapOrientation = if (navigating && f.speed > 2f) -f.bearing else 0f
            }
        }
        m.invalidate()
    })
}
