package com.remottv.phone

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.content.ContextCompat
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.ArrayDeque
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    data class TvDevice(val name: String, val host: String, val port: Int)

    data class RecentSession(val name: String, val host: String, val port: Int, val token: String)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private lateinit var prefs: SharedPreferences

    private var nsdManager: NsdManager? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var discovering = false
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var multicastLock: WifiManager.MulticastLock? = null

    private val devices = ArrayList<TvDevice>()

    private var currentDevice: TvDevice? = null
    private var currentToken: String? = null

    private var scannerStatus: TextView? = null
    private var deviceListContainer: LinearLayout? = null
    private var recentContainer: LinearLayout? = null
    private var recentSection: LinearLayout? = null
    private var remoteStatus: TextView? = null
    private var remoteAppsContainer: LinearLayout? = null
    private var remoteSubtitle: TextView? = null
    private var toggleAllButton: Button? = null
    private var appsSectionLabel: TextView? = null
    private var cancelCloseButton: Button? = null
    private var showAllApps = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("remot_tv", MODE_PRIVATE)
        acquireMulticastLock()
        showScanner()
        autoCheckUpdate()
    }

    override fun onDestroy() {
        stopDiscovery()
        try {
            executor.shutdownNow()
        } catch (_: Exception) {
        }
        try {
            multicastLock?.release()
        } catch (_: Exception) {
        }
        multicastLock = null
        super.onDestroy()
    }

    private fun acquireMulticastLock() {
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("remot-tv-nsd")
            lock.setReferenceCounted(true)
            lock.acquire()
            multicastLock = lock
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ helpers UI

    private fun c(resId: Int): Int = ContextCompat.getColor(this, resId)

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
        ).toInt()
    }

    private fun roundedBg(color: Int, radiusDp: Int = 16, strokeColor: Int? = null): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) g.setStroke(dp(1), strokeColor)
        return g
    }

    private fun rippleBg(
        color: Int,
        radiusDp: Int = 16,
        strokeColor: Int? = null,
        rippleColor: Int = c(R.color.ripple_light)
    ): RippleDrawable {
        val content = roundedBg(color, radiusDp, strokeColor)
        val mask = roundedBg(Color.WHITE, radiusDp)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    private fun makeButton(
        label: String,
        bgColor: Int,
        heightDp: Int = 56,
        textSizeSp: Float = 16f,
        textColor: Int = c(R.color.text),
        radiusDp: Int = heightDp / 2,
        strokeColor: Int? = null
    ): Button {
        val b = Button(this)
        b.text = label
        b.setTextColor(textColor)
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        b.setTypeface(Typeface.DEFAULT_BOLD)
        b.isAllCaps = false
        b.letterSpacing = 0.01f
        val isAccent = bgColor == c(R.color.accent)
        val ripple = if (isAccent) c(R.color.ripple_dark) else c(R.color.ripple_light)
        b.background = rippleBg(bgColor, radiusDp, strokeColor, ripple)
        b.setPadding(dp(14), 0, dp(14), 0)
        b.minHeight = dp(heightDp)
        b.minimumHeight = dp(heightDp)
        b.includeFontPadding = false
        b.stateListAnimator = null
        return b
    }

    private fun tvLabel(
        text: String,
        sizeSp: Float,
        color: Int = c(R.color.text),
        bold: Boolean = false
    ): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        t.setTextColor(color)
        t.includeFontPadding = false
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD)
        return t
    }

    // ------------------------------------------------------------ scanner

    private fun showScanner() {
        currentDevice = null
        currentToken = null
        scannerStatus = null
        deviceListContainer = null
        recentContainer = null
        recentSection = null
        remoteStatus = null
        remoteAppsContainer = null
        remoteSubtitle = null
        toggleAllButton = null
        appsSectionLabel = null
        cancelCloseButton = null
        showAllApps = false

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(24), dp(20), dp(28))
        root.setBackgroundColor(c(R.color.bg))

        val title = tvLabel("Remot TV", 30f, bold = true)
        title.letterSpacing = -0.02f
        root.addView(title)

        val sub = tvLabel(
            "Kendalikan aplikasi di Android TV dari HP ini. Pastikan HP dan TV tersambung ke Wi-Fi yang sama.",
            14f, c(R.color.text_dim)
        )
        sub.setLineSpacing(0f, 1.25f)
        sub.setPadding(0, dp(6), 0, dp(18))
        root.addView(sub)

        // Terakhir terhubung: sekali ketuk langsung konek tanpa PIN.
        val recentSectionView = LinearLayout(this)
        recentSectionView.orientation = LinearLayout.VERTICAL
        val recentTitle = tvLabel("Terakhir terhubung", 14f, c(R.color.text_dim), bold = true)
        recentTitle.setPadding(dp(2), 0, 0, dp(8))
        recentSectionView.addView(recentTitle)
        val recentList = LinearLayout(this)
        recentList.orientation = LinearLayout.VERTICAL
        recentSectionView.addView(recentList)
        recentContainer = recentList
        recentSection = recentSectionView
        root.addView(recentSectionView)

        val status = tvLabel("Mencari TV di jaringan...", 13.5f, c(R.color.accent), bold = true)
        status.setPadding(dp(2), dp(14), 0, dp(8))
        root.addView(status)
        scannerStatus = status

        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        root.addView(list)
        deviceListContainer = list

        // Kartu input IP manual (Material You tonal card)
        val manualCard = LinearLayout(this)
        manualCard.orientation = LinearLayout.VERTICAL
        manualCard.setPadding(dp(16), dp(16), dp(16), dp(16))
        manualCard.background = roundedBg(c(R.color.panel), 24, c(R.color.outline))

        val manualTitle = tvLabel("Hubungkan dengan IP manual", 15f, bold = true)
        manualCard.addView(manualTitle)

        val hint = tvLabel("Lihat alamat di layar TV. Port default 8080 jika tidak ditulis.", 12f, c(R.color.text_dim))
        hint.setPadding(0, dp(4), 0, dp(12))
        manualCard.addView(hint)

        val manualInput = EditText(this)
        manualInput.hint = "Contoh: 192.168.1.10:8080"
        manualInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        manualInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        manualInput.setSingleLine(true)
        manualInput.setTextColor(c(R.color.text))
        manualInput.setHintTextColor(c(R.color.text_muted))
        manualInput.background = roundedBg(c(R.color.surface_low), 16, c(R.color.outline))
        manualInput.setPadding(dp(16), dp(14), dp(16), dp(14))
        manualCard.addView(manualInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val connectBtn = makeButton("Hubungkan", c(R.color.accent), 54, 15.5f, textColor = c(R.color.on_accent))
        connectBtn.setOnClickListener {
            hideKeyboard(manualInput)
            val parsed = parseAddress(manualInput.text.toString())
            if (parsed == null) {
                manualInput.error = "Alamat tidak valid. Contoh: 192.168.1.10:8080"
            } else {
                connectTo(TvDevice("TV Manual", parsed.first, parsed.second))
            }
        }
        manualCard.addView(
            connectBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
        )
        root.addView(
            manualCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
            }
        )

        val actionRow = LinearLayout(this)
        actionRow.orientation = LinearLayout.HORIZONTAL
        val searchBtn = makeButton("Cari Lagi", c(R.color.neutral), 48, 14f, strokeColor = c(R.color.outline))
        searchBtn.setOnClickListener { startDiscovery() }
        actionRow.addView(searchBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

        val updateBtn = makeButton("Cek Update", c(R.color.neutral), 48, 14f, strokeColor = c(R.color.outline))
        updateBtn.setOnClickListener { manualCheckUpdate() }
        actionRow.addView(updateBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(
            actionRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
        )

        val tipsCard = LinearLayout(this)
        tipsCard.orientation = LinearLayout.VERTICAL
        tipsCard.setPadding(dp(16), dp(14), dp(16), dp(14))
        tipsCard.background = roundedBg(c(R.color.surface_low), 20, c(R.color.outline))
        tipsCard.addView(tvLabel("Panduan cepat", 13f, c(R.color.text), bold = true))
        val tips = tvLabel(
            "1. Buka aplikasi Remot TV di TV.\n" +
                "2. Aktifkan \"Remot TV — Kontrol Aplikasi\" di Aksesibilitas.\n" +
                "3. Pilih TV di atas lalu masukkan 6 digit PIN di layar TV.\n\n" +
                "Pairing cukup sekali. Selanjutnya HP langsung terhubung.",
            12.5f, c(R.color.text_dim)
        )
        tips.setLineSpacing(0f, 1.3f)
        tips.setPadding(0, dp(6), 0, 0)
        tipsCard.addView(tips)
        root.addView(
            tipsCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(18)
            }
        )

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(c(R.color.bg))
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)

        renderRecent()
        renderDeviceList()
        startDiscovery()
    }

    // ------------------------------------------------------------ recent sessions

    private fun loadRecent(): List<RecentSession> {
        val out = ArrayList<RecentSession>()
        try {
            val raw = prefs.getString(KEY_RECENT, null) ?: return out
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name", "")
                val host = o.optString("host", "")
                val port = o.optInt("port", 0)
                val token = o.optString("token", "")
                if (name.isNotBlank() && host.isNotBlank() && port > 0 && token.isNotBlank()) {
                    out.add(RecentSession(name, host, port, token))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun saveRecent(list: List<RecentSession>) {
        try {
            val arr = org.json.JSONArray()
            for (r in list) {
                arr.put(
                    org.json.JSONObject()
                        .put("name", r.name).put("host", r.host).put("port", r.port).put("token", r.token)
                )
            }
            prefs.edit().putString(KEY_RECENT, arr.toString()).apply()
        } catch (_: Exception) {
        }
    }

    private fun rememberSession(device: TvDevice, token: String) {
        val list = loadRecent().filterNot { it.name == device.name }.toMutableList()
        list.add(0, RecentSession(device.name, device.host, device.port, token))
        while (list.size > 8) list.removeAt(list.size - 1)
        saveRecent(list)
        postUi { renderRecent() }
    }

    private fun forgetSession(name: String) {
        saveRecent(loadRecent().filterNot { it.name == name })
        renderRecent()
    }

    private fun renderRecent() {
        val container = recentContainer ?: return
        container.removeAllViews()
        val recent = loadRecent()
        recentSection?.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
        for (r in recent) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(16), dp(12), dp(12), dp(12))
            row.background = rippleBg(c(R.color.panel), 20, c(R.color.outline))
            row.isClickable = true
            row.setOnClickListener { connectToRecent(r) }

            val badge = tvLabel("TV", 11f, c(R.color.on_primary_container), bold = true)
            badge.gravity = Gravity.CENTER
            badge.background = roundedBg(c(R.color.primary_container), 14)
            row.addView(badge, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })

            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.addView(tvLabel(r.name, 16f, bold = true))
            val addr = tvLabel("${r.host}:${r.port}", 12f, c(R.color.text_dim))
            addr.setPadding(0, dp(2), 0, 0)
            col.addView(addr)
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val del = makeButton("✕", c(R.color.danger), 40, 15f, c(R.color.danger_text))
            del.setPadding(0, 0, 0, 0)
            del.contentDescription = "Hapus ${r.name}"
            del.setOnClickListener { forgetSession(r.name) }
            row.addView(del, LinearLayout.LayoutParams(dp(40), dp(40)))

            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8)
            container.addView(row, lp)
        }
    }

    private fun connectToRecent(session: RecentSession) {
        val saved = RecentSession(session.name, session.host, session.port, session.token)
        currentDevice = TvDevice(saved.name, saved.host, saved.port)
        scannerStatus?.text = "Menghubungkan ke ${saved.name}..."
        executor.execute {
            // 1) Coba langsung ke alamat tersimpan dengan token tersimpan.
            try {
                val client = TvClient(saved.host, saved.port)
                val apps = client.listApps(saved.token)
                postUi { showRemote(TvDevice(saved.name, saved.host, saved.port), saved.token, apps) }
                return@execute
            } catch (e: TvClient.ApiException) {
                if (e.apiCode == "unauthorized" || e.httpCode == 401) {
                    // Token tidak berlaku lagi: minta PIN.
                    postUi {
                        promptPin(TvDevice(saved.name, saved.host, saved.port), "Sesi tersimpan tidak berlaku, pasangkan ulang.")
                    }
                    return@execute
                }
                postUi { scannerStatus?.text = e.message ?: "Gagal terhubung ke TV" }
                return@execute
            } catch (_: Exception) {
                // 2) Alamat mungkin berubah: cari ulang TV berdasarkan nama lewat NSD.
            }

            postUi { scannerStatus?.text = "Alamat ${saved.name} berubah, mencari ulang lewat NSD..." }
            postUi {
                startResolveByName(saved.name) { found ->
                    if (found == null) {
                        scannerStatus?.text = "${saved.name} tidak ditemukan di jaringan. Masukkan IP TV secara manual."
                        renderRecent()
                        return@startResolveByName
                    }
                    val moved = TvDevice(saved.name, found.first, found.second)
                    rememberSession(moved, saved.token)
                    executor.execute {
                        try {
                            val apps = TvClient(moved.host, moved.port).listApps(saved.token)
                            postUi { showRemote(moved, saved.token, apps) }
                        } catch (e: TvClient.ApiException) {
                            if (e.apiCode == "unauthorized" || e.httpCode == 401) {
                                postUi { promptPin(moved, "TV ditemukan di alamat baru. Pasangkan ulang.") }
                            } else {
                                postUi { scannerStatus?.text = e.message ?: "Gagal terhubung ke TV" }
                            }
                        } catch (e: Exception) {
                            postUi { scannerStatus?.text = "Gagal terhubung: ${e.message}" }
                        }
                    }
                }
            }
        }
    }

    /**
     * Cari TV di jaringan lewat NSD berdasarkan nama layanan. Callback dipanggil di main thread
     * dengan host:port baru, atau null jika tidak ditemukan dalam batas waktu.
     */
    private fun startResolveByName(targetName: String, onResult: (Pair<String, Int>?) -> Unit) {
        stopDiscovery()
        val nm = try {
            getSystemService(Context.NSD_SERVICE) as NsdManager
        } catch (_: Exception) {
            onResult(null)
            return
        }
        nsdManager = nm
        var finished = false
        var discListener: NsdManager.DiscoveryListener? = null
        var resolveListener: NsdManager.ResolveListener? = null
        var timeout: Runnable? = null
        val finish = { result: Pair<String, Int>? ->
            if (!finished) {
                finished = true
                val t = timeout; if (t != null) mainHandler.removeCallbacks(t)
                try {
                    if (discListener != null) nm.stopServiceDiscovery(discListener)
                } catch (_: Exception) {
                }
                onResult(result)
            }
        }
        timeout = Runnable { finish(null) }
        mainHandler.postDelayed(timeout, 7000L)
        resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val host = serviceInfo.host?.hostAddress
                val port = serviceInfo.port
                if (!host.isNullOrBlank() && port > 0 && host != "127.0.0.1") {
                    finish(host to port)
                }
            }
        }
        discListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (finished) return
                if (!serviceInfo.serviceType.startsWith("_remotetv._tcp")) return
                if (serviceInfo.serviceName != targetName) return
                try {
                    nm.resolveService(serviceInfo, resolveListener)
                } catch (_: Exception) {
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                finish(null)
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        try {
            nm.discoverServices(TV_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
        } catch (_: Exception) {
            finish(null)
        }
    }

    private fun renderDeviceList() {
        val container = deviceListContainer ?: return
        container.removeAllViews()
        if (devices.isEmpty()) {
            val empty = tvLabel("Belum ada TV ditemukan. Tunggu sebentar atau tekan \"Cari Lagi\".", 13.5f, c(R.color.text_dim))
            empty.setPadding(dp(2), dp(4), 0, dp(4))
            container.addView(empty)
            return
        }
        for (d in devices) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(16), dp(14), dp(16), dp(14))
            row.background = rippleBg(c(R.color.panel), 20, c(R.color.outline))
            row.isClickable = true
            row.setOnClickListener { connectTo(d) }

            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.addView(tvLabel(d.name, 16f, bold = true))
            val addr = tvLabel("${d.host}:${d.port}", 12f, c(R.color.text_dim))
            addr.setPadding(0, dp(2), 0, 0)
            col.addView(addr)
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val chip = tvLabel("Pilih", 12.5f, c(R.color.on_accent), bold = true)
            chip.background = roundedBg(c(R.color.accent), 999)
            chip.setPadding(dp(14), dp(6), dp(14), dp(6))
            row.addView(chip)

            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8)
            container.addView(row, lp)
        }
    }

    private fun parseAddress(rawInput: String): Pair<String, Int>? {
        var raw = rawInput.trim()
        if (raw.isEmpty()) return null
        raw = raw.removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (raw.contains("/")) raw = raw.substringBefore("/")
        val host: String
        val port: Int
        if (raw.contains(":")) {
            val parts = raw.split(":")
            if (parts.size != 2) return null
            host = parts[0].trim()
            port = parts[1].trim().toIntOrNull() ?: return null
        } else {
            host = raw
            port = 8080
        }
        if (host.isBlank() || port !in 1..65535) return null
        if (!host.matches(Regex("[A-Za-z0-9._-]+"))) return null
        return host to port
    }

    private fun hideKeyboard(view: View) {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(view.windowToken, 0)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ NSD discovery

    private fun startDiscovery() {
        stopDiscovery()
        devices.clear()
        renderDeviceList()
        scannerStatus?.text = "Mencari TV di jaringan..."
        try {
            val nm = getSystemService(Context.NSD_SERVICE) as NsdManager
            nsdManager = nm
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    discovering = true
                    scannerStatus?.text = "Mencari TV di jaringan..."
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (serviceInfo.serviceType != TV_SERVICE_TYPE) return
                    resolveQueue.addLast(serviceInfo)
                    processResolveQueue()
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    val name = serviceInfo.serviceName
                    val before = devices.size
                    devices.removeAll { it.name == name }
                    if (devices.size != before) renderDeviceList()
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    discovering = false
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    discovering = false
                    scannerStatus?.text = "Pencarian otomatis gagal. Masukkan IP TV secara manual di bawah."
                    try {
                        nm.stopServiceDiscovery(this)
                    } catch (_: Exception) {
                    }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    discovering = false
                }
            }
            discoveryListener = listener
            nm.discoverServices(TV_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            discovering = false
            scannerStatus?.text = "Pencarian otomatis tidak tersedia. Masukkan IP TV secara manual di bawah."
        }
    }

    private fun stopDiscovery() {
        if (discovering && discoveryListener != null) {
            try {
                nsdManager?.stopServiceDiscovery(discoveryListener)
            } catch (_: Exception) {
            }
        }
        discovering = false
        discoveryListener = null
        resolveQueue.clear()
        resolving = false
    }

    private fun processResolveQueue() {
        if (resolving) return
        val info = resolveQueue.pollFirst() ?: return
        val nm = nsdManager
        if (nm == null) {
            resolveQueue.clear()
            return
        }
        resolving = true
        try {
            nm.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    resolving = false
                    processResolveQueue()
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    resolving = false
                    val host = serviceInfo.host?.hostAddress
                    val port = serviceInfo.port
                    if (!host.isNullOrBlank() && port > 0 && host != "127.0.0.1") {
                        val name = serviceInfo.serviceName ?: "TV"
                        val existing = devices.indexOfFirst { it.host == host && it.port == port }
                        if (existing < 0) {
                            devices.add(TvDevice(name, host, port))
                        } else {
                            devices[existing] = TvDevice(name, host, port)
                        }
                        renderDeviceList()
                    }
                    processResolveQueue()
                }
            })
        } catch (_: Exception) {
            resolving = false
            processResolveQueue()
        }
    }

    // ------------------------------------------------------------ connect + pairing

    private fun tokenKey(device: TvDevice): String = "token_${device.host}_${device.port}"

    private fun postUi(block: () -> Unit) {
        mainHandler.post {
            if (!isFinishing && !isDestroyed) block()
        }
    }

    private fun connectTo(device: TvDevice) {
        currentDevice = device
        scannerStatus?.text = "Menghubungkan ke ${device.name}..."
        val saved = prefs.getString(tokenKey(device), null)
        executor.execute {
            try {
                val client = TvClient(device.host, device.port)
                if (!saved.isNullOrBlank()) {
                    try {
                        val apps = client.listApps(saved)
                        rememberSession(device, saved)
                        postUi {
                            currentToken = saved
                            showRemote(device, saved, apps)
                        }
                        return@execute
                    } catch (e: TvClient.ApiException) {
                        if (e.apiCode != "unauthorized" && e.httpCode != 401) throw e
                    }
                }
                postUi { promptPin(device, null) }
            } catch (e: TvClient.ApiException) {
                postUi {
                    scannerStatus?.text = e.message ?: "Gagal terhubung ke TV"
                    Toast.makeText(this, e.message ?: "Gagal terhubung", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                postUi {
                    scannerStatus?.text = "Gagal terhubung: ${e.message}"
                }
            }
        }
    }

    private fun promptPin(device: TvDevice, errorMessage: String?) {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        input.filters = arrayOf(InputFilter.LengthFilter(6))
        input.hint = "6 digit PIN"
        input.gravity = Gravity.CENTER
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
        input.setSingleLine(true)

        val container = LinearLayout(this)
        container.setPadding(dp(24), dp(8), dp(24), 0)
        container.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val message = (if (errorMessage != null) "$errorMessage\n\n" else "") +
            "Lihat 6 digit PIN di layar TV (${device.name}), lalu ketik di sini."

        val dialog = AlertDialog.Builder(this)
            .setTitle("Masukkan PIN TV")
            .setMessage(message)
            .setView(container)
            .setPositiveButton("Pasang", null)
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = input.text.toString().trim()
                if (pin.length != 6) {
                    input.error = "PIN harus 6 digit"
                    return@setOnClickListener
                }
                dialog.dismiss()
                pairWithPin(device, pin)
            }
        }
        dialog.show()
    }

    private fun pairWithPin(device: TvDevice, pin: String) {
        scannerStatus?.text = "Memasangkan dengan ${device.name}..."
        executor.execute {
            try {
                val client = TvClient(device.host, device.port)
                val token = client.pair(pin)
                if (token.isBlank()) throw TvClient.ApiException("TV tidak mengirim token pairing")
                val apps = client.listApps(token)
                prefs.edit().putString(tokenKey(device), token).apply()
                rememberSession(device, token)
                postUi {
                    currentToken = token
                    showRemote(device, token, apps)
                }
            } catch (e: TvClient.ApiException) {
                postUi { promptPin(device, e.message ?: "Pairing gagal") }
            } catch (e: Exception) {
                postUi { promptPin(device, "Pairing gagal: ${e.message}") }
            }
        }
    }

    // ------------------------------------------------------------ remote screen

    private fun showRemote(device: TvDevice, token: String, apps: List<TvClient.AppInfo>) {
        stopDiscovery()
        currentDevice = device
        currentToken = token
        scannerStatus = null
        deviceListContainer = null
        recentContainer = null
        recentSection = null

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(24), dp(20), dp(28))
        root.setBackgroundColor(c(R.color.bg))

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val titleCol = LinearLayout(this)
        titleCol.orientation = LinearLayout.VERTICAL
        val title = tvLabel("Remot TV", 28f, bold = true)
        title.letterSpacing = -0.02f
        titleCol.addView(title)
        val sub = tvLabel("Terhubung ke ${device.name}", 13f, c(R.color.ok), bold = true)
        sub.setPadding(0, dp(3), 0, 0)
        titleCol.addView(sub)
        remoteSubtitle = sub
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val changeBtn = makeButton("Ganti TV", c(R.color.neutral), 44, 13.5f, strokeColor = c(R.color.outline))
        changeBtn.setOnClickListener { showScanner() }
        header.addView(changeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(header)

        val status = tvLabel("Siap digunakan.", 13f, c(R.color.accent), bold = true)
        val statusRow = LinearLayout(this)
        statusRow.orientation = LinearLayout.HORIZONTAL
        statusRow.gravity = Gravity.CENTER_VERTICAL
        statusRow.setPadding(dp(14), dp(8), dp(8), dp(8))
        statusRow.background = roundedBg(c(R.color.surface_low), 16, c(R.color.outline))
        statusRow.addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        remoteStatus = status
        val updateBtn = makeButton("Cek update", c(R.color.panel_strong), 34, 12f)
        updateBtn.setOnClickListener { manualCheckUpdate() }
        statusRow.addView(updateBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        root.addView(statusRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        val cancelBtn = makeButton("Batalkan penutupan", c(R.color.danger), 48, 14f, c(R.color.danger_text))
        cancelBtn.visibility = View.GONE
        cancelBtn.setOnClickListener {
            cancelBtn.visibility = View.GONE
            setRemoteStatus("Membatalkan penutupan...")
            executor.execute {
                try {
                    TvClient(device.host, device.port).cancelClose(token)
                    postUi { setRemoteStatus("Dibatalkan dari HP ✓") }
                    waitForIdleAndReload(device, token)
                } catch (e: Exception) {
                    postUi { setRemoteStatus("Gagal membatalkan: ${e.message}") }
                }
            }
        }
        root.addView(cancelBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        cancelCloseButton = cancelBtn

        // Navigasi dasar
        val navRow = LinearLayout(this)
        navRow.orientation = LinearLayout.HORIZONTAL
        val homeBtn = makeButton("Home", c(R.color.accent), 56, 16f, c(R.color.on_accent))
        homeBtn.setOnClickListener { sendAction(device, token, "Membuka Home...") { c -> c.action(token, "home") } }
        val backBtn = makeButton("Kembali", c(R.color.neutral), 56, 16f, strokeColor = c(R.color.outline))
        backBtn.setOnClickListener { sendAction(device, token, "Menekan Back...") { c -> c.action(token, "back") } }
        navRow.addView(homeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
        navRow.addView(backBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(navRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })

        // Volume: pil dengan tombol − dan + di sisi dan Bisukan di tengah
        val volRow = LinearLayout(this)
        volRow.orientation = LinearLayout.HORIZONTAL
        volRow.gravity = Gravity.CENTER_VERTICAL
        volRow.setPadding(dp(6), dp(6), dp(6), dp(6))
        volRow.background = roundedBg(c(R.color.panel), 999, c(R.color.outline))
        val volDown = makeButton("−", c(R.color.panel_strong), 48, 22f)
        volDown.setOnClickListener { sendAction(device, token, "Volume turun...") { c -> c.action(token, "volume_down") } }
        val mute = makeButton("Bisukan", Color.TRANSPARENT, 48, 15f, c(R.color.text_dim))
        mute.setOnClickListener { sendAction(device, token, "Mute / Unmute...") { c -> c.action(token, "mute") } }
        val volUp = makeButton("+", c(R.color.panel_strong), 48, 22f)
        volUp.setOnClickListener { sendAction(device, token, "Volume naik...") { c -> c.action(token, "volume_up") } }
        volRow.addView(volDown, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        volRow.addView(mute, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
        volRow.addView(volUp, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        root.addView(volRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        val closeAllBtn = makeButton("Tutup semua aplikasi", c(R.color.danger), 54, 15.5f, c(R.color.danger_text))
        closeAllBtn.setOnClickListener {
            sendAction(device, token, "Menutup semua aplikasi...", reloadAfter = true) { c -> c.closeAll(token) }
        }
        root.addView(closeAllBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        // Judul daftar + filter & muat ulang
        val listHeader = LinearLayout(this)
        listHeader.orientation = LinearLayout.HORIZONTAL
        listHeader.gravity = Gravity.CENTER_VERTICAL
        val section = tvLabel("Aplikasi (${apps.size})", 18f, bold = true)
        listHeader.addView(section, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        appsSectionLabel = section

        val toggleBtn = makeButton("Hanya berjalan", c(R.color.neutral), 40, 12.5f, strokeColor = c(R.color.outline))
        toggleBtn.setOnClickListener {
            showAllApps = !showAllApps
            updateToggleButton()
            refreshAppsList(device, token)
        }
        listHeader.addView(toggleBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        toggleAllButton = toggleBtn

        val refreshBtn = makeButton("Muat ulang", c(R.color.neutral), 40, 12.5f, strokeColor = c(R.color.outline))
        refreshBtn.setOnClickListener { refreshAppsList(device, token) }
        listHeader.addView(refreshBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(listHeader, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(22) })

        val appsContainer = LinearLayout(this)
        appsContainer.orientation = LinearLayout.VERTICAL
        root.addView(appsContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        remoteAppsContainer = appsContainer

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(c(R.color.bg))
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)

        fillApps(apps)
    }

    private fun labelSection(text: String): TextView {
        val t = tvLabel(text, 15f, bold = true)
        t.setPadding(0, dp(16), 0, dp(8))
        return t
    }

    private fun updateToggleButton() {
        toggleAllButton?.text = if (showAllApps) "Hanya Running" else "Tampilkan Semua"
        appsSectionLabel?.text = "Aplikasi di TV (${currentShownAppCount})"
    }

    private var currentShownAppCount: Int = 0

    private fun fillApps(apps: List<TvClient.AppInfo>) {
        val container = remoteAppsContainer ?: return
        container.removeAllViews()
        currentShownAppCount = apps.size
        toggleAllButton?.text = if (showAllApps) "Hanya Running" else "Tampilkan Semua"
        appsSectionLabel?.text = "Aplikasi di TV (${apps.size})"
        if (apps.isEmpty()) {
            val text = if (showAllApps) {
                "Tidak ada aplikasi yang bisa dibuka di TV."
            } else {
                "Tidak ada aplikasi yang kemungkinan berjalan. Tekan \"Tampilkan Semua\" untuk melihat seluruh aplikasi."
            }
            val empty = tvLabel(text, 13.5f, c(R.color.text_dim))
            empty.setPadding(dp(2), dp(8), 0, dp(8))
            container.addView(empty)
            return
        }
        val device = currentDevice
        val token = currentToken
        if (device == null || token == null) return

        for (app in apps) {
            val card = LinearLayout(this)
            card.orientation = LinearLayout.HORIZONTAL
            card.gravity = Gravity.CENTER_VERTICAL
            card.setPadding(dp(12), dp(12), dp(12), dp(12))
            card.background = roundedBg(c(R.color.panel), 22, c(R.color.outline))
            val lpCard = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lpCard.bottomMargin = dp(10)
            container.addView(card, lpCard)

            val avatar = tvLabel(app.label.take(1).uppercase(), 18f, c(R.color.on_primary_container), bold = true)
            avatar.gravity = Gravity.CENTER
            avatar.background = roundedBg(c(R.color.avatar), 16)
            card.addView(avatar, LinearLayout.LayoutParams(dp(48), dp(48)))

            val info = LinearLayout(this)
            info.orientation = LinearLayout.VERTICAL
            info.setPadding(dp(12), 0, dp(8), 0)
            val name = tvLabel(app.label, 16f, bold = true)
            name.maxLines = 1
            name.ellipsize = android.text.TextUtils.TruncateAt.END
            info.addView(name)
            if (app.active || app.stopped) {
                val state = tvLabel(
                    if (app.active) "Aktif" else "Berhenti",
                    11.5f,
                    c(if (app.active) R.color.ok else R.color.text_dim),
                    bold = true
                )
                state.setPadding(0, dp(3), 0, 0)
                info.addView(state)
            }
            card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val openBtn = makeButton("Buka", c(R.color.accent), 44, 14f, c(R.color.on_accent))
            openBtn.setOnClickListener {
                sendAction(device, token, "Membuka ${app.label}...") { c ->
                    c.action(token, "open", app.packageName)
                }
            }
            card.addView(openBtn, LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT))

            val closeBtn = makeButton("✕", c(R.color.danger), 44, 17f, c(R.color.danger_text))
            closeBtn.setPadding(0, 0, 0, 0)
            closeBtn.setOnClickListener {
                sendAction(device, token, "Menutup ${app.label}...", reloadAfter = true) { c ->
                    c.close(token, app.packageName)
                }
            }
            card.addView(closeBtn, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) })
        }
    }

    private fun setRemoteStatus(text: String) {
        remoteStatus?.text = text
    }

    private fun sendAction(
        device: TvDevice,
        token: String,
        pendingMessage: String,
        reloadAfter: Boolean = false,
        call: (TvClient) -> org.json.JSONObject
    ) {
        setRemoteStatus(pendingMessage)
        executor.execute {
            try {
                val client = TvClient(device.host, device.port)
                val res = call(client)
                val msg = res.optString("message", "")
                val count = res.optInt("count", 0)
                if (reloadAfter) {
                    postUi {
                        setRemoteStatus("TV sedang memproses force stop... daftar akan dimuat ulang otomatis.")
                        cancelCloseButton?.visibility = View.VISIBLE
                    }
                    waitForIdleAndReload(device, token)
                } else {
                    val done = when {
                        msg.isNotBlank() -> msg
                        count > 0 -> "$count aplikasi sedang ditutup satu per satu. Pantau layar TV."
                        else -> "Perintah terkirim ✓"
                    }
                    postUi { setRemoteStatus(done) }
                }
            } catch (e: TvClient.ApiException) {
                postUi {
                    if (e.apiCode == "unauthorized" || e.httpCode == 401) {
                        prefs.edit().remove(tokenKey(device)).apply()
                        Toast.makeText(this, "Sesi berakhir. Silakan pasangkan ulang.", Toast.LENGTH_LONG).show()
                        showScanner()
                    } else {
                        setRemoteStatus("Gagal: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                postUi { setRemoteStatus("Gagal: ${e.message}") }
            }
        }
    }

    /**
     * Dipanggil di thread executor setelah perintah tutup berhasil.
     * Menunggu antrean ForceStopService di TV selesai (GET /api/state), lalu memuat ulang daftar.
     */
    private fun waitForIdleAndReload(device: TvDevice, token: String) {
        try {
            val client = TvClient(device.host, device.port)
            Thread.sleep(1000L)
            var idleCount = 0
            for (i in 0 until 120) {
                val st = client.state(token)
                val busy = st.optBoolean("busy", false)
                if (busy) {
                    idleCount = 0
                } else {
                    idleCount++
                    if (idleCount >= 2) break
                }
                Thread.sleep(700L)
            }
            Thread.sleep(500L)
            val includeAll = showAllApps
            val apps = client.listApps(token, includeAll)
            postUi {
                cancelCloseButton?.visibility = View.GONE
                fillApps(apps)
                remoteSubtitle?.text = "Terhubung ke ${device.name}"
                setRemoteStatus("Daftar dimuat ulang setelah force stop ✓")
            }
        } catch (e: TvClient.ApiException) {
            postUi {
                cancelCloseButton?.visibility = View.GONE
                if (e.apiCode == "unauthorized" || e.httpCode == 401) {
                    prefs.edit().remove(tokenKey(device)).apply()
                    showScanner()
                } else {
                    setRemoteStatus("Selesai, tetapi gagal memuat ulang: ${e.message}")
                }
            }
        } catch (e: Exception) {
            postUi {
                cancelCloseButton?.visibility = View.GONE
                setRemoteStatus("Selesai, tetapi gagal memuat ulang: ${e.message}")
            }
        }
    }

    private fun refreshAppsList(device: TvDevice, token: String) {
        setRemoteStatus("Memuat ulang daftar aplikasi...")
        val includeAll = showAllApps
        executor.execute {
            try {
                val apps = TvClient(device.host, device.port).listApps(token, includeAll)
                postUi {
                    if (includeAll != showAllApps) return@postUi
                    fillApps(apps)
                    remoteSubtitle?.text = "Terhubung ke ${device.name}\n${device.host}:${device.port} • ${apps.size} aplikasi"
                    setRemoteStatus("Daftar aplikasi diperbarui ✓")
                }
            } catch (e: TvClient.ApiException) {
                postUi {
                    if (e.apiCode == "unauthorized" || e.httpCode == 401) {
                        prefs.edit().remove(tokenKey(device)).apply()
                        showScanner()
                    } else {
                        setRemoteStatus("Gagal memuat: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                postUi { setRemoteStatus("Gagal memuat: ${e.message}") }
            }
        }
    }

    // ------------------------------------------------------------ update

    private fun autoCheckUpdate() {
        val checker = UpdateChecker(applicationContext)
        if (!checker.shouldAutoCheck()) return
        checker.markAutoChecked()
        executor.execute {
            try {
                val info = checker.check() ?: return@execute
                if (info.version == checker.dismissedVersion()) return@execute
                postUi { showUpdateDialog(checker, info) }
            } catch (_: Exception) {
                // Gagal cek (offline / rate limit) tidak boleh crash.
            }
        }
    }

    private fun manualCheckUpdate() {
        val checker = UpdateChecker(applicationContext)
        Toast.makeText(this, "Mengecek update...", Toast.LENGTH_SHORT).show()
        scannerStatus?.text = "Mengecek update..."
        executor.execute {
            try {
                val info = checker.check()
                postUi {
                    if (info == null) {
                        val msg = "Sudah versi terbaru (${checker.currentVersion()})"
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        if (scannerStatus?.text == "Mengecek update...") scannerStatus?.text = msg
                    } else {
                        showUpdateDialog(checker, info)
                    }
                }
            } catch (e: UpdateChecker.NoReleaseException) {
                postUi {
                    val msg = "Belum ada rilis"
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    if (scannerStatus?.text == "Mengecek update...") scannerStatus?.text = msg
                }
            } catch (e: Exception) {
                postUi {
                    val msg = "Gagal cek update: ${e.message ?: "tidak ada koneksi"}"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    if (scannerStatus?.text == "Mengecek update...") scannerStatus?.text = msg
                }
            }
        }
    }

    private fun showUpdateDialog(checker: UpdateChecker, info: UpdateChecker.Info) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle("Update tersedia: v${info.version}")
            .setMessage("Versi terpasang ${checker.currentVersion()}. Unduh dan pasang remot-phone.apk?")
            .setNegativeButton("Nanti", null)
            .setPositiveButton("Unduh") { _, _ -> downloadAndInstall(checker, info) }
            .show()
    }

    private fun downloadAndInstall(checker: UpdateChecker, info: UpdateChecker.Info) {
        Toast.makeText(this, "Mengunduh update v${info.version}...", Toast.LENGTH_SHORT).show()
        executor.execute {
            try {
                val apk = checker.download(info)
                postUi {
                    if (isFinishing || isDestroyed) return@postUi
                    if (checker.needsInstallPermission()) {
                        Toast.makeText(this, "Izinkan pemasangan dari Remot TV, lalu cek update lagi.", Toast.LENGTH_LONG).show()
                        checker.openInstallPermissionSettings()
                    } else {
                        try {
                            checker.install(apk)
                        } catch (e: Exception) {
                            Toast.makeText(this, "Gagal membuka pemasang: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            } catch (e: Exception) {
                postUi { Toast.makeText(this, "Gagal unduh update: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    companion object {
        const val TV_SERVICE_TYPE = "_remotetv._tcp."
        const val KEY_RECENT = "recent_sessions"
    }
}
