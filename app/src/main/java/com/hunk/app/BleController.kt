package com.hunk.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.*

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }

fun String.hexToBytes(): ByteArray? {
    val clean = replace(Regex("[^0-9A-Fa-f]"), "")
    if (clean.isEmpty() || clean.length % 2 != 0) return null
    return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

data class FoundDevice(val address: String, val name: String?, val rssi: Int, val tipo: String = "")

data class CharInfo(val service: UUID, val char: BluetoothGattCharacteristic) {
    val props: String
        get() {
            val p = char.properties
            return buildList {
                if (p and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("READ")
                if (p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("WRITE")
                if (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("WRITE_NR")
                if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("NOTIFY")
                if (p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("INDICATE")
            }.joinToString(" ")
        }
    val canRead get() = char.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0
    val canWrite get() = char.properties and
            (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
    val canNotify get() = char.properties and
            (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
}

/**
 * Capa BLE mínima y "tonta": escanea, conecta, lista servicios y permite leer / escribir /
 * suscribirse, registrando TODO en [log]. Sirve para descubrir el protocolo de la moto.
 */
@SuppressLint("MissingPermission")
class BleController(context: Context) {
    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private var gatt: BluetoothGatt? = null
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    val devices = MutableStateFlow<Map<String, FoundDevice>>(emptyMap())
    val scanning = MutableStateFlow(false)
    val state = MutableStateFlow("Desconectado")
    val chars = MutableStateFlow<List<CharInfo>>(emptyList())
    val log = MutableStateFlow<List<String>>(emptyList())

    val bluetoothOn get() = adapter?.isEnabled == true

    private fun addLog(msg: String) {
        log.value = log.value + "${timeFmt.format(Date())}  $msg"
    }

    fun clearLog() { log.value = emptyList() }

    /** Dispositivos ya vinculados en los ajustes del teléfono (no necesitan escaneo). */
    fun bonded(): List<FoundDevice> = try {
        adapter?.bondedDevices?.map {
            val tipo = when (it.type) {
                BluetoothDevice.DEVICE_TYPE_CLASSIC -> "clásico"
                BluetoothDevice.DEVICE_TYPE_LE -> "BLE"
                BluetoothDevice.DEVICE_TYPE_DUAL -> "dual"
                else -> "desconocido"
            }
            FoundDevice(it.address, it.name, 0, tipo)
        } ?: emptyList()
    } catch (e: SecurityException) { emptyList() }

    // ---------- Escaneo ----------
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            val d = FoundDevice(r.device.address, r.device.name ?: r.scanRecord?.deviceName, r.rssi)
            devices.value = devices.value + (d.address to d)
        }
        override fun onScanFailed(errorCode: Int) { addLog("Escaneo falló: $errorCode"); scanning.value = false }
    }

    fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: return
        devices.value = emptyMap()
        scanner.startScan(scanCb)
        scanning.value = true
    }

    fun stopScan() {
        if (!scanning.value) return
        adapter?.bluetoothLeScanner?.stopScan(scanCb)
        scanning.value = false
    }

    // ---------- Conexión ----------
    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                state.value = "Conectado, descubriendo servicios…"
                addLog("Conectado (status=$status)")
                g.discoverServices()
            } else {
                state.value = "Desconectado"
                addLog("Desconectado (status=$status)")
                chars.value = emptyList()
                g.close()
                if (gatt === g) gatt = null
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val list = g.services.flatMap { s -> s.characteristics.map { CharInfo(s.uuid, it) } }
            chars.value = list
            state.value = "Conectado (${g.services.size} servicios)"
            addLog("Servicios descubiertos: ${g.services.size}, características: ${list.size}")
            list.forEach { addLog("  ${it.service} / ${it.char.uuid}  [${it.props}]") }
        }

        // Android 13+
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            addLog("READ ${c.uuid} = ${value.toHex()} (status=$status)")
        }
        @Deprecated("API < 33")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) addLog("READ ${c.uuid} = ${c.value?.toHex()} (status=$status)")
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            addLog("NOTIFY ${c.uuid} = ${value.toHex()}")
        }
        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) addLog("NOTIFY ${c.uuid} = ${c.value?.toHex()}")
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            addLog("WRITE ${c.uuid} status=$status")
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            addLog("Suscripción ${d.characteristic.uuid} status=$status")
            nextSubscription()
            if (heroStep == 2 && d.characteristic.uuid == HERO_TX_CREDITS) {
                heroStep = 3
                findChar(HERO_TX)?.let { subscribe(it) }
            } else if (heroStep == 3 && d.characteristic.uuid == HERO_TX) {
                heroStep = 4
                findChar(HERO_RX_CREDITS)?.let { write(it, byteArrayOf(0x0A)) }
                addLog("Handshake Hero completo: créditos enviados (0x0A). Esperando datos de la moto…")
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            addLog("MTU = $mtu (status=$status)")
            if (heroStep == 1) {
                heroStep = 2
                findChar(HERO_TX_CREDITS)?.let { subscribe(it) }
            }
        }
    }

    fun connect(address: String) {
        stopScan()
        val device = adapter?.getRemoteDevice(address) ?: return
        state.value = "Conectando…"
        addLog("Conectando a $address")
        gatt = device.connectGatt(appContext, false, gattCb, BluetoothDevice.TRANSPORT_AUTO)
    }

    fun disconnect() { gatt?.disconnect() }

    // ---------- Operaciones ----------
    fun read(c: CharInfo) { gatt?.readCharacteristic(c.char) }

    // ---------- Handshake de la app oficial (Hero Global) ----------
    // Orden: MTU 65 -> INDICATE en TX_CREDITS -> NOTIFY en TX -> escribir 0x0A en RX_CREDITS
    private val HERO_TX = UUID.fromString("b792a4bb-db87-436a-9066-db63c5fb3f00")
    private val HERO_RX = UUID.fromString("64aecb40-849a-44f1-934f-addc4b316423")
    private val HERO_TX_CREDITS = UUID.fromString("36e8614b-2ded-45c1-9ad3-c9f59a01f21e")
    private val HERO_RX_CREDITS = UUID.fromString("f535dd6e-7975-4abd-9719-491e38a81179")
    private var heroStep = 0

    private fun findChar(u: UUID) = chars.value.firstOrNull { it.char.uuid == u }

    fun heroHandshake() {
        val g = gatt ?: return
        heroStep = 1
        addLog("Iniciando handshake Hero: requestMtu(65)")
        g.requestMtu(65)
    }

    /** Mensaje de texto del protocolo Hero: "\n" + texto + "\n" (UTF-8). */
    fun sendText(text: String) = sendToBike(("\n" + text + "\n").toByteArray(Charsets.UTF_8))

    /** Envía bytes al canal de comandos (RX) de la moto, una vez hecho el handshake. */
    fun sendToBike(data: ByteArray) { findChar(HERO_RX)?.let { write(it, data) } }

    private val pending = ArrayDeque<CharInfo>()

    private fun nextSubscription() { pending.pollFirst()?.let { c -> subscribe(c) } }

    /** Se suscribe en cola a todas las características NOTIFY/INDICATE. */
    fun subscribeAll() {
        pending.clear()
        pending.addAll(chars.value.filter { it.canNotify })
        nextSubscription()
    }

    fun subscribe(c: CharInfo) {
        val g = gatt ?: return
        g.setCharacteristicNotification(c.char, true)
        val cccd = c.char.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")) ?: run {
            addLog("Sin descriptor CCCD en ${c.char.uuid}"); nextSubscription(); return
        }
        val value = if (c.char.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(cccd, value)
        else { @Suppress("DEPRECATION") run { cccd.value = value; g.writeDescriptor(cccd) } }
    }

    fun write(c: CharInfo, data: ByteArray) {
        val g = gatt ?: return
        val type = if (c.char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        addLog("TX ${c.char.uuid} = ${data.toHex()}")
        if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c.char, data, type)
        else @Suppress("DEPRECATION") run { c.char.writeType = type; c.char.value = data; g.writeCharacteristic(c.char) }
    }
}
