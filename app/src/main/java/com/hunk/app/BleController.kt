package com.hunk.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.*

enum class Conn { OFF, CONNECTING, HANDSHAKE, READY }

data class FoundDevice(val address: String, val name: String?, val rssi: Int = 0, val tipo: String = "")

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }

/**
 * Conexión BLE con el tablero de la Hunk 250R: handshake de la app oficial, cola de envío
 * (un write a la vez), reconexión automática y registro de diagnóstico.
 */
@SuppressLint("MissingPermission")
class BleController(context: Context, private val store: Store) {
    companion object {
        val SERVICE: UUID = UUID.fromString("e837d9a2-9c49-4493-9547-8e6918a59ca8")
        val TX: UUID = UUID.fromString("b792a4bb-db87-436a-9066-db63c5fb3f00")          // moto -> teléfono
        val RX: UUID = UUID.fromString("64aecb40-849a-44f1-934f-addc4b316423")          // teléfono -> moto
        val TX_CREDITS: UUID = UUID.fromString("36e8614b-2ded-45c1-9ad3-c9f59a01f21e")
        val RX_CREDITS: UUID = UUID.fromString("f535dd6e-7975-4abd-9719-491e38a81179")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private class Item(val key: String?, val data: ByteArray, val target: UUID = RX)

    private val app = context.applicationContext
    private val adapter: BluetoothAdapter? =
        (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val main = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    val conn = MutableStateFlow(Conn.OFF)
    val deviceName = MutableStateFlow(store.deviceName)
    /** Verdadero mientras reintenta conectar tras una desconexión. */
    val retrying = MutableStateFlow(false)
    val log = MutableStateFlow<List<String>>(emptyList())
    /** Mensajes que llegan de la moto (botones del manubrio). */
    val incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 32)
    val found = MutableStateFlow<Map<String, FoundDevice>>(emptyMap())
    val scanning = MutableStateFlow(false)

    val bluetoothOn get() = adapter?.isEnabled == true

    private var gatt: BluetoothGatt? = null
    private var wantAddress: String? = null
    private var retryCount = 0
    private var step = 0

    private val queue = ArrayDeque<Item>()
    private var busy = false
    private var token = 0

    private fun addLog(msg: String) {
        log.update { (it + "${timeFmt.format(Date())}  $msg").takeLast(400) }
    }

    fun clearLog() { log.value = emptyList() }

    // ---------- Dispositivos ----------
    fun bonded(): List<FoundDevice> = try {
        adapter?.bondedDevices?.map {
            val tipo = when (it.type) {
                BluetoothDevice.DEVICE_TYPE_CLASSIC -> "clásico"
                BluetoothDevice.DEVICE_TYPE_LE -> "BLE"
                BluetoothDevice.DEVICE_TYPE_DUAL -> "dual"
                else -> "?"
            }
            FoundDevice(it.address, it.name, 0, tipo)
        }?.sortedBy { it.name ?: "~" } ?: emptyList()
    } catch (e: SecurityException) { emptyList() }

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            val d = FoundDevice(r.device.address, r.device.name ?: r.scanRecord?.deviceName, r.rssi, "BLE")
            found.update { it + (d.address to d) }
        }
        override fun onScanFailed(errorCode: Int) { scanning.value = false }
    }

    fun startScan() {
        val s = adapter?.bluetoothLeScanner ?: return
        found.value = emptyMap()
        try { s.startScan(scanCb); scanning.value = true } catch (e: SecurityException) { /* sin permiso */ }
    }

    fun stopScan() {
        if (!scanning.value) return
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (e: SecurityException) { }
        scanning.value = false
    }

    // ---------- Conexión ----------
    fun connect(address: String, name: String?) {
        stopScan()
        wantAddress = address
        store.deviceAddress = address
        store.deviceName = name
        deviceName.value = name
        retryCount = 0
        main.removeCallbacks(retryRunnable)
        open(auto = false)
    }

    fun connectSaved() { store.deviceAddress?.let { connect(it, store.deviceName) } }

    fun disconnect() {
        wantAddress = null
        main.removeCallbacks(retryRunnable)
        retrying.value = false
        val g = gatt
        if (g == null) { conn.value = Conn.OFF; return }
        try { g.disconnect() } catch (e: SecurityException) { }
        main.postDelayed({ if (wantAddress == null) { closeGatt(); conn.value = Conn.OFF } }, 700)
    }

    private fun open(auto: Boolean) {
        val addr = wantAddress ?: return
        val dev = try { adapter?.getRemoteDevice(addr) } catch (e: IllegalArgumentException) { null } ?: return
        closeGatt()
        conn.value = Conn.CONNECTING
        addLog("Conectando a $addr${if (auto) " (modo espera)" else ""}")
        gatt = try {
            dev.connectGatt(app, auto, cb, BluetoothDevice.TRANSPORT_AUTO)
        } catch (e: SecurityException) { conn.value = Conn.OFF; null }
    }

    private fun closeGatt() {
        try { gatt?.close() } catch (e: Exception) { }
        gatt = null
    }

    private val retryRunnable = Runnable {
        if (wantAddress == null || gatt != null) return@Runnable
        if (adapter?.isEnabled != true) { scheduleRetry(); return@Runnable }
        open(auto = retryCount > 1)
    }

    private fun scheduleRetry() {
        retryCount++
        retrying.value = true
        main.postDelayed(retryRunnable, if (retryCount < 3) 2000L else 5000L)
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (gatt == null) gatt = g
            else if (g !== gatt) { try { g.close() } catch (e: Exception) { }; return }

            if (newState == BluetoothProfile.STATE_CONNECTED) {
                addLog("Conectado (status=$status)")
                conn.value = Conn.HANDSHAKE
                retrying.value = false
                main.postDelayed({ if (gatt === g) try { g.discoverServices() } catch (e: SecurityException) { } }, 300)
            } else {
                addLog("Desconectado (status=$status)")
                closeGatt()
                synchronized(queue) { queue.clear(); busy = false }
                step = 0
                conn.value = Conn.OFF
                if (wantAddress != null) scheduleRetry()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(SERVICE)
            if (status != 0 || svc == null) {
                addLog("Servicio Hero no encontrado (status=$status). ¿Es la moto correcta?")
                wantAddress = null
                try { g.disconnect() } catch (e: SecurityException) { }
                return
            }
            addLog("Servicios OK. Handshake…")
            step = 1
            if (!g.requestMtu(65)) { step = 2; enable(TX_CREDITS, indicate = true) }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            addLog("MTU = $mtu")
            if (step == 1) { step = 2; enable(TX_CREDITS, indicate = true) }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status != 0) { addLog("Fallo al suscribirse (status=$status)"); try { g.disconnect() } catch (e: SecurityException) { }; return }
            val u = d.characteristic.uuid
            if (step == 2 && u == TX_CREDITS) { step = 3; enable(TX, indicate = false) }
            else if (step == 3 && u == TX) {
                step = 4
                writeRaw(RX_CREDITS, byteArrayOf(0x0A), noResponse = false)
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            when (c.uuid) {
                RX -> { synchronized(queue) { busy = false }; pump() }
                RX_CREDITS -> if (status == 0 && step == 4) {
                    step = 5
                    retryCount = 0
                    conn.value = Conn.READY
                    addLog("Moto lista ✔")
                } else if (status != 0) addLog("Fallo al enviar créditos (status=$status)")
                else if (step >= 5) { synchronized(queue) { busy = false }; pump() }   // créditos de reposición ya enviados
            }
        }

        // Android 13+
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            handleNotify(c.uuid, value)

        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) c.value?.let { handleNotify(c.uuid, it) }
        }
    }

    private fun handleNotify(uuid: UUID, value: ByteArray) {
        if (uuid == TX) {
            addLog("◀ ${value.toHex()}")
            incoming.tryEmit(value)
            // Control de flujo por créditos: cada mensaje de la moto gasta uno de los 10 iniciales;
            // se reponen para que la moto siga mandando botones (si no, tras ~10 pulsaciones deja de enviar).
            grantCredits(1)
        }
        // TX_CREDITS: la moto devuelve créditos tras cada mensaje; el envío ya está serializado.
    }

    private fun ch(u: UUID) = gatt?.getService(SERVICE)?.getCharacteristic(u)

    private fun enable(u: UUID, indicate: Boolean): Boolean {
        val g = gatt ?: return false
        val c = ch(u) ?: return false
        val d = c.getDescriptor(CCCD) ?: return false
        return try {
            g.setCharacteristicNotification(c, true)
            val v = if (indicate) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothStatusCodes.SUCCESS
            else @Suppress("DEPRECATION") run { d.value = v; g.writeDescriptor(d) }
        } catch (e: SecurityException) { false }
    }

    private fun writeRaw(u: UUID, data: ByteArray, noResponse: Boolean): Boolean {
        val g = gatt ?: return false
        val c = ch(u) ?: return false
        val type = if (noResponse && c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return try {
            if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS
            else @Suppress("DEPRECATION") run { c.writeType = type; c.value = data; g.writeCharacteristic(c) }
        } catch (e: SecurityException) { false }
    }

    // ---------- Envío a la moto ----------
    /** Encola un mensaje. Con [key], reemplaza cualquier mensaje pendiente con la misma clave. */
    fun send(data: ByteArray, key: String? = null): Boolean {
        if (conn.value != Conn.READY) return false
        synchronized(queue) {
            if (key != null) queue.removeIf { it.key == key }
            queue.addLast(Item(key, data))
            while (queue.size > 20) queue.pollFirst()
        }
        pump()
        return true
    }

    /** Da [n] créditos a la moto para que pueda seguir enviando (va por la misma cola de escritura). */
    private fun grantCredits(n: Int) {
        if (conn.value != Conn.READY) return
        synchronized(queue) { queue.addLast(Item(null, byteArrayOf(n.toByte()), RX_CREDITS)) }
        pump()
    }

    /** Envío para diagnóstico: "\n" + texto + "\n". */
    fun sendText(text: String): Boolean {
        addLog("▶ ${text.replace("\n", "⏎")}")
        return send(("\n" + text + "\n").toByteArray(Charsets.UTF_8))
    }

    private fun pump() {
        val item = synchronized(queue) {
            if (busy) null else queue.pollFirst()?.also { busy = true; token++ }
        } ?: return
        val my = token
        if (!writeRaw(item.target, item.data, noResponse = item.target == RX)) {
            synchronized(queue) { busy = false }
            main.post { pump() }
            return
        }
        // Si no llega confirmación, liberar la cola para no bloquearse.
        main.postDelayed({
            val stuck = synchronized(queue) { if (busy && token == my) { busy = false; true } else false }
            if (stuck) pump()
        }, 1500)
    }
}
