package com.ecaudio.flow

import android.Manifest
import android.app.Activity
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.os.Build
import android.os.Bundle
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
    private var ready = false
    private val writeQueue = ArrayDeque<ByteArray>()
    private var writing = false
    private var selectedStrip = 0x0f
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
        requestBlePermissions()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
    }
    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(18))
            setBackgroundColor(Color.rgb(5, 13, 25))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("EC AUDIO", 12f, Color.rgb(56,190,255)))
            addView(text("FLOW CONTROL", 23f, Color.WHITE))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val connect = Button(this).apply {
            text = "CONECTAR"
            setOnClickListener { if (ready) closeGatt() else startScan() }
        }
        header.addView(connect)
        root.addView(header)
        statusView = text("●  Desconectado · Bluetooth listo", 12f, Color.rgb(92,190,230)).apply { setPadding(0, dp(12), 0, dp(12)) }
        root.addView(statusView)
        root.addView(section("MEZCLADORA"))
        val strips = listOf("CH 1" to 0x00, "CH 2" to 0x01, "CH 3" to 0x02, "CH 4" to 0x03,
            "CH 5/6" to 0x04, "CH 7/8" to 0x05, "USB/BT" to 0x06, "MAIN" to 0x0f)
        val stripRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        strips.forEach { (name, id) ->
            stripRow.addView(Button(this).apply {
                text = name
                textSize = 10f
                setOnClickListener { selectedStrip = id; refreshEq() }
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(stripRow) })
        root.addView(section("ECUALIZADOR GRÁFICO"))
        eqTitle = text("MAIN · 9 BANDAS · 63 Hz – 16 kHz", 13f, Color.WHITE)
        root.addView(eqTitle)
        root.addView(text("Arrastra cada punto verticalmente para ajustar la ganancia. La FLOW 8 fija las frecuencias: 4 bandas en canales y 9 en MAIN/monitores.", 11f, Color.LTGRAY).apply { setPadding(0, dp(5), 0, dp(8)) })
        eqView = EqGraph(this)
        root.addView(eqView, LinearLayout.LayoutParams(-1, dp(260)))
        root.addView(text("BANDAS  ·  GANANCIA", 11f, Color.rgb(65,190,255)).apply { setPadding(0, dp(8), 0, dp(4)) })
        val bandReadouts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; tag = "readouts" }
        root.addView(bandReadouts)
        addReadouts(bandReadouts)
        root.addView(section("FADERS"))
        strips.forEach { (name, id) -> addFader(root, name, id) }
        root.addView(section("REGISTRO DE CONEXIÓN"))
        logView = text("Esperando conexión…", 10f, Color.rgb(145,168,190))
        root.addView(logView)
        setContentView(ScrollView(this).apply { addView(root) })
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
        val mainBus = selectedStrip == 0x0f || selectedStrip == 0x0a || selectedStrip == 0x0b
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
        private fun frequencies() = if (selectedStrip == 0x0f || selectedStrip == 0x0a || selectedStrip == 0x0b) geqHz else channelHz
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
                    if(eqValues[active]!=midi) { eqValues[active]=midi; eqByStrip[selectedStrip]=eqValues.copyOf(); sendEqBand(active,midi); updateReadouts(); invalidate() }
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
        val mainBus=selectedStrip==0x0f || selectedStrip==0x0a || selectedStrip==0x0b
        val hz=if(mainBus) geqHz[index] else channelHz[index]
        val value=eqBle[midi.coerceIn(0,127)]
        val hi=(hz shr 8).toByte(); val lo=(hz and 255).toByte()
        val payload=if(mainBus) byteArrayOf(0x03,0x01,selectedStrip.toByte(),index.toByte(),hi,lo,0x08,value.toByte())
                    else byteArrayOf(0x09,0x01,selectedStrip.toByte(),index.toByte(),hi,lo,(if(index==0||index==3)0 else 6).toByte(),value.toByte())
        sendFrame(payload)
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
    override fun onDestroy() { closeGatt(); super.onDestroy() }
}
