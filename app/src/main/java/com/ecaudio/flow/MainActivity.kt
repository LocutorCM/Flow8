package com.ecaudio.flow

import android.Manifest
import android.app.Activity
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import java.util.UUID
import kotlin.random.Random

class MainActivity : Activity() {
    private val serviceId = UUID.fromString("14839ad4-8d7e-415c-9a42-167340cf2339")
    private val charId = UUID.fromString("0034594a-a8e7-4b1a-a6b1-cd5243059a57")
    private val cccdId = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private var gatt: BluetoothGatt? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private var scanner: BluetoothLeScanner? = null
    private var statusView: TextView? = null
    private var logView: TextView? = null
    private var ready = false
    private val prefs by lazy { getSharedPreferences("ec_flow", Context.MODE_PRIVATE) }
    private lateinit var clientId: ByteArray

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val saved = prefs.getString("client_id", null)
        clientId = if (saved != null) saved.split(",").map { it.toInt().toByte() }.toByteArray()
        else ByteArray(16) { Random.nextInt(0, 256).toByte() }.also {
            prefs.edit().putString("client_id", it.joinToString(",") { b -> (b.toInt() and 255).toString() }).apply()
        }
        buildUi()
        requestBlePermissions()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 28, 20, 20)
            setBackgroundColor(0xFF07111F.toInt())
        }
        root.addView(TextView(this).apply {
            text = "EC AUDIO  •  FLOW"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(0xFFEAF6FF.toInt())
        })
        statusView = TextView(this).apply {
            text = "Desconectado"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xFF36B7FF.toInt())
            setPadding(0, 14, 0, 16)
        }
        root.addView(statusView)
        root.addView(Button(this).apply {
            text = "BUSCAR FLOW 8"
            setOnClickListener { startScan() }
        })
        root.addView(Button(this).apply {
            text = "DESCONECTAR"
            setOnClickListener { closeGatt(); setStatus("Desconectado") }
        })
        root.addView(section("FADERS · VALOR BLE 0–255"))
        val strips = listOf(
            "CH 1" to 0x00, "CH 2" to 0x01, "CH 3" to 0x02, "CH 4" to 0x03,
            "CH 5/6" to 0x04, "CH 7/8" to 0x05, "USB/BT" to 0x06, "MAIN" to 0x0F
        )
        strips.forEach { (name, id) -> addFader(root, name, id) }
        root.addView(section("REGISTRO BLE"))
        logView = TextView(this).apply {
            textSize = 10f
            setTextColor(0xFF91A8BE.toInt())
            text = "Esperando conexión…"
        }
        root.addView(logView)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun section(s: String) = TextView(this).apply {
        text = s
        textSize = 12f
        setTextColor(0xFF55C5FF.toInt())
        setPadding(0, 18, 0, 8)
    }

    private fun addFader(parent: LinearLayout, name: String, strip: Int) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 8, 14, 8)
            setBackgroundColor(0xFF101F32.toInt())
        }
        val label = TextView(this).apply {
            text = "$name  •  0"
            textSize = 13f
            setTextColor(0xFFEAF6FF.toInt())
        }
        val slider = SeekBar(this).apply {
            max = 255
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {
                    label.text = "$name  •  $value / 255"
                    if (fromUser && ready) {
                        sendFrame(byteArrayOf(0x06, 0x01, strip.toByte(), 0x0F, value.toByte()))
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val mute = Button(this).apply {
            text = "MUTE"
            setOnClickListener {
                if (!ready) {
                    appendLog("Conecta y empareja primero.")
                } else {
                    val active = tag != true
                    tag = active
                    text = if (active) "MUTED" else "MUTE"
                    sendFrame(byteArrayOf(0x08, 0x01, strip.toByte(), (if (active) 1 else 0).toByte()))
                }
            }
        }
        box.addView(label)
        box.addView(slider)
        box.addView(mute)
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = 8
        parent.addView(box, lp)
    }

    private fun requestBlePermissions() {
        val required = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 41)
    }

    private fun hasPermissions(): Boolean = if (Build.VERSION.SDK_INT >= 31) {
        checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else {
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun startScan() {
        if (!hasPermissions()) {
            requestBlePermissions()
            return
        }
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            setStatus("Activa Bluetooth")
            return
        }
        scanner = adapter.bluetoothLeScanner
        setStatus("Buscando FLOW 8 LE…")
        val filters = listOf(ScanFilter.Builder().setDeviceName("FLOW 8 LE").build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner?.startScan(filters, settings, scanCallback)
        window.decorView.postDelayed({
            try { scanner?.stopScan(scanCallback) } catch (_: Exception) {}
        }, 15000)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            if (result.device.name?.contains("FLOW 8", true) == true) {
                try { scanner?.stopScan(this) } catch (_: Exception) {}
                runOnUiThread { setStatus("FLOW 8 encontrada · conectando…") }
                result.device.connectGatt(this@MainActivity, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            }
        }
        override fun onScanFailed(errorCode: Int) {
            runOnUiThread { setStatus("Error de búsqueda: $errorCode") }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, code: Int, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                gatt = g
                runOnUiThread { setStatus("Conectado · descubriendo servicio") }
                g.discoverServices()
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                ready = false
                characteristic = null
                g.close()
                runOnUiThread { setStatus("Desconectado") }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, code: Int) {
            val ch = g.getService(serviceId)?.getCharacteristic(charId)
            if (ch == null) {
                runOnUiThread { setStatus("Servicio FLOW 8 no encontrado") }
                return
            }
            characteristic = ch
            g.setCharacteristicNotification(ch, true)
            val descriptor = ch.getDescriptor(cccdId)
            if (descriptor != null) {
                if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(descriptor)
                }
            }
            runOnUiThread {
                setStatus("BLE conectado · en la mezcladora: MENU > PAIRING > PAIR APP")
                appendLog("Enviando ID de cliente persistente para emparejar…")
            }
            sendFrame(byteArrayOf(0x39, 0x01) + clientId)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            handleNotification(value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = ch.value ?: return
            handleNotification(value)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, code: Int) {
            if (code != BluetoothGatt.GATT_SUCCESS) {
                runOnUiThread { appendLog("Error BLE write: $code") }
            }
        }
    }

    private fun handleNotification(data: ByteArray) {
        val hex = data.joinToString(" ") { "%02X".format(it.toInt() and 255) }
        runOnUiThread { appendLog("RX $hex") }
        if (data.size >= 3 && (data[0].toInt() and 255) == 0x36) {
            sendFrame(byteArrayOf(0x37, 0x01, 0x38))
            ready = true
            runOnUiThread { setStatus("Emparejado · control BLE básico activo") }
        }
    }

    private fun sendFrame(payload: ByteArray) {
        val ch = characteristic ?: return
        val checksum = (payload.sumOf { it.toInt() and 255 } and 255).toByte()
        val frame = payload + byteArrayOf(checksum)
        val g = gatt ?: return
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(ch, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
            } else {
                @Suppress("DEPRECATION")
                ch.value = frame
                @Suppress("DEPRECATION")
                ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                g.writeCharacteristic(ch)
            }
            runOnUiThread {
                appendLog("TX " + frame.joinToString(" ") { "%02X".format(it.toInt() and 255) })
            }
        } catch (e: Exception) {
            runOnUiThread { appendLog("BLE: ${e.message}") }
        }
    }

    private fun setStatus(s: String) { statusView?.text = s }
    private fun appendLog(s: String) {
        logView?.text = (logView?.text?.toString() ?: "") + "\n" + s
    }
    private fun closeGatt() {
        ready = false
        characteristic = null
        gatt?.disconnect()
        gatt?.close()
        gatt = null
    }
    override fun onDestroy() {
        closeGatt()
        super.onDestroy()
    }
}
