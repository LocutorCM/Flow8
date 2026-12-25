package com.ecaudio.flow

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.media.midi.MidiDeviceInfo
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import java.util.ArrayDeque
import java.util.UUID
import kotlin.math.*

class MainActivity : Activity() {
    private val serviceId = UUID.fromString("14839ad4-8d7e-415c-9a42-167340cf2339")
    private val charId = UUID.fromString("0034594a-a8e7-4b1a-a6b1-cd5243059a57")
    private val cccdId = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private var gatt: BluetoothGatt? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private var scanner: BluetoothLeScanner? = null
    private var statusView: TextView? = null
    private var logView: TextView? = null
    private var midiStatusView: TextView? = null
    private var midiController: Flow8MidiController? = null
    private var ready = false
    private val writeQueue = ArrayDeque<ByteArray>()
    private var writing = false
    private var selectedStrip = 0x0f
    private var selectedBusTarget = 0x0f
    private var eqValues = IntArray(9) { 64 }
    private val eqByStrip = mutableMapOf<Int, IntArray>()
    private var eqView: EqGraph? = null
    private var eqTitle: TextView? = null
    private val prefs by lazy { getSharedPreferences("ec_flow", Context.MODE_PRIVATE) }
    private lateinit var clientId: ByteArray

    private val geqHz = intArrayOf(63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    private val channelHz = intArrayOf(100, 500, 2000, 12000)
    private val eqBle = intArrayOf(0,0,2,4,6,6,10,12,14,16,18,20,22,24,26,28,30,32,34,36,38,40,42,44,46,48,50,52,54,56,58,60,62,65,67,69,71,73,75,77,79,81,83,85,87,89,91,93,95,97,99,101,103,105,107,109,111,113,113,117,119,121,123,125,127,129,131,133,133,137,139,141,143,145,147,149,151,153,155,157,157,161,163,165,167,169,171,173,175,177,179,181,183,185,187,189,192,194,196,198,200,202,204,206,208,210,212,214,216,218,220,222,224,226,228,230,232,234,236,238,238,242,244,246,248,250,252,254)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val saved = prefs.getString("client_id", null)
        clientId = if (saved != null) saved.split(",").map { it.toInt().toByte() }.toByteArray()
        else ByteArray(16) { (kotlin.random.Random.nextInt(0, 256)).toByte() }.also {
            prefs.edit().putString("client_id", it.joinToString(",") { b -> (b.toInt() and 255).toString() }).apply()
        }
        buildUi()
        midiController = Flow8MidiController(this) { message ->
            runOnUiThread { midiStatusView?.text = message; appendLog(message) }
        }
        requestBlePermissions()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(18))
            setBackgroundColor(0xFF070D16.toInt())
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("EC AUDIO", 11f, 0xFF38BDF8.toInt()))
            addView(text("FLOW", 26f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD })
            addView(text("DIGITAL MIXER", 9f, 0xFF8297AD.toInt()))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val connectBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        statusView = text("● OFFLINE", 10f, 0xFFFFB454.toInt())
        connectBox.addView(statusView)
        connectBox.addView(Button(this).apply { text = "CONECTAR"; textSize = 10f; setOnClickListener { if (ready) closeGatt() else startScan() } })
        header.addView(connectBox)
        root.addView(header)
        root.addView(section("MIXER  /  STAGE"))
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("MIXER", "STAGE", "CONFIG").forEachIndexed { i, s ->
            nav.addView(TextView(this).apply {
                text = s; gravity = Gravity.CENTER; textSize = 11f
                setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
                setBackgroundColor(if (i == 0) 0xFF164568.toInt() else 0xFF142131.toInt())
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        root.addView(nav)
        root.addView(section("BUS DE MEZCLA"))
        val buses = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("MAIN" to 0x0f, "MON 1" to 0x0a, "MON 2" to 0x0b, "FX 1" to 0x0c, "FX 2" to 0x0d).forEach { (label, target) ->
            buses.addView(Button(this).apply {
                text = label; textSize = 9f; isAllCaps = false
                setOnClickListener { selectedBusTarget = target; selectedStrip = target; appendLog("Bus seleccionado: " + label); refreshEq() }
                setTextColor(if (target == selectedBusTarget) 0xFF38BDF8.toInt() else Color.WHITE)
            }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        root.addView(buses)
        root.addView(section("CANALES  ·  FADERS"))
        root.addView(text("M = Mute   S = Solo   EQ = editar ecualización. Los faders controlan el bus seleccionado.", 10f, 0xFF91A5B9.toInt()).apply { setPadding(0, 0, 0, dp(8)) })
        val channelRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val busMasterName = when (selectedBusTarget) { 0x0a -> "MON 1"; 0x0b -> "MON 2"; 0x0c -> "FX 1"; 0x0d -> "FX 2"; else -> "MAIN" }
        val strips = listOf("CH 1" to 0x00, "CH 2" to 0x01, "CH 3" to 0x02, "CH 4" to 0x03, "CH 5/6" to 0x04, "CH 7/8" to 0x05, "USB/BT" to 0x06, busMasterName to selectedBusTarget)
        strips.forEach { (name, id) ->
            channelRow.addView(createFaderStrip(name, id), LinearLayout.LayoutParams(dp(94), dp(300)).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = true; addView(channelRow) })
        root.addView(section("ECUALIZADOR"))
        eqTitle = text("MAIN · 9 BANDAS", 13f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }
        root.addView(eqTitle)
        root.addView(text("Arrastra los puntos verticalmente para ajustar la ganancia. Las frecuencias son las que ofrece el hardware.", 10f, 0xFF91A5B9.toInt()).apply { setPadding(0, dp(4), 0, dp(8)) })
        eqView = EqGraph(this)
        root.addView(eqView, LinearLayout.LayoutParams(-1, dp(245)))
        root.addView(text("LECTURA DE BANDA  ·  Hz / dB", 10f, 0xFF38BDF8.toInt()).apply { setPadding(0, dp(10), 0, dp(5)) })
        val bandReadouts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; tag = "readouts" }
        root.addView(bandReadouts); addReadouts(bandReadouts)
        root.addView(section("PROCESAMIENTO Y CONTROL"))
        root.addView(text("Selecciona un canal con EQ en su tira. Los controles se envían directamente a la FLOW 8.", 10f, 0xFF91A5B9.toInt()))
        addAdvancedControls(root)
        root.addView(section("USB MIDI · CONTROL DIRECTO"))
        midiStatusView = text("USB MIDI no conectado · requiere cable OTG compatible", 10f, 0xFF91A5B9.toInt())
        root.addView(midiStatusView)
        root.addView(Button(this).apply {
            text = "CONECTAR FLOW 8 POR USB MIDI"; isAllCaps = false
            setOnClickListener { midiController?.connectBestAvailable() }
        })
        root.addView(text("MIDI USB permite enviar faders, mute/solo, panorama, ganancia, low cut, compresión, EQ de canal, envíos, phantom, limitador, presets FX y snapshots. No ofrece retorno MIDI de estado.", 9f, 0xFF8297AD.toInt()))
        root.addView(section("MONITOR DE CONEXIÓN BLE"))
        logView = text("Esperando conexión con FLOW 8…", 9f, 0xFF91A5B9.toInt()).apply {
            setPadding(dp(10), dp(10), dp(10), dp(10)); setBackgroundColor(0xFF0E1A28.toInt())
        }
        root.addView(logView)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun createFaderStrip(name: String, strip: Int): View {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(5), dp(8), dp(5), dp(7))
            setBackgroundColor(if (strip == selectedStrip) 0xFF183149.toInt() else 0xFF111D2A.toInt())
        }
        panel.addView(text(name, 11f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD })
        panel.addView(text(if (strip == 4 || strip == 5) "STEREO" else "INPUT", 8f, 0xFF8297AD.toInt()))
        val readout = text("−∞ dB", 10f, 0xFF65C9FF.toInt()).apply { setPadding(0, dp(5), 0, dp(3)) }
        panel.addView(readout)
        val fader = VerticalFader(this).apply {
            value = 180
            onValueChanged = { v ->
                readout.text = if (v == 0) "−∞ dB" else String.format("%+.1f dB", (v - 180) / 10f)
                midiChannelForStrip(strip)?.let { sendMidiCc(it, 7, (v * 127f / 255f).roundToInt()) }
                if (ready) sendFrame(byteArrayOf(0x06, 0x01, strip.toByte(), selectedBusTarget.toByte(), v.toByte()))
            }
        }
        panel.addView(fader, LinearLayout.LayoutParams(dp(72), 0, 1f))
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply {
            text = "M"; textSize = 10f
            setOnClickListener {
                val active = tag != true; tag = active
                setTextColor(if (active) 0xFFFF6969.toInt() else Color.WHITE)
                midiChannelForStrip(strip)?.let { sendMidiCc(it, 5, if (active) 127 else 0) }
                if (ready) sendFrame(byteArrayOf(0x08, 0x01, strip.toByte(), (if (active) 1 else 0).toByte())) else if (midiController?.isConnected() != true) appendLog("Conecta BLE o USB MIDI primero.")
            }
        }, LinearLayout.LayoutParams(0, dp(34), 1f))
        buttons.addView(Button(this).apply {
            text = "S"; textSize = 10f
            setOnClickListener {
                val active = tag != true; tag = active
                setTextColor(if (active) 0xFFFFD166.toInt() else Color.WHITE)
                midiChannelForStrip(strip)?.let { sendMidiCc(it, 6, if (active) 127 else 0) }
                if (ready) sendFrame(byteArrayOf(0x01, 0x01, strip.toByte(), (if (active) 1 else 0).toByte())) else if (midiController?.isConnected() != true) appendLog("Conecta BLE o USB MIDI primero.")
            }
        }, LinearLayout.LayoutParams(0, dp(34), 1f))
        panel.addView(buttons)
        panel.addView(Button(this).apply { text = "EQ"; textSize = 9f; setOnClickListener { selectedStrip = strip; refreshEq() } })
        return panel
    }

    inner class VerticalFader(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var value = 180
            set(v) { field = v.coerceIn(0, 255); invalidate() }
        var onValueChanged: ((Int) -> Unit)? = null
        private val topY get() = dp(10).toFloat()
        private val bottomY get() = height - dp(10).toFloat()
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            paint.color = 0xFF2B4055.toInt(); paint.strokeWidth = dp(5).toFloat(); paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(cx, topY, cx, bottomY, paint)
            for (i in 0..10) {
                val yy = topY + (bottomY - topY) * i / 10f
                paint.color = 0xFF60758A.toInt(); paint.strokeWidth = dp(if (i % 2 == 0) 2 else 1).toFloat()
                canvas.drawLine(cx - dp(14), yy, cx - dp(8), yy, paint)
            }
            val knobY = bottomY - (value / 255f) * (bottomY - topY)
            paint.color = 0xFF38BDF8.toInt(); paint.strokeWidth = dp(5).toFloat()
            canvas.drawLine(cx, knobY, cx, bottomY, paint)
            paint.color = 0xFFEAF7FF.toInt()
            canvas.drawRoundRect(cx - dp(22), knobY - dp(7), cx + dp(22), knobY + dp(7), dp(4).toFloat(), dp(4).toFloat(), paint)
            paint.color = 0xFF0A1724.toInt()
            canvas.drawRoundRect(cx - dp(3), knobY - dp(4), cx + dp(3), knobY + dp(4), dp(2).toFloat(), dp(2).toFloat(), paint)
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    value = (((bottomY - event.y) / (bottomY - topY)) * 255f).roundToInt().coerceIn(0, 255)
                    onValueChanged?.invoke(value); return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { parent?.requestDisallowInterceptTouchEvent(false); return true }
            }
            return true
        }
    }

    private fun section(s: String) = text(s, 12f, Color.rgb(65,190,255)).apply {
        setPadding(0, dp(16), 0, dp(7))
    }

    private fun addReadouts(parent: LinearLayout) {
        parent.removeAllViews()
        val hz = if (selectedStrip == 0x0f || selectedStrip == 0x0a || selectedStrip == 0x0b) geqHz else channelHz
        val count = hz.size
        for (i in 0 until count) {
            val db = if (i < eqValues.size) ((eqValues[i] - 64) * 0.25f) else 0f
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(2), dp(6), dp(2), dp(6))
                setBackgroundColor(0xFF101F32.toInt())
            }
            col.addView(text("B${i+1}", 10f, Color.rgb(65,190,255)))
            col.addView(text(String.format("%+.1f dB", db), 11f, Color.WHITE))
            col.addView(text(formatHz(hz[i]), 9f, Color.LTGRAY))
            parent.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(2),0,dp(2),0) })
        }
    }

    private fun formatHz(hz: Int) = if (hz >= 1000) "${hz/1000}k" else "${hz} Hz"
    private fun refreshEq() {
        val mainBus = isBusStrip(selectedStrip)
        val count = if (mainBus) 9 else 4
        eqValues = eqByStrip.getOrPut(selectedStrip) { IntArray(count) { 64 } }
        eqTitle?.text = "${stripName(selectedStrip)} · $count BANDAS"
        eqView?.invalidate()
        val readouts = findViewById<View>(android.R.id.content)?.let { findTag(it, "readouts") }
        if (readouts != null) addReadouts(readouts)
    }
    private fun findTag(v: android.view.View, value: String): LinearLayout? {
        if (v is LinearLayout && v.tag == value) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) findTag(v.getChildAt(i), value)?.let { return it }
        return null
    }
    private fun stripName(id: Int) = when(id) { 0 -> "CH 1";1 -> "CH 2";2 -> "CH 3";3 -> "CH 4";4 -> "CH 5/6";5 -> "CH 7/8";6 -> "USB/BT";0x0a -> "MON 1";0x0b -> "MON 2";else -> "MAIN" }

    private fun addFader(parent: LinearLayout, name: String, strip: Int) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)); setBackgroundColor(0xFF101F32.toInt()) }
        val label = text("$name  ·  0", 12f, Color.WHITE)
        val slider = SeekBar(this).apply {
            max = 255
            progress = 180
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {
                    label.text = "$name  ·  $value / 255"
                    if (fromUser && ready) sendFrame(byteArrayOf(0x06, 0x01, strip.toByte(), (if (strip == 0x0f) 0x0f else 0x0f).toByte(), value.toByte()))
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val mute = Button(this).apply {
            text = "MUTE"
            setOnClickListener {
                if (!ready) appendLog("Conecta y empareja primero.")
                else { val active = tag != true; tag = active; text = if (active) "MUTED" else "MUTE"; sendFrame(byteArrayOf(0x08,0x01,strip.toByte(),(if(active)1 else 0).toByte())) }
            }
        }
        box.addView(label); box.addView(slider); box.addView(mute)
        parent.addView(box, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(7) })
    }

    inner class EqGraph(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val labels = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(10).toFloat() }
        private var active = -1
        private fun frequencies() = if (isBusStrip(selectedStrip)) geqHz else channelHz
        private fun x(i: Int, w: Float): Float { val n = frequencies().size; return if(n==1) w/2 else dp(18) + i*(w-dp(36))/(n-1) }
        private fun y(db: Float, top: Float, bottom: Float) = top + (15f-db)/30f*(bottom-top)
        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat(); val top = dp(20).toFloat(); val bottom = height-dp(46).toFloat()
            p.color = 0xFF0C1B2D.toInt(); c.drawRoundRect(0f,0f,w,height.toFloat(),dp(14).toFloat(),dp(14).toFloat(),p)
            p.color = 0xFF233B53.toInt(); p.strokeWidth = 1f
            for (db in -15..15 step 5) { val yy=y(db.toFloat(),top,bottom); c.drawLine(dp(12).toFloat(),yy,w-dp(12),yy,p); labels.color=0xFF91A8BE.toInt(); c.drawText(if(db>0) "+$db" else "$db",dp(5).toFloat(),yy+dp(3),labels) }
            val hz=frequencies()
            val pts=ArrayList<PointF>()
            for(i in hz.indices) pts.add(PointF(x(i,w),y((eqValues.getOrElse(i){64}-64)*0.25f,top,bottom)))
            val curve=Path()
            if(pts.isNotEmpty()) { curve.moveTo(pts[0].x,pts[0].y); for(i in 1 until pts.size) curve.lineTo(pts[i].x,pts[i].y) }
            p.color=0xFF38BDF8.toInt(); p.style=Paint.Style.STROKE; p.strokeWidth=dp(2).toFloat(); c.drawPath(curve,p); p.style=Paint.Style.FILL
            pts.forEachIndexed { i,pt ->
                p.color=if(i==active) 0xFFFFFFFF.toInt() else 0xFF38BDF8.toInt()
                c.drawCircle(pt.x,pt.y,dp(7).toFloat(),p)
                p.color=0xFF07111F.toInt(); c.drawCircle(pt.x,pt.y,dp(3).toFloat(),p)
                labels.color=Color.WHITE; labels.textAlign=Paint.Align.CENTER
                val db=(eqValues.getOrElse(i){64}-64)*0.25f
                c.drawText(String.format("%+.1f dB",db),pt.x, max(top-dp(4),pt.y-dp(12)),labels)
                labels.color=0xFFB7C7D8.toInt()
                c.drawText(formatHz(hz[i]),pt.x,height-dp(25).toFloat(),labels)
            }
            labels.textAlign=Paint.Align.LEFT
            labels.color=0xFF7F9BB5.toInt()
            c.drawText("FRECUENCIA",dp(12).toFloat(),height-dp(7).toFloat(),labels)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val hz=frequencies(); val top=dp(20).toFloat(); val bottom=height-dp(46).toFloat()
            when(e.action) {
                MotionEvent.ACTION_DOWN -> {
                    active=hz.indices.minByOrNull { hypot(x(it,width.toFloat())-e.x,y((eqValues.getOrElse(it){64}-64)*0.25f,top,bottom)-e.y) } ?: -1
                    parent?.requestDisallowInterceptTouchEvent(true); return true
                }
                MotionEvent.ACTION_MOVE -> if(active>=0) {
                    val db=((15f-(e.y-top)/(bottom-top)*30f).coerceIn(-15f,15f))
                    val midi=(64+db*4).roundToInt().coerceIn(4,124)
                    if(eqValues[active]!=midi) {
                        eqValues[active]=midi; eqByStrip[selectedStrip]=eqValues.copyOf()
                        sendEqBand(active,midi)
                        if (!isBusStrip(selectedStrip) && selectedStrip in 0..6) sendMidiCc(selectedStrip + 1, active + 1, midi.coerceIn(0,127))
                        updateReadouts(); invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { active=-1; parent?.requestDisallowInterceptTouchEvent(false); invalidate(); return true }
            }
            return true
        }
    }

    private fun updateReadouts() {
        val root=findViewById<View>(android.R.id.content)?.let { findTag(it,"readouts") }
        if(root!=null) addReadouts(root)
    }
    private fun sendEqBand(index: Int, midi: Int) {
        if(!ready) return
        val mainBus=isBusStrip(selectedStrip)
        val hz=if(mainBus) geqHz[index] else channelHz[index]
        val value=eqBle[midi.coerceIn(0,127)]
        val hi=(hz shr 8).toByte(); val lo=(hz and 255).toByte()
        val payload=if(mainBus) byteArrayOf(0x03,0x01,selectedStrip.toByte(),index.toByte(),hi,lo,0x08,value.toByte())
                    else byteArrayOf(0x09,0x01,selectedStrip.toByte(),index.toByte(),hi,lo,(if(index==0||index==3)0 else 6).toByte(),value.toByte())
        sendFrame(payload)
    }


    private fun addAdvancedControls(root: LinearLayout) {
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun control(label: String, action: () -> Unit) {
            row1.addView(Button(this).apply { text = label; textSize = 9f; isAllCaps = false; setOnClickListener { action() } },
                LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
        }
        control("GAIN") { valueDialog("Preamp Gain · ${stripName(selectedStrip)}", 0, 255, 128, "Nivel") { v ->
            if (isInputStrip(selectedStrip)) {
                sendOrExplain(byteArrayOf(0x02, 0x01, selectedStrip.toByte(), v.toByte()), true)
                sendMidiCc(selectedStrip + 1, 8, (v * 127f / 255f).roundToInt())
            }
            else appendLog("Preamp Gain solo está disponible en canales de entrada.")
        } }
        control("LOW CUT") { valueDialog("Low Cut · Hz", 20, 600, 100, "Frecuencia") { hz ->
            if (isInputStrip(selectedStrip)) {
                sendOrExplain(byteArrayOf(0x04, 0x01, selectedStrip.toByte(), (hz shr 8).toByte(), (hz and 255).toByte()), true)
                sendMidiCc(selectedStrip + 1, 9, (((hz - 20) * 127f) / 580f).roundToInt().coerceIn(0,127))
            }
            else appendLog("Low Cut solo está disponible en canales de entrada.")
        } }
        control("COMP") { valueDialog("Compresor · ${stripName(selectedStrip)}", 0, 127, 0, "Cantidad") { v ->
            if (isInputStrip(selectedStrip)) {
                sendOrExplain(byteArrayOf(0x13, 0x01, selectedStrip.toByte(), v.toByte()), true)
                sendMidiCc(selectedStrip + 1, 11, v)
            }
            else appendLog("El compresor se controla por canal de entrada.")
        } }
        root.addView(row1)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun button(label: String, action: () -> Unit) {
            row2.addView(Button(this).apply { text = label; textSize = 9f; isAllCaps = false; setOnClickListener { action() } },
                LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
        }
        button("PAN") { valueDialog("Panorama · ${stripName(selectedStrip)}", 0, 127, 64, "L  ←  →  R") { v ->
            if (isInputStrip(selectedStrip)) {
                sendOrExplain(byteArrayOf(0x00, 0x01, selectedStrip.toByte(), v.toByte()), true)
                sendMidiCc(selectedStrip + 1, 10, v)
            }
            else appendLog("Panorama disponible en canales de entrada.")
        } }
        button("+48V") {
            if (selectedStrip !in 0..1) appendLog("Phantom +48V solo está disponible en MIC 1 y MIC 2.")
            else confirmToggle("Phantom +48V · ${stripName(selectedStrip)}", "Enviar alimentación phantom a esta entrada?") { enabled ->
                sendOrExplain(byteArrayOf(0x15, 0x01, selectedStrip.toByte(), (if (enabled) 1 else 0).toByte()), true)
                sendMidiCc(selectedStrip + 1, 12, if (enabled) 127 else 0)
            }
        }
        button("LIMITER") { valueDialog("Limitador · ${stripName(selectedStrip)}", 0, 127, 0, "Cantidad") { v ->
            if (isBusStrip(selectedStrip)) {
                sendOrExplain(byteArrayOf(0x14, 0x01, selectedStrip.toByte(), v.toByte()), true)
                midiChannelForStrip(selectedStrip)?.let { sendMidiCc(it, 8, v) }
            }
            else appendLog("Selecciona MAIN, MON 1 o MON 2 para ajustar el limitador.")
        } }
        root.addView(row2)
        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row3.addView(Button(this).apply {
            text = "FX PRESET"; textSize = 9f; isAllCaps = false
            setOnClickListener {
                val options = Array(32) { index -> "FX ${if (index < 16) 1 else 2} · Preset ${(index % 16) + 1}" }
                AlertDialog.Builder(this@MainActivity).setTitle("Seleccionar preset FX")
                    .setItems(options) { _, which ->
                        val fx = if (which < 16) 0x0c else 0x0d
                        sendOrExplain(byteArrayOf(0x31, 0x01, fx.toByte(), (which % 16).toByte()), true)
                        midiController?.sendProgramChange(if (which < 16) 14 else 15, which % 16)
                    }.show()
            }
        }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
        row3.addView(Button(this).apply {
            text = "SNAPSHOT"; textSize = 9f; isAllCaps = false
            setOnClickListener {
                val names = Array(16) { "Snapshot ${it + 1}" }
                AlertDialog.Builder(this@MainActivity).setTitle("Cargar snapshot")
                    .setItems(names) { _, which ->
                        sendOrExplain(byteArrayOf(0x20, 0x01, which.toByte()), true)
                        midiController?.sendProgramChange(16, which)
                    }.show()
            }
        }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
        root.addView(row3)

        val row4 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun sendButton(label: String, cc: Int) {
            row4.addView(Button(this).apply {
                text = label; textSize = 8f; isAllCaps = false
                setOnClickListener {
                    if (!isInputStrip(selectedStrip)) {
                        appendLog("Los envíos FX/MON se ajustan desde canales de entrada.")
                    } else {
                        valueDialog("$label · ${stripName(selectedStrip)}", 0, 127, 0, "Nivel MIDI") { value ->
                            sendMidiCc(selectedStrip + 1, cc, value)
                            appendLog("$label enviado por USB MIDI.")
                        }
                    }
                }
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
        }
        sendButton("MON 1", 14)
        sendButton("MON 2", 15)
        sendButton("FX 1", 16)
        sendButton("FX 2", 17)
        root.addView(row4)

        val row5 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row5.addView(Button(this).apply {
            text = "MAIN BALANCE"; textSize = 8f; isAllCaps = false
            setOnClickListener {
                if (selectedStrip != 0x0f) appendLog("Selecciona MAIN para ajustar balance.")
                else valueDialog("Balance MAIN", 0, 127, 64, "L ← Centro → R") { value ->
                    sendMidiCc(8, 10, value)
                    appendLog("Balance MAIN enviado por USB MIDI.")
                }
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
        row5.addView(Button(this).apply {
            text = "FX PARAM 1"; textSize = 8f; isAllCaps = false
            setOnClickListener {
                valueDialog("FX PARAM 1", 0, 127, 0, "Valor") { value ->
                    val fxChannel = if (selectedStrip == 0x0d) 15 else 14
                    sendMidiCc(fxChannel, 1, value)
                }
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
        row5.addView(Button(this).apply {
            text = "FX PARAM 2"; textSize = 8f; isAllCaps = false
            setOnClickListener {
                valueDialog("FX PARAM 2", 0, 127, 0, "Valor") { value ->
                    val fxChannel = if (selectedStrip == 0x0d) 15 else 14
                    sendMidiCc(fxChannel, 2, value)
                }
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
        root.addView(row5)
    }

    private fun isInputStrip(id: Int) = id in 0x00..0x06
    private fun isBusStrip(id: Int) = id in 0x0a..0x0f
    private fun midiChannelForStrip(id: Int): Int? = when (id) {
        in 0..6 -> id + 1
        0x0f -> 8
        0x0a -> 9
        0x0b -> 10
        0x0c -> 11
        0x0d -> 12
        else -> null
    }
    private fun sendMidiCc(channel: Int, controller: Int, value: Int) {
        midiController?.sendControlChange(channel, controller, value.coerceIn(0,127))
    }
    private fun sendOrExplain(payload: ByteArray, midiEquivalentAvailable: Boolean = false) {
        if (ready) sendFrame(payload)
        else if (!midiEquivalentAvailable || midiController?.isConnected() != true)
            appendLog("Este comando requiere BLE o un control MIDI USB compatible.")
    }
    private fun valueDialog(title: String, min: Int, max: Int, initial: Int, caption: String, onApply: (Int) -> Unit) {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(12), dp(22), dp(4)) }
        val valueLabel = text("$caption: $initial", 14f, Color.WHITE)
        val slider = SeekBar(this).apply { this.max = max - min; progress = (initial - min).coerceIn(0, max - min) }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) { valueLabel.text = "$caption: ${progress + min}" }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        layout.addView(valueLabel); layout.addView(slider)
        AlertDialog.Builder(this).setTitle(title).setView(layout).setNegativeButton("CANCELAR", null)
            .setPositiveButton("ENVIAR") { _, _ -> onApply(slider.progress + min) }.show()
    }
    private fun confirmToggle(title: String, message: String, onApply: (Boolean) -> Unit) {
        val dialog = AlertDialog.Builder(this).setTitle(title).setMessage(
            "$message\\n\\nPor seguridad, mantén pulsado ACTIVAR durante 2 segundos."
        ).setNegativeButton("CANCELAR", null)
            .setPositiveButton("MANTENER 2 s PARA ACTIVAR", null)
            .setNeutralButton("DESACTIVAR") { _, _ -> onApply(false) }
            .create()
        dialog.setOnShowListener {
            val activate = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            activate.setOnClickListener { /* La activación se gestiona por pulsación sostenida. */ }
            var downAt = 0L
            activate.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downAt = SystemClock.elapsedRealtime()
                        activate.text = "MANTÉN…"
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val heldMs = SystemClock.elapsedRealtime() - downAt
                        activate.text = "MANTENER 2 s PARA ACTIVAR"
                        if (heldMs >= 2000L) {
                            onApply(true)
                            dialog.dismiss()
                        } else {
                            Toast.makeText(this, "Mantén pulsado 2 segundos para activar +48 V.", Toast.LENGTH_SHORT).show()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        downAt = 0L
                        activate.text = "MANTENER 2 s PARA ACTIVAR"
                        true
                    }
                    else -> true
                }
            }
        }
        dialog.show()
    }

    private fun requestBlePermissions() {
        val required=if(Build.VERSION.SDK_INT>=31) arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        val missing=required.filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
        if(missing.isNotEmpty()) requestPermissions(missing.toTypedArray(),41)
    }
    private fun hasPermissions()=if(Build.VERSION.SDK_INT>=31) checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED else checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED

    private fun startScan() {
        if(!hasPermissions()) { requestBlePermissions(); return }
        val adapter=(getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if(adapter==null || !adapter.isEnabled) { setStatus("Activa Bluetooth"); return }
        scanner=adapter.bluetoothLeScanner; setStatus("Buscando FLOW 8 LE…")
        val settings=ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner?.startScan(null,settings,scanCallback)
        window.decorView.postDelayed({ try { scanner?.stopScan(scanCallback) } catch(_:Exception){}; if(!ready) setStatus("Búsqueda finalizada · intenta de nuevo") },15000)
    }
    private val scanCallback=object: ScanCallback() {
        override fun onScanResult(type:Int,result:ScanResult) {
            val name=try { result.device.name ?: result.scanRecord?.deviceName ?: "" } catch(_:SecurityException){""}
            if(name.contains("FLOW 8",true)) {
                try { scanner?.stopScan(this) } catch(_:Exception){}
                runOnUiThread { setStatus("FLOW 8 encontrada · conectando…") }
                result.device.connectGatt(this@MainActivity,false,gattCallback,BluetoothDevice.TRANSPORT_LE)
            }
        }
        override fun onScanFailed(errorCode:Int) { runOnUiThread { setStatus("Error de búsqueda: $errorCode") } }
    }

    private val gattCallback=object: BluetoothGattCallback() {
        override fun onConnectionStateChange(g:BluetoothGatt,code:Int,state:Int) {
            if(state==BluetoothProfile.STATE_CONNECTED) { gatt=g; runOnUiThread { setStatus("Conectado · preparando BLE") }; g.discoverServices() }
            else if(state==BluetoothProfile.STATE_DISCONNECTED) { ready=false; characteristic=null; writeQueue.clear(); writing=false; g.close(); runOnUiThread { setStatus("Desconectado") } }
        }
        override fun onServicesDiscovered(g:BluetoothGatt,code:Int) {
            val ch=g.getService(serviceId)?.getCharacteristic(charId)
            if(ch==null) { runOnUiThread { setStatus("No se encontró el servicio FLOW 8") }; return }
            characteristic=ch; g.setCharacteristicNotification(ch,true)
            val d=ch.getDescriptor(cccdId)
            if(d==null) { sendHandshake(); return }
            if(Build.VERSION.SDK_INT>=33) g.writeDescriptor(d,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            else { @Suppress("DEPRECATION") d.value=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; @Suppress("DEPRECATION") g.writeDescriptor(d) }
        }
        override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,status:Int) {
            if(status==BluetoothGatt.GATT_SUCCESS) sendHandshake() else runOnUiThread { setStatus("No se pudieron activar notificaciones BLE ($status)") }
        }
        override fun onCharacteristicChanged(g:BluetoothGatt,ch:BluetoothGattCharacteristic,value:ByteArray) { handleNotification(value) }
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g:BluetoothGatt,ch:BluetoothGattCharacteristic) { @Suppress("DEPRECATION") val v=ch.value ?: return; handleNotification(v) }
        override fun onCharacteristicWrite(g:BluetoothGatt,ch:BluetoothGattCharacteristic,status:Int) {
            writing=false
            if(status!=BluetoothGatt.GATT_SUCCESS) runOnUiThread { appendLog("Error BLE write: $status") }
            writeNext()
        }
    }
    private fun sendHandshake() {
        runOnUiThread { setStatus("FLOW 8 conectada · si es primera vez activa MENU > PAIRING > PAIR APP") }
        sendFrame(byteArrayOf(0x39,0x01)+clientId)
    }
    private fun handleNotification(data:ByteArray) {
        runOnUiThread { appendLog("RX "+data.joinToString(" "){"%02X".format(it.toInt() and 255)}) }
        if(data.size>=3 && (data[0].toInt() and 255)==0x36) {
            sendFrame(byteArrayOf(0x37,0x01,0x38))
            ready=true
            runOnUiThread { setStatus("● Emparejado · control conectado") }
        }
        if(data.size>=3 && (data[0].toInt() and 255)==0x38) {
            sendFrame(byteArrayOf(0x07,0x01,0x08))
            sendFrame(byteArrayOf(0x21,0x01,0x08,0x40,0x41,0x42,0x43,0xc4.toByte(),0xc5.toByte(),0xc6.toByte(),0xcf.toByte(),0,0,0,0,0,0,0))
        }
    }
    private fun sendFrame(payload:ByteArray) {
        val checksum=(payload.sumOf{it.toInt() and 255} and 255).toByte()
        synchronized(writeQueue) { writeQueue.add(payload+byteArrayOf(checksum)) }
        writeNext()
    }
    private fun writeNext() {
        if(writing) return
        val g=gatt ?: return; val ch=characteristic ?: return
        val frame=synchronized(writeQueue) { if(writeQueue.isEmpty()) null else writeQueue.removeFirst() } ?: return
        writing=true
        try {
            if(Build.VERSION.SDK_INT>=33) {
                val result=g.writeCharacteristic(ch,frame,BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                if(result!=BluetoothStatusCodes.SUCCESS) { writing=false; runOnUiThread { appendLog("BLE write rechazado: $result") }; writeNext() }
            } else {
                @Suppress("DEPRECATION") ch.value=frame
                @Suppress("DEPRECATION") ch.writeType=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION") val ok=g.writeCharacteristic(ch)
                if(!ok) { writing=false; writeNext() }
            }
            runOnUiThread { appendLog("TX "+frame.joinToString(" "){"%02X".format(it.toInt() and 255)}) }
        } catch(e:Exception) { writing=false; runOnUiThread { appendLog("BLE: ${e.message}") }; writeNext() }
    }
    private fun setStatus(s:String) { statusView?.text=s }
    private fun appendLog(s:String) { logView?.text=((logView?.text?.toString() ?: "")+"\n"+s).takeLast(1800) }
    private fun closeGatt() { ready=false; characteristic=null; writeQueue.clear(); writing=false; gatt?.disconnect(); gatt?.close(); gatt=null; setStatus("Desconectado") }
    override fun onDestroy() { midiController?.close(); closeGatt(); super.onDestroy() }
}
