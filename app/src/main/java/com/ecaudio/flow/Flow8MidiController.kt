package com.ecaudio.flow

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.os.Handler
import android.os.Looper
import java.io.Closeable

/**
 * FLOW 8 USB-MIDI transport.
 *
 * The mixer exposes MIDI control input but does not provide MIDI feedback.
 * Therefore this class intentionally sends only CC and Program Change messages.
 */
class Flow8MidiController(
    context: Context,
    private val onStatus: (String) -> Unit
) : Closeable {
    private val manager = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var device: MidiDevice? = null
    private var input: MidiInputPort? = null
    private var opening = false
    private var closed = false

    private val callback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) {
            if (!isConnected() && !opening) connectBestAvailable()
        }

        override fun onDeviceRemoved(info: MidiDeviceInfo) {
            if (device?.info?.id == info.id) {
                closeCurrent()
                onStatus("USB MIDI desconectado")
            }
        }
    }

    init {
        manager?.registerDeviceCallback(callback, mainHandler)
    }

    fun isConnected(): Boolean = input != null

    fun connectBestAvailable() {
        if (closed || manager == null) {
            onStatus("MIDI USB no disponible en este dispositivo Android")
            return
        }
        if (isConnected() || opening) return

        val usbDevices = manager.devices.filter { info ->
            info.type == MidiDeviceInfo.TYPE_USB && info.inputPortCount > 0
        }
        if (usbDevices.isEmpty()) {
            onStatus("Conecta la FLOW 8 por USB OTG; no se detectó entrada MIDI")
            return
        }

        val selected = usbDevices.firstOrNull { info ->
            val props = info.properties
            val name = props.getString(MidiDeviceInfo.PROPERTY_NAME).orEmpty()
            val product = props.getString(MidiDeviceInfo.PROPERTY_PRODUCT).orEmpty()
            val manufacturer = props.getString(MidiDeviceInfo.PROPERTY_MANUFACTURER).orEmpty()
            "$name $product $manufacturer".contains("FLOW 8", ignoreCase = true)
        } ?: if (usbDevices.size == 1) usbDevices.first() else {
            onStatus("Hay varios dispositivos MIDI USB; no se seleccionó ninguno automáticamente")
            return
        }

        opening = true
        onStatus("Abriendo MIDI USB: ${deviceName(selected)}…")
        manager.openDevice(selected, { opened ->
            opening = false
            if (closed) {
                opened?.close()
                return@openDevice
            }
            if (opened == null) {
                onStatus("Android no pudo abrir el dispositivo MIDI USB")
                return@openDevice
            }
            val port = (0 until selected.inputPortCount)
                .asSequence()
                .mapNotNull { opened.openInputPort(it) }
                .firstOrNull()
            if (port == null) {
                opened.close()
                onStatus("No se pudo abrir el puerto MIDI de entrada")
                return@openDevice
            }
            device = opened
            input = port
            onStatus("MIDI USB conectado · solo envío (sin retorno MIDI)")
        }, mainHandler)
    }

    private fun deviceName(info: MidiDeviceInfo): String {
        val p = info.properties
        return p.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: p.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
            ?: "FLOW 8"
    }

    fun sendControlChange(channel: Int, controller: Int, value: Int): Boolean {
        if (channel !in 1..16 || controller !in 0..127 || value !in 0..127) return false
        val port = input ?: return false
        val bytes = byteArrayOf((0xB0 or (channel - 1)).toByte(), controller.toByte(), value.toByte())
        return try {
            port.send(bytes, 0, bytes.size)
            true
        } catch (_: Exception) {
            onStatus("Error enviando MIDI CC")
            false
        }
    }

    fun sendProgramChange(channel: Int, programZeroBased: Int): Boolean {
        if (channel !in 1..16 || programZeroBased !in 0..127) return false
        val port = input ?: return false
        val bytes = byteArrayOf((0xC0 or (channel - 1)).toByte(), programZeroBased.toByte())
        return try {
            port.send(bytes, 0, bytes.size)
            true
        } catch (_: Exception) {
            onStatus("Error enviando MIDI Program Change")
            false
        }
    }

    private fun closeCurrent() {
        try { input?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        input = null
        device = null
    }

    override fun close() {
        if (closed) return
        closed = true
        try { manager?.unregisterDeviceCallback(callback) } catch (_: Exception) {}
        closeCurrent()
    }
}
