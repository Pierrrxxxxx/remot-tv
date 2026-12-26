package com.remottv.phone

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
    private var remoteStatus: TextView? = null
    private var remoteAppsContainer: LinearLayout? = null
    private var remoteSubtitle: TextView? = null
    private var toggleAllButton: Button? = null
    private var appsSectionLabel: TextView? = null
    private var showAllApps = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("remot_tv", MODE_PRIVATE)
        acquireMulticastLock()
        showScanner()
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

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
        ).toInt()
    }

    private fun roundedBg(color: Int, radiusDp: Int = 12, strokeColor: Int? = null): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) g.setStroke(dp(1), strokeColor)
        return g
    }

    private fun makeButton(label: String, bgColor: Int, heightDp: Int = 60, textSizeSp: Float = 17f): Button {
        val b = Button(this)
        b.text = label
        b.setTextColor(Color.WHITE)
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        b.setTypeface(Typeface.DEFAULT_BOLD)
        b.isAllCaps = false
        b.background = roundedBg(bgColor)
        b.setPadding(dp(10), 0, dp(10), 0)
        b.minHeight = dp(heightDp)
        b.minimumHeight = dp(heightDp)
        return b
    }

    private fun tvLabel(text: String, sizeSp: Float, color: Int = Color.parseColor("#F2F6FA"), bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        t.setTextColor(color)
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD)
        return t
    }

    // ------------------------------------------------------------ scanner

    private fun showScanner() {
        currentDevice = null
        currentToken = null
        scannerStatus = null
        deviceListContainer = null
        remoteStatus = null
        remoteAppsContainer = null
        remoteSubtitle = null
        toggleAllButton = null
        appsSectionLabel = null
        showAllApps = false

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(18), dp(20), dp(18), dp(24))
        root.setBackgroundColor(Color.parseColor("#0F1720"))

        val title = tvLabel("Remot TV", 28f, bold = true)
        root.addView(title)

        val sub = tvLabel(
            "Kendalikan aplikasi di Android TV dari HP ini. Pastikan HP dan TV tersambung ke Wi-Fi yang sama.",
            15f, Color.parseColor("#9FB0C0")
        )
        sub.setPadding(0, dp(4), 0, dp(14))
        root.addView(sub)

        val status = tvLabel("Mencari TV di jaringan...", 15f, Color.parseColor("#F1C40F"), bold = true)
        status.setPadding(0, 0, 0, dp(8))
        root.addView(status)
        scannerStatus = status

        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        root.addView(list)
        deviceListContainer = list

        val manualTitle = tvLabel("Tidak muncul otomatis? Masukkan IP TV", 15f, bold = true)
        manualTitle.setPadding(0, dp(18), 0, dp(6))
        root.addView(manualTitle)

        val manualInput = EditText(this)
        manualInput.hint = "Contoh: 192.168.1.10:8080"
        manualInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        manualInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        manualInput.setSingleLine(true)
        manualInput.setTextColor(Color.parseColor("#F2F6FA"))
        manualInput.setHintTextColor(Color.parseColor("#7F93A6"))
        manualInput.background = roundedBg(Color.parseColor("#1B2735"), 10, Color.parseColor("#3A4C5E"))
        manualInput.setPadding(dp(14), dp(12), dp(14), dp(12))
        root.addView(manualInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val hint = tvLabel("Lihat Alamat di layar TV. Jika port tidak ditulis, dipakai port 8080.", 12f, Color.parseColor("#7F93A6"))
        hint.setPadding(0, dp(4), 0, dp(10))
        root.addView(hint)

        val connectBtn = makeButton("Hubungkan", Color.parseColor("#1E8E4E"), 58)
        connectBtn.setOnClickListener {
            hideKeyboard(manualInput)
            val parsed = parseAddress(manualInput.text.toString())
            if (parsed == null) {
                manualInput.error = "Alamat tidak valid. Contoh: 192.168.1.10:8080"
            } else {
                connectTo(TvDevice("TV Manual", parsed.first, parsed.second))
            }
        }
        root.addView(connectBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val searchBtn = makeButton("Cari Lagi", Color.parseColor("#2A3A4A"), 52, 16f)
        searchBtn.setOnClickListener { startDiscovery() }
        val lpSearch = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lpSearch.topMargin = dp(10)
        root.addView(searchBtn, lpSearch)

        val tips = tvLabel(
            "Langkah di TV:\n" +
                "1. Buka aplikasi Remot TV di TV.\n" +
                "2. Tekan \"Aktifkan Aksesibilitas\" lalu aktifkan \"Remot TV — Kontrol Aplikasi\".\n" +
                "3. Lihat 6 digit PIN di layar TV, lalu pilih TV di atas dan masukkan PIN.\n\n" +
                "Anda hanya perlu pairing sekali. Setelah itu HP langsung terhubung.",
            13f, Color.parseColor("#9FB0C0")
        )
        tips.setLineSpacing(0f, 1.2f)
        tips.setPadding(0, dp(20), 0, 0)
        root.addView(tips)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.parseColor("#0F1720"))
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)

        renderDeviceList()
        startDiscovery()
    }

    private fun renderDeviceList() {
        val container = deviceListContainer ?: return
        container.removeAllViews()
        if (devices.isEmpty()) {
            val empty = tvLabel("Belum ada TV ditemukan. Tunggu sebentar atau tekan \"Cari Lagi\".", 14f, Color.parseColor("#9FB0C0"))
            empty.setPadding(0, dp(6), 0, dp(6))
            container.addView(empty)
            return
        }
        for (d in devices) {
            val b = makeButton("${d.name}\n${d.host}:${d.port}", Color.parseColor("#1B2735"), 68, 17f)
            b.background = roundedBg(Color.parseColor("#1B2735"), 12, Color.parseColor("#3A4C5E"))
            b.setOnClickListener { connectTo(d) }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8)
            container.addView(b, lp)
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

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(16), dp(16), dp(24))
        root.setBackgroundColor(Color.parseColor("#0F1720"))

        val title = tvLabel("Remot TV", 26f, bold = true)
        root.addView(title)

        val sub = tvLabel("Terhubung ke ${device.name}\n${device.host}:${device.port}", 13f, Color.parseColor("#9FB0C0"))
        sub.setPadding(0, dp(2), 0, dp(8))
        root.addView(sub)
        remoteSubtitle = sub

        val status = tvLabel("Siap digunakan.", 14f, Color.parseColor("#F1C40F"), bold = true)
        status.setPadding(0, 0, 0, dp(10))
        root.addView(status)
        remoteStatus = status

        // Navigasi dasar
        root.addView(labelSection("Navigasi TV"))
        val navRow = LinearLayout(this)
        navRow.orientation = LinearLayout.HORIZONTAL
        val homeBtn = makeButton("⌂  Home", Color.parseColor("#2471A3"), 62)
        homeBtn.setOnClickListener { sendAction(device, token, "Membuka Home...") { c -> c.action(token, "home") } }
        val backBtn = makeButton("↩  Back", Color.parseColor("#2471A3"), 62)
        backBtn.setOnClickListener { sendAction(device, token, "Menekan Back...") { c -> c.action(token, "back") } }
        navRow.addView(homeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        navRow.addView(backBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(navRow)

        root.addView(labelSection("Volume"))
        val volRow = LinearLayout(this)
        volRow.orientation = LinearLayout.HORIZONTAL
        val volDown = makeButton("VOL −", Color.parseColor("#2A3A4A"), 58)
        volDown.setOnClickListener { sendAction(device, token, "Volume turun...") { c -> c.action(token, "volume_down") } }
        val mute = makeButton("Mute", Color.parseColor("#2A3A4A"), 58)
        mute.setOnClickListener { sendAction(device, token, "Mute / Unmute...") { c -> c.action(token, "mute") } }
        val volUp = makeButton("VOL +", Color.parseColor("#2A3A4A"), 58)
        volUp.setOnClickListener { sendAction(device, token, "Volume naik...") { c -> c.action(token, "volume_up") } }
        volRow.addView(volDown, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        volRow.addView(mute, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        volRow.addView(volUp, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(volRow)

        val closeAllBtn = makeButton("TUTUP SEMUA APLIKASI", Color.parseColor("#C0392B"), 70, 19f)
        closeAllBtn.setOnClickListener {
            sendAction(device, token, "Menutup semua aplikasi...", reloadAfter = true) { c -> c.closeAll(token) }
        }
        val lpCloseAll = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lpCloseAll.topMargin = dp(16)
        root.addView(closeAllBtn, lpCloseAll)

        val toggleBtn = makeButton("Tampilkan Semua", Color.parseColor("#2A3A4A"), 48, 14f)
        toggleBtn.setOnClickListener {
            showAllApps = !showAllApps
            updateToggleButton()
            refreshAppsList(device, token)
        }
        val lpToggle = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lpToggle.topMargin = dp(8)
        root.addView(toggleBtn, lpToggle)
        toggleAllButton = toggleBtn

        val utilityRow = LinearLayout(this)
        utilityRow.orientation = LinearLayout.HORIZONTAL
        val lpUtil = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lpUtil.topMargin = dp(8)
        val refreshBtn = makeButton("Muat Ulang Daftar", Color.parseColor("#2A3A4A"), 48, 14f)
        refreshBtn.setOnClickListener { refreshAppsList(device, token) }
        val changeBtn = makeButton("Ganti TV", Color.parseColor("#2A3A4A"), 48, 14f)
        changeBtn.setOnClickListener { showScanner() }
        utilityRow.addView(refreshBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        utilityRow.addView(changeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(utilityRow, lpUtil)

        val section = labelSection("Aplikasi di TV (${apps.size})")
        root.addView(section)
        appsSectionLabel = section

        val appsContainer = LinearLayout(this)
        appsContainer.orientation = LinearLayout.VERTICAL
        root.addView(appsContainer)
        remoteAppsContainer = appsContainer

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.parseColor("#0F1720"))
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
            val empty = tvLabel(text, 14f, Color.parseColor("#9FB0C0"))
            empty.setPadding(0, dp(8), 0, dp(8))
            container.addView(empty)
            return
        }
        val device = currentDevice
        val token = currentToken
        if (device == null || token == null) return

        for (app in apps) {
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.setPadding(dp(14), dp(12), dp(14), dp(12))
            card.background = roundedBg(Color.parseColor("#1B2735"), 14, Color.parseColor("#3A4C5E"))
            val lpCard = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lpCard.bottomMargin = dp(10)
            container.addView(card, lpCard)

            val nameRow = LinearLayout(this)
            nameRow.orientation = LinearLayout.HORIZONTAL
            nameRow.gravity = Gravity.CENTER_VERTICAL
            val name = tvLabel(app.label, 18f, bold = true)
            nameRow.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (app.active) {
                val badge = tvLabel("Aktif", 12f, Color.parseColor("#2ECC71"), bold = true)
                badge.background = roundedBg(Color.parseColor("#173F2A"), 8)
                badge.setPadding(dp(8), dp(3), dp(8), dp(3))
                nameRow.addView(badge)
            } else if (app.stopped) {
                val badge = tvLabel("Berhenti", 12f, Color.parseColor("#9FB0C0"), bold = true)
                badge.background = roundedBg(Color.parseColor("#33404D"), 8)
                badge.setPadding(dp(8), dp(3), dp(8), dp(3))
                nameRow.addView(badge)
            }
            card.addView(nameRow)

            val pkg = tvLabel(app.packageName, 11f, Color.parseColor("#7F93A6"))
            pkg.setPadding(0, dp(2), 0, dp(8))
            card.addView(pkg)

            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL

            val openBtn = makeButton("BUKA", Color.parseColor("#1E8E4E"), 60, 18f)
            openBtn.setOnClickListener {
                sendAction(device, token, "Membuka ${app.label}...") { c ->
                    c.action(token, "open", app.packageName)
                }
            }
            val closeBtn = makeButton("TUTUP", Color.parseColor("#C0392B"), 60, 18f)
            closeBtn.setOnClickListener {
                sendAction(device, token, "Menutup ${app.label}...", reloadAfter = true) { c ->
                    c.close(token, app.packageName)
                }
            }
            row.addView(openBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            row.addView(closeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(row)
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
                    postUi { setRemoteStatus("TV sedang memproses force stop... daftar akan dimuat ulang otomatis.") }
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
                fillApps(apps)
                remoteSubtitle?.text = "Terhubung ke ${device.name}\n${device.host}:${device.port} • ${apps.size} aplikasi"
                setRemoteStatus("Daftar dimuat ulang setelah force stop ✓")
            }
        } catch (e: TvClient.ApiException) {
            postUi {
                if (e.apiCode == "unauthorized" || e.httpCode == 401) {
                    prefs.edit().remove(tokenKey(device)).apply()
                    showScanner()
                } else {
                    setRemoteStatus("Selesai, tetapi gagal memuat ulang: ${e.message}")
                }
            }
        } catch (e: Exception) {
            postUi { setRemoteStatus("Selesai, tetapi gagal memuat ulang: ${e.message}") }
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

    companion object {
        const val TV_SERVICE_TYPE = "_remotetv._tcp."
    }
}
