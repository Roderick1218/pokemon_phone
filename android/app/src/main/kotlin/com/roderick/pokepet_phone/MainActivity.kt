package com.roderick.pokepet_phone

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors

/**
 * 手机端的两样原生功能：
 *  1. 计步：读系统计步传感器（TYPE_STEP_COUNTER，开机后一直累计），换算成「只增不减的总步数」交给游戏
 *  2. 蓝牙交换：经典蓝牙 RFCOMM，一台当主机（listen），一台去连（connect）；一行一条 JSON
 * 事件统一从 EventChannel 推给 Dart，再由 Dart 转给网页里的游戏。
 */
class MainActivity : FlutterActivity(), SensorEventListener {
    private val uuid: UUID = UUID.fromString("7d1e3b5a-9c42-4f6e-8a10-5a0e11e75e11")
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var sink: EventChannel.EventSink? = null
    private lateinit var prefs: SharedPreferences

    private var stepsAsked = false
    private var lastStepEmit = 0L

    private var server: BluetoothServerSocket? = null
    private var sock: BluetoothSocket? = null
    private var out: OutputStream? = null
    @Volatile private var session = 0
    private var scanRx: BroadcastReceiver? = null
    private var pendingBt: (() -> Unit)? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        prefs = getSharedPreferences("pokepet_native", Context.MODE_PRIVATE)
        val msg = flutterEngine.dartExecutor.binaryMessenger
        EventChannel(msg, "pokepet/events").setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(args: Any?, events: EventChannel.EventSink?) { sink = events }
            override fun onCancel(args: Any?) { sink = null }
        })
        MethodChannel(msg, "pokepet/native").setMethodCallHandler { call, result ->
            when (call.method) {
                "steps" -> { startSteps(); result.success(null) }
                "bt" -> {
                    val a = call.arguments as? Map<*, *> ?: emptyMap<String, Any>()
                    try { handleBt(a) } catch (e: Exception) { emit(mapOf("t" to "bt", "ev" to "error", "msg" to "蓝牙出错：" + (e.message ?: e.javaClass.simpleName))) }
                    result.success(null)
                }
                "file" -> {
                    val a = call.arguments as? Map<*, *> ?: emptyMap<String, Any>()
                    try { handleFile(a) } catch (e: Exception) { emit(mapOf("t" to "file", "ev" to "error", "msg" to "打不开文件选择器")) }
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        }
    }

    private fun emit(m: Map<String, Any?>) { ui.post { sink?.success(m) } }

    /* ---------------- 存档：用系统文件选择器读 / 写（WebView 里网页的上传和下载都没效果） ---------------- */
    private var pendingSave: String? = null

    private fun handleFile(a: Map<*, *>) {
        when (a["op"]) {
            "pick" -> {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                startActivityForResult(i, 21)
            }
            "save" -> {
                pendingSave = a["text"] as? String ?: return
                val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
                    .putExtra(Intent.EXTRA_TITLE, (a["name"] as? String) ?: "pokepet-save.pks")
                startActivityForResult(i, 22)
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != 21 && req != 22) return
        val uri = data?.data
        if (res != android.app.Activity.RESULT_OK || uri == null) { pendingSave = null; return }   // 点了取消
        try {
            if (req == 21) {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                if (bytes.size > 5_000_000) { emit(mapOf("t" to "file", "ev" to "error", "msg" to "文件太大，不是存档")); return }
                var name = ""
                contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) { val k = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (k >= 0) name = c.getString(k) ?: "" } }
                emit(mapOf("t" to "file", "ev" to "picked", "name" to name, "text" to String(bytes, Charsets.UTF_8)))
            } else {
                val text = pendingSave ?: return
                pendingSave = null
                contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                emit(mapOf("t" to "file", "ev" to "saved"))
            }
        } catch (e: Exception) { emit(mapOf("t" to "file", "ev" to "error", "msg" to "文件读写失败")) }
    }

    /* ---------------- 计步 ---------------- */
    private fun startSteps() {
        if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            if (!stepsAsked) { stepsAsked = true; requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), 11) }
            emit(mapOf("t" to "steps", "ok" to false))
            return
        }
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (s == null) { emit(mapOf("t" to "steps", "ok" to false)); return }
        sm.unregisterListener(this)
        sm.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val cur = e.values[0].toLong()
        val last = prefs.getLong("last", -1L)
        var total = prefs.getLong("total", 0L)
        if (last >= 0) total += if (cur >= last) cur - last else cur   // 手机重启后计数归零：从 0 重新算
        prefs.edit().putLong("last", cur).putLong("total", total).apply()
        val now = System.currentTimeMillis()
        if (now - lastStepEmit > 3000) { lastStepEmit = now; emit(mapOf("t" to "steps", "ok" to true, "total" to total)) }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    override fun onResume() {
        super.onResume()
        lastStepEmit = 0
        if (stepsAsked || Build.VERSION.SDK_INT < 29 || checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED) startSteps()
    }

    override fun onPause() {
        super.onPause()
        (getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(this)
    }

    override fun onDestroy() { closeBt(); super.onDestroy() }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        val ok = res.isNotEmpty() && res.all { it == PackageManager.PERMISSION_GRANTED }
        if (code == 11) { if (ok) startSteps() }
        if (code == 12) {
            val job = pendingBt; pendingBt = null
            if (ok && job != null) job() else emit(mapOf("t" to "bt", "ev" to "error", "msg" to "没有蓝牙权限，请在手机设置里允许"))
        }
    }

    /* ---------------- 蓝牙 ---------------- */
    private fun btPerms(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun withBt(job: () -> Unit) {
        val need = btPerms().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) job() else { pendingBt = job; requestPermissions(need.toTypedArray(), 12) }
    }

    private fun adapter(): BluetoothAdapter? = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private fun handleBt(a: Map<*, *>) {
        when (a["op"]) {
            "list" -> withBt { sendDevices(emptyList()) }
            "host" -> withBt { host() }
            "scan" -> withBt { scan() }
            "connect" -> { val addr = a["addr"] as? String ?: return; withBt { connect(addr) } }
            "send" -> {
                val line = a["line"] as? String ?: return
                val o = out ?: return
                io.execute { try { o.write((line + "\n").toByteArray(Charsets.UTF_8)); o.flush() } catch (e: Exception) { /* 读线程会发现断线 */ } }
            }
            "close" -> closeBt()
        }
    }

    private fun devMap(d: BluetoothDevice, paired: Boolean): Map<String, Any?> {
        val n = try { d.name } catch (e: SecurityException) { null }
        return mapOf("name" to (n ?: d.address), "addr" to d.address, "paired" to paired)
    }

    private fun sendDevices(found: List<BluetoothDevice>) {
        val ad = adapter() ?: return
        val list = ArrayList<Map<String, Any?>>()
        val seen = HashSet<String>()
        try { ad.bondedDevices.forEach { if (seen.add(it.address)) list.add(devMap(it, true)) } } catch (e: SecurityException) { }
        found.forEach { if (seen.add(it.address)) list.add(devMap(it, false)) }
        emit(mapOf("t" to "bt", "ev" to "devices", "list" to list))
    }

    private fun host() {
        val ad = adapter()
        if (ad == null || !ad.isEnabled) { emit(mapOf("t" to "bt", "ev" to "error", "msg" to "请先打开手机蓝牙")); return }
        closeBt()
        val my = ++session
        try { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)) } catch (e: Exception) { }
        io.execute {
            try {
                val ss = ad.listenUsingInsecureRfcommWithServiceRecord("PokePet", uuid)
                server = ss
                val s = ss.accept()
                try { ss.close() } catch (e: Exception) { }
                if (my != session) { s.close(); return@execute }
                attach(s, my)
            } catch (e: Exception) { if (my == session) emit(mapOf("t" to "bt", "ev" to "error", "msg" to "等待连接失败")) }
        }
    }

    private fun scan() {
        val ad = adapter()
        if (ad == null || !ad.isEnabled) { emit(mapOf("t" to "bt", "ev" to "error", "msg" to "请先打开手机蓝牙")); return }
        closeBt()
        val found = ArrayList<BluetoothDevice>()
        val rx = object : BroadcastReceiver() {
            @Suppress("DEPRECATION")
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == BluetoothDevice.ACTION_FOUND) {
                    val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                    if (found.none { it.address == d.address }) { found.add(d); sendDevices(found) }
                } else if (i.action == BluetoothAdapter.ACTION_DISCOVERY_FINISHED) {
                    emit(mapOf("t" to "bt", "ev" to "state", "msg" to if (found.isEmpty()) "没找到，让朋友点「当主机」再重新搜索" else "选一个连接"))
                }
            }
        }
        scanRx = rx
        val f = IntentFilter(BluetoothDevice.ACTION_FOUND)
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        registerReceiver(rx, f)
        sendDevices(found)
        ad.cancelDiscovery()
        ad.startDiscovery()
    }

    private fun connect(addr: String) {
        val ad = adapter() ?: return
        try { ad.cancelDiscovery() } catch (e: Exception) { }
        val my = ++session
        io.execute {
            try {
                val s = ad.getRemoteDevice(addr).createInsecureRfcommSocketToServiceRecord(uuid)
                s.connect()
                if (my != session) { s.close(); return@execute }
                attach(s, my)
            } catch (e: Exception) { if (my == session) emit(mapOf("t" to "bt", "ev" to "error", "msg" to "连不上，请确认对方在「当主机」")) }
        }
    }

    private fun attach(s: BluetoothSocket, my: Int) {
        sock = s
        out = s.outputStream
        val name = try { s.remoteDevice.name ?: s.remoteDevice.address } catch (e: SecurityException) { "朋友" }
        scanStop()
        emit(mapOf("t" to "bt", "ev" to "connected", "name" to name))
        Thread {
            try {
                val r = BufferedReader(InputStreamReader(s.inputStream, Charsets.UTF_8))
                while (true) { val line = r.readLine() ?: break; emit(mapOf("t" to "bt", "ev" to "data", "line" to line)) }
            } catch (e: Exception) { }
            if (my == session) emit(mapOf("t" to "bt", "ev" to "closed"))
        }.start()
    }

    private fun scanStop() {
        try { adapter()?.cancelDiscovery() } catch (e: Exception) { }
        scanRx?.let { try { unregisterReceiver(it) } catch (e: Exception) { } }
        scanRx = null
    }

    private fun closeBt() {
        session++
        scanStop()
        try { server?.close() } catch (e: Exception) { }
        try { sock?.close() } catch (e: Exception) { }
        server = null
        sock = null
        out = null
    }
}
