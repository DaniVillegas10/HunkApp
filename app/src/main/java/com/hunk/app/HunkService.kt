package com.hunk.app

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

/** Servicio en primer plano: mantiene viva la conexión con la moto con la app cerrada. */
class HunkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("conn", "Conexión con la moto", NotificationManager.IMPORTANCE_LOW)
        )
        startFg(build("Iniciando…"))
        val app = HunkApp.instance
        scope.launch {
            app.ble.conn.collect { c ->
                val text = when (c) {
                    Conn.READY -> "Conectada a ${app.ble.deviceName.value ?: "tu moto"}"
                    Conn.OFF -> "Desconectada"
                    else -> if (app.ble.retrying.value) "Buscando tu moto…" else "Conectando…"
                }
                nm.notify(1, build(text))
            }
        }
    }

    private fun startFg(n: Notification) {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (fine) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        try {
            ServiceCompat.startForeground(this, 1, n, if (Build.VERSION.SDK_INT >= 29) type else 0)
        } catch (e: Exception) {
            stopSelf()
        }
    }

    private fun build(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, "conn")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Hunk 250R")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, HunkService::class.java))
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, HunkService::class.java)) }
    }
}
