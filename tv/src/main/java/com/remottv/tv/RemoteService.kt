package com.remottv.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Foreground service yang menjalankan HTTP server lokal (dilindungi PIN saat pairing,
 * lalu token untuk setiap request) dan mendaftarkan layanan NSD "_remotetv._tcp."
 * agar aplikasi HP bisa menemukan TV otomatis di jaringan yang sama.
 */
class RemoteService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null
    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    private val tokens: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val failedPairCount = AtomicInteger(0)
    @Volatile private var pairLockedUntil = 0L

    override fun onCreate() {
        super.onCreate()
        ServerState.tvName = "RemotTV-${Build.MODEL.replace(Regex("[^A-Za-z0-9-]"), "")}"
        if (ServerState.pin == "000000") ServerState.newPin()
        loadTokens()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        startServer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Jika service pernah dimatikan sistem lalu start ulang, pastikan server hidup.
        if (serverSocket == null) startServer()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        ServerState.running = false
        try {
            acceptThread?.interrupt()
        } catch (_: Exception) {
        }
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        try {
            val nm = nsdManager
            val l = registrationListener
            if (nm != null && l != null) nm.unregisterService(l)
        } catch (_: Exception) {
        }
        registrationListener = null
        executor?.shutdownNow()
        executor = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- server

    private fun startServer() {
        if (ServerState.running) return
        ServerState.lastError = ""
        try {
            val ss = bindServer()
            serverSocket = ss
            ServerState.port = ss.localPort
            ServerState.running = true
            executor = Executors.newCachedThreadPool()
            acceptThread = Thread({ acceptLoop(ss) }, "remot-tv-http").also { it.start() }
            registerNsd(ss.localPort)
        } catch (e: Exception) {
            ServerState.running = false
            ServerState.port = 0
            ServerState.lastError = e.message ?: "Gagal membuka port server"
        }
    }

    private fun bindServer(): ServerSocket {
        // Utamakan port 8080 agar input IP manual tanpa port tetap bekerja.
        try {
            val s = ServerSocket()
            s.reuseAddress = true
            s.bind(InetSocketAddress(PREFERRED_PORT))
            return s
        } catch (_: Exception) {
        }
        return ServerSocket(0)
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            try {
                val client = ss.accept()
                try {
                    executor?.execute { handleClient(client) }
                } catch (_: Exception) {
                    client.close()
                }
            } catch (_: Exception) {
                if (ss.isClosed) break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 8000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                writeJson(output, 400, errorJson("Bad request"))
                return
            }
            val method = parts[0].uppercase(Locale.ROOT)
            val target = parts[1]
            val path = target.substringBefore('?')
            val query = if (target.contains('?')) target.substringAfter('?') else ""

            val headers = HashMap<String, String>()
            var contentLength = 0
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    val k = line.substring(0, idx).trim().lowercase(Locale.ROOT)
                    val v = line.substring(idx + 1).trim()
                    headers[k] = v
                    if (k == "content-length") contentLength = v.toIntOrNull() ?: 0
                }
            }
            val body = if (contentLength > 0 && contentLength <= 1_048_576) {
                readExactly(input, contentLength).toString(Charsets.UTF_8)
            } else {
                ""
            }

            val response = route(method, path, query, headers, body)
            writeJson(output, response.first, response.second)
        } catch (_: Exception) {
            try {
                writeJson(socket.getOutputStream(), 500, errorJson("Server error"))
            } catch (_: Exception) {
            }
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun route(
        method: String,
        path: String,
        query: String,
        headers: Map<String, String>,
        body: String
    ): Pair<Int, JSONObject> {
        if (method == "OPTIONS") return 204 to JSONObject()

        if (method == "GET" && path == "/api/ping") {
            return 200 to JSONObject()
                .put("ok", true)
                .put("app", "Remot TV")
                .put("version", "1.0.0")
                .put("name", ServerState.tvName)
                .put("port", ServerState.port)
        }

        if (method == "POST" && path == "/api/pair") {
            return handlePair(body)
        }

        val token = headers["x-auth-token"]
        if (token.isNullOrBlank() || !tokens.contains(token)) {
            return 401 to errorJson("Belum dipasangkan atau token tidak valid").put("code", "unauthorized")
        }

        if (method == "GET" && path == "/api/state") {
            val res = ForceStopService.lastResult()
            return 200 to JSONObject()
                .put("ok", true)
                .put("busy", ForceStopService.isBusy())
                .put("accessibility", ForceStopService.isReady())
                .put("progress", ForceStopService.progress())
                .put("closedOk", res[0])
                .put("closedFail", res[1])
        }

        if (method == "POST" && path == "/api/cancel") {
            val ok = ForceStopService.cancel()
            return 200 to JSONObject().put("ok", true).put("cancelled", ok)
        }

        if (method == "GET" && path == "/api/exceptions") {
            val arr = JSONArray()
            for (p in Exclusions.load(applicationContext).sorted()) arr.put(p)
            return 200 to JSONObject().put("ok", true).put("packages", arr)
        }

        if (method == "POST" && path == "/api/exceptions") {
            val json = parseJson(body)
            val pkg = json.optString("package", "").trim()
            if (pkg.isBlank()) return 400 to errorJson("Package kosong")
            val excluded = json.optBoolean("excluded", true)
            Exclusions.setExcluded(applicationContext, pkg, excluded)
            mainHandler.post { sendBroadcast(Intent(ACTION_EXCEPTIONS_CHANGED).setPackage(packageName)) }
            return 200 to JSONObject().put("ok", true).put("excluded", excluded)
        }

        if (method == "GET" && path == "/api/apps") {
            val includeAll = query.split('&').any {
                it.equals("all=1", true) || it.equals("all=true", true)
            }
            val arr = JSONArray()
            for (app in listApps(includeAll)) {
                arr.put(
                    JSONObject()
                        .put("package", app.packageName)
                        .put("label", app.label)
                        .put("active", app.active)
                        .put("stopped", app.stopped)
                        .put("lastUsed", app.lastUsed)
                )
            }
            return 200 to JSONObject()
                .put("ok", true)
                .put("showAll", includeAll)
                .put("apps", arr)
        }

        if (method == "POST" && path == "/api/close") {
            val json = parseJson(body)
            val pkg = json.optString("package", "")
            if (pkg.isBlank()) return 400 to errorJson("Package kosong")
            if (pkg == packageName) return 400 to errorJson("Tidak bisa menutup aplikasi sendiri")
            if (!ForceStopService.enqueue(listOf(pkg))) {
                return 409 to errorJson("Aksesibilitas belum aktif di TV").put("code", "accessibility_off")
            }
            return 200 to JSONObject().put("ok", true).put("message", "Permintaan tutup dikirim")
        }

        if (method == "POST" && path == "/api/close_all") {
            // Pengecualian dan Remot TV sendiri tidak ikut ditutup.
            val pkgs = Exclusions.filterCloseAll(applicationContext, listApps(false).map { it.packageName })
            if (!ForceStopService.isReady()) {
                return 409 to errorJson("Aksesibilitas belum aktif di TV").put("code", "accessibility_off")
            }
            if (pkgs.isEmpty()) return 200 to JSONObject().put("ok", true).put("count", 0)
            if (!ForceStopService.enqueue(pkgs)) {
                return 409 to errorJson("Aksesibilitas belum aktif di TV").put("code", "accessibility_off")
            }
            return 200 to JSONObject().put("ok", true).put("count", pkgs.size)
        }

        if (method == "POST" && path == "/api/action") {
            val json = parseJson(body)
            val action = json.optString("action", "").lowercase(Locale.ROOT)
            val pkg = json.optString("package", "")
            return handleAction(action, pkg)
        }

        return 404 to errorJson("Endpoint tidak ditemukan")
    }

    private fun handlePair(body: String): Pair<Int, JSONObject> {
        val now = System.currentTimeMillis()
        if (now < pairLockedUntil) {
            val sec = ((pairLockedUntil - now) / 1000).coerceAtLeast(1)
            return 429 to errorJson("Terlalu banyak percobaan. Coba lagi dalam $sec detik")
        }
        val given = parseJson(body).optString("pin", "").trim()
        if (given.isEmpty() || given != ServerState.pin) {
            val n = failedPairCount.incrementAndGet()
            if (n >= 5) {
                failedPairCount.set(0)
                pairLockedUntil = now + 30_000L
                return 429 to errorJson("PIN salah 5 kali. Terkunci 30 detik")
            }
            return 401 to errorJson("PIN salah")
        }
        failedPairCount.set(0)
        val token = ServerState.newToken()
        tokens.add(token)
        saveTokens()
        // PIN sekali pakai: setelah pairing berhasil, PIN dirotasi.
        ServerState.newPin()
        return 200 to JSONObject().put("ok", true).put("token", token)
    }

    // Token pairing disimpan di SharedPreferences agar tetap berlaku setelah
    // service/aplikasi TV direstart atau PIN berganti.
    private fun loadTokens() {
        try {
            val prefs = getSharedPreferences(TOKEN_PREFS, MODE_PRIVATE)
            val saved = prefs.getStringSet(KEY_TOKENS, null) ?: return
            for (t in saved) if (!t.isNullOrBlank()) tokens.add(t)
        } catch (_: Exception) {
        }
    }

    private fun saveTokens() {
        try {
            getSharedPreferences(TOKEN_PREFS, MODE_PRIVATE).edit()
                .putStringSet(KEY_TOKENS, HashSet(tokens))
                .apply()
        } catch (_: Exception) {
        }
    }

    private fun handleAction(action: String, pkg: String): Pair<Int, JSONObject> {
        when (action) {
            "home" -> {
                mainHandler.post {
                    if (!ForceStopService.performHome()) launchHome()
                }
                return 200 to JSONObject().put("ok", true)
            }

            "back" -> {
                if (!ForceStopService.isReady()) {
                    return 409 to errorJson("Aksesibilitas belum aktif di TV").put("code", "accessibility_off")
                }
                mainHandler.post { ForceStopService.performBack() }
                return 200 to JSONObject().put("ok", true)
            }

            "volume_up", "volume_down", "mute" -> {
                mainHandler.post { changeVolume(action) }
                return 200 to JSONObject().put("ok", true)
            }

            "open" -> {
                if (pkg.isBlank()) return 400 to errorJson("Package kosong")
                val launch = packageManager.getLaunchIntentForPackage(pkg)
                    ?: return 404 to errorJson("Aplikasi tidak dapat dibuka")
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                mainHandler.post {
                    try {
                        startActivity(launch)
                    } catch (_: Exception) {
                    }
                }
                return 200 to JSONObject().put("ok", true)
            }
        }
        return 400 to errorJson("Aksi tidak dikenal: $action")
    }

    private fun launchHome() {
        try {
            val i = Intent(Intent.ACTION_MAIN)
            i.addCategory(Intent.CATEGORY_HOME)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (_: Exception) {
        }
    }

    private fun changeVolume(action: String) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            when (action) {
                "volume_up" -> am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI
                )
                "volume_down" -> am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI
                )
                "mute" -> {
                    val muted = am.isStreamMute(AudioManager.STREAM_MUSIC)
                    am.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        if (muted) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE,
                        AudioManager.FLAG_SHOW_UI
                    )
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun listApps(includeAll: Boolean): List<TvApp> {
        return AppRepository.loadApps(applicationContext, includeAll)
    }

    private fun parseJson(body: String): JSONObject {
        return try {
            if (body.isBlank()) JSONObject() else JSONObject(body)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun errorJson(message: String): JSONObject {
        return JSONObject().put("ok", false).put("error", message)
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString("UTF-8")
            }
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            out.write(b)
            prev = b
            if (out.size() > 16_384) break
        }
        return out.toString("UTF-8")
    }

    private fun readExactly(input: InputStream, length: Int): ByteArray {
        val buf = ByteArray(length)
        var off = 0
        while (off < length) {
            val n = input.read(buf, off, length - off)
            if (n < 0) break
            off += n
        }
        return if (off == length) buf else buf.copyOf(off)
    }

    private fun writeJson(output: OutputStream, code: Int, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            409 -> "Conflict"
            429 -> "Too Many Requests"
            else -> "Error"
        }
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        sb.append("Content-Type: application/json; charset=utf-8\r\n")
        sb.append("Content-Length: ").append(bytes.size).append("\r\n")
        sb.append("Cache-Control: no-store\r\n")
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
        if (code != 204) output.write(bytes)
        output.flush()
    }

    // ---------------------------------------------------------------- NSD

    private fun registerNsd(port: Int) {
        try {
            val nm = getSystemService(Context.NSD_SERVICE) as NsdManager
            nsdManager = nm
            val info = NsdServiceInfo()
            info.serviceName = ServerState.tvName
            info.serviceType = NSD_SERVICE_TYPE
            info.port = port
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    ServerState.tvName = serviceInfo.serviceName ?: ServerState.tvName
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    ServerState.lastError = "NSD gagal didaftarkan (kode $errorCode). Gunakan IP manual."
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                }

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                }
            }
            registrationListener = listener
            nm.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            ServerState.lastError = "NSD tidak tersedia: ${e.message}"
        }
    }

    // ---------------------------------------------------------------- notification

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
                ch.description = getString(R.string.channel_desc)
                ch.setShowBadge(false)
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getActivity(this, 0, intent, flags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Server remote aktif di port ${ServerState.port}")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "remot_tv_server"
        const val NOTIFICATION_ID = 1001
        const val PREFERRED_PORT = 8080
        private const val TOKEN_PREFS = "remot_tv_tokens"
        private const val KEY_TOKENS = "tokens"
        const val NSD_SERVICE_TYPE = "_remotetv._tcp."
        const val ACTION_EXCEPTIONS_CHANGED = "com.remottv.tv.EXCEPTIONS_CHANGED"
    }
}
