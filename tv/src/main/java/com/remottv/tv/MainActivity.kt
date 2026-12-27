package com.remottv.tv

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * Layar utama TV: daftar aplikasi running dengan ikon, multi-select via D-pad,
 * tombol Tutup Terpilih / Tutup Semua, serta panel samping berisi PIN & koneksi.
 * Semua fitur bisa dipakai mandiri tanpa HP.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var sideName: TextView
    private lateinit var sideAddress: TextView
    private lateinit var sidePin: TextView
    private lateinit var sideAccessibility: TextView
    private lateinit var sideUsage: TextView
    private var lastUsageAccess: Boolean? = null
    private lateinit var warningPanel: LinearLayout
    private lateinit var listStatus: TextView
    private lateinit var actionStatus: TextView
    private lateinit var appsContainer: LinearLayout
    private lateinit var btnCloseSelected: Button
    private lateinit var btnToggleAll: Button

    private val selected = LinkedHashSet<String>()
    private var currentApps: List<TvApp> = emptyList()
    private var showAll = false
    private var wasBusy = false

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private val refresher = object : Runnable {
        override fun run() {
            refreshSide()
            val usageNow = AppRepository.hasUsageAccess(this@MainActivity)
            val prevUsage = lastUsageAccess
            if (prevUsage != null && prevUsage != usageNow) {
                actionStatus.text = if (usageNow) {
                    "Izin Usage Access aktif — memuat ulang urutan berdasarkan pemakaian."
                } else {
                    "Izin Usage Access nonaktif — kembali ke urutan default."
                }
                loadAppsAsync()
            }
            lastUsageAccess = usageNow
            val busy = ForceStopService.isBusy()
            if (wasBusy && !busy) {
                wasBusy = false
                actionStatus.text = "Daftar dimuat ulang setelah force stop ✓"
                loadAppsAsync()
            }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        requestNotificationPermissionIfNeeded()
        startRemoteService()
        handler.post(refresher)
        loadAppsAsync()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresher)
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshSide()
    }

    // ------------------------------------------------------------ UI helpers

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

    private fun makeButton(label: String, heightDp: Int = 56, textSizeSp: Float = 16f): Button {
        val b = Button(this)
        b.text = label
        b.setTextColor(ContextCompat.getColor(this, R.color.text))
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        b.setTypeface(Typeface.DEFAULT_BOLD)
        b.isAllCaps = false
        b.background = ContextCompat.getDrawable(this, R.drawable.btn_bg)
        b.isFocusable = true
        b.isClickable = true
        b.minHeight = dp(heightDp)
        b.minimumHeight = dp(heightDp)
        b.setPadding(dp(12), 0, dp(12), 0)
        return b
    }

    private fun buildUi(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.HORIZONTAL
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.bg))
        root.setPadding(dp(24), dp(18), dp(24), dp(18))

        // ------------------------------------------------------ panel kiri
        val left = LinearLayout(this)
        left.orientation = LinearLayout.VERTICAL
        val lpLeft = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        lpLeft.marginEnd = dp(16)
        root.addView(left, lpLeft)

        val title = TextView(this)
        title.text = "Remot TV"
        title.setTextColor(ContextCompat.getColor(this, R.color.text))
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
        title.setTypeface(Typeface.DEFAULT_BOLD)
        left.addView(title)

        val subtitle = TextView(this)
        subtitle.text = "Pilih aplikasi dengan OK pada remote D-pad, lalu tekan Tutup Terpilih."
        subtitle.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        subtitle.setPadding(0, 0, 0, dp(8))
        left.addView(subtitle)

        // Peringatan aksesibilitas + tombol pengaturan.
        warningPanel = LinearLayout(this)
        warningPanel.orientation = LinearLayout.VERTICAL
        warningPanel.background = ContextCompat.getDrawable(this, R.drawable.warning_bg)
        warningPanel.setPadding(dp(14), dp(10), dp(14), dp(10))
        val warnText = TextView(this)
        warnText.text = "Aksesibilitas belum aktif. Tombol Tutup tidak akan bekerja sampai layanan ini diaktifkan."
        warnText.setTextColor(Color.parseColor("#FFD5D0"))
        warnText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        warnText.setTypeface(Typeface.DEFAULT_BOLD)
        warningPanel.addView(warnText)
        val warnBtn = makeButton("Buka Pengaturan Aksesibilitas", 46, 14f)
        warnBtn.setOnClickListener { openAccessibilitySettings() }
        val lpWarnBtn = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lpWarnBtn.topMargin = dp(8)
        warningPanel.addView(warnBtn, lpWarnBtn)
        val lpWarn = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lpWarn.bottomMargin = dp(8)
        left.addView(warningPanel, lpWarn)

        // Baris tombol aksi utama.
        val row1 = LinearLayout(this)
        row1.orientation = LinearLayout.HORIZONTAL
        btnCloseSelected = makeButton("Tutup Terpilih (0)", 58, 17f)
        btnCloseSelected.setOnClickListener { closeSelected() }
        val btnCloseAll = makeButton("Tutup Semua", 58, 17f)
        btnCloseAll.setOnClickListener { closeAll() }
        row1.addView(btnCloseSelected, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        row1.addView(btnCloseAll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        left.addView(row1)

        // Baris filter & utilitas.
        val row2 = LinearLayout(this)
        row2.orientation = LinearLayout.HORIZONTAL
        val lpRow2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lpRow2.topMargin = dp(8)
        btnToggleAll = makeButton("Tampilkan Semua", 48, 14f)
        btnToggleAll.setOnClickListener {
            showAll = !showAll
            selected.clear()
            updateSelectionButton()
            loadAppsAsync()
        }
        val btnUsage = makeButton("Izin Usage Access", 48, 14f)
        btnUsage.setOnClickListener { openUsageAccessSettings() }
        val btnRefresh = makeButton("Muat Ulang", 48, 14f)
        btnRefresh.setOnClickListener {
            actionStatus.text = "Memuat ulang daftar..."
            loadAppsAsync()
        }
        row2.addView(btnToggleAll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        row2.addView(btnUsage, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        row2.addView(btnRefresh, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        left.addView(row2, lpRow2)

        listStatus = TextView(this)
        listStatus.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
        listStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        listStatus.setPadding(0, dp(8), 0, dp(4))
        left.addView(listStatus)

        actionStatus = TextView(this)
        actionStatus.setTextColor(ContextCompat.getColor(this, R.color.accent))
        actionStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        actionStatus.setTypeface(Typeface.DEFAULT_BOLD)
        actionStatus.setPadding(0, 0, 0, dp(6))
        actionStatus.text = ""
        left.addView(actionStatus)

        val listScroll = ScrollView(this)
        listScroll.isFillViewport = false
        appsContainer = LinearLayout(this)
        appsContainer.orientation = LinearLayout.VERTICAL
        listScroll.addView(appsContainer)
        left.addView(listScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ------------------------------------------------------ panel kanan (samping)
        val sideScroll = ScrollView(this)
        val lpSide = LinearLayout.LayoutParams(dp(330), ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(sideScroll, lpSide)

        val side = LinearLayout(this)
        side.orientation = LinearLayout.VERTICAL
        side.setPadding(dp(18), dp(16), dp(18), dp(16))
        side.background = roundedBg(ContextCompat.getColor(this, R.color.panel), 14, Color.parseColor("#3A4C5E"))
        sideScroll.addView(side)

        val infoTitle = TextView(this)
        infoTitle.text = "INFO KONEKSI"
        infoTitle.setTextColor(ContextCompat.getColor(this, R.color.accent))
        infoTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        infoTitle.setTypeface(Typeface.DEFAULT_BOLD)
        side.addView(infoTitle)

        sideName = TextView(this)
        sideName.setTextColor(ContextCompat.getColor(this, R.color.text))
        sideName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        sideName.setTypeface(Typeface.DEFAULT_BOLD)
        sideName.setPadding(0, dp(4), 0, dp(8))
        side.addView(sideName)

        side.addView(smallLabel("Alamat server (untuk input manual di HP)"))
        sideAddress = TextView(this)
        sideAddress.setTextColor(ContextCompat.getColor(this, R.color.accent))
        sideAddress.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        sideAddress.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        sideAddress.setTextIsSelectable(true)
        sideAddress.setPadding(0, dp(2), 0, dp(10))
        side.addView(sideAddress)

        side.addView(smallLabel("PIN PAIRING (6 DIGIT)"))
        sidePin = TextView(this)
        sidePin.setTextColor(ContextCompat.getColor(this, R.color.text))
        sidePin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 36f)
        sidePin.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        sidePin.gravity = Gravity.CENTER
        sidePin.setPadding(0, dp(6), 0, dp(2))
        side.addView(sidePin)

        val pinHint = TextView(this)
        pinHint.text = "PIN berganti otomatis setelah dipakai pairing. Untuk memakai TV tanpa HP, PIN tidak diperlukan."
        pinHint.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
        pinHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        pinHint.gravity = Gravity.CENTER
        pinHint.setPadding(0, 0, 0, dp(8))
        side.addView(pinHint)

        val btnPin = makeButton("Buat PIN Baru", 48, 14f)
        btnPin.setOnClickListener {
            ServerState.newPin()
            refreshSide()
        }
        side.addView(btnPin, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val accessLabel = smallLabel("STATUS AKSESIBILITAS")
        accessLabel.setPadding(0, dp(14), 0, dp(2))
        side.addView(accessLabel)

        sideAccessibility = TextView(this)
        sideAccessibility.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        sideAccessibility.setTypeface(Typeface.DEFAULT_BOLD)
        sideAccessibility.setPadding(0, 0, 0, dp(6))
        side.addView(sideAccessibility)

        val btnAccess = makeButton("Aktifkan Aksesibilitas", 48, 14f)
        btnAccess.setOnClickListener { openAccessibilitySettings() }
        side.addView(btnAccess, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val usageLabel = smallLabel("STATUS USAGE ACCESS")
        usageLabel.setPadding(0, dp(14), 0, dp(2))
        side.addView(usageLabel)

        sideUsage = TextView(this)
        sideUsage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        sideUsage.setTypeface(Typeface.DEFAULT_BOLD)
        sideUsage.setPadding(0, 0, 0, dp(6))
        side.addView(sideUsage)

        val btnSideUsage = makeButton("Buka Pengaturan Usage Access", 48, 14f)
        btnSideUsage.setOnClickListener { openUsageAccessSettings() }
        side.addView(btnSideUsage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val guide = TextView(this)
        guide.text = "PANDUAN\n" +
            "1. Tekan \"Aktifkan Aksesibilitas\", pilih \"Remot TV — Kontrol Aplikasi\", lalu aktifkan.\n" +
            "2. Di daftar aplikasi, sorot dengan D-pad dan tekan OK untuk memilih ([✓]).\n" +
            "3. Tekan \"Tutup Terpilih\" atau \"Tutup Semua\". TV membuka Info aplikasi lalu menekan Force stop dan OK otomatis; tombol yang nonaktif dilewati.\n" +
            "4. \"Tampilkan Semua\" menampilkan aplikasi yang sedang berhenti. \"Izin Usage Access\" (opsional) membuat urutan berdasarkan pemakaian terakhir; jika menunya tidak ada, urutan default tetap dipakai.\n" +
            "5. Launcher, keyboard, aplikasi sistem, CetusPlay, dan Remot TV tidak pernah ditutup.\n\n" +
            "Aplikasi ini bisa dipakai mandiri tanpa HP. Server & PIN di samping hanya untuk mode remote dari HP."
        guide.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
        guide.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        guide.setLineSpacing(0f, 1.2f)
        guide.setPadding(0, dp(14), 0, 0)
        side.addView(guide)

        return root
    }

    private fun smallLabel(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        return t
    }

    // ------------------------------------------------------------ daftar aplikasi

    private fun loadAppsAsync() {
        val includeAll = showAll
        listStatus.text = "Memuat daftar aplikasi..."
        executor.execute {
            val apps = AppRepository.loadApps(applicationContext, includeAll)
            val usageOk = AppRepository.hasUsageAccess(applicationContext)
            handler.post {
                if (isFinishing || isDestroyed || includeAll != showAll) return@post
                currentApps = apps
                selected.retainAll(apps.map { it.packageName }.toSet())
                renderApps()
                val mode = if (showAll) "semua aplikasi (termasuk yang berhenti)" else "aplikasi yang kemungkinan berjalan"
                val sortInfo = if (usageOk) {
                    "Diurutkan berdasarkan Usage Access."
                } else {
                    "Izin Usage Access belum aktif — urutan default."
                }
                listStatus.text = "${apps.size} $mode. $sortInfo"
                btnToggleAll.text = if (showAll) "Hanya Running" else "Tampilkan Semua"
                updateSelectionButton()
            }
        }
    }

    private fun renderApps() {
        appsContainer.removeAllViews()
        if (currentApps.isEmpty()) {
            val empty = TextView(this)
            empty.text = "Tidak ada aplikasi yang cocok untuk ditampilkan."
            empty.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            empty.setPadding(dp(8), dp(16), dp(8), dp(16))
            appsContainer.addView(empty)
            return
        }
        for (app in currentApps) {
            val row = buildAppRow(app)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8)
            appsContainer.addView(row, lp)
        }
    }

    private fun buildAppRow(app: TvApp): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(12), dp(8), dp(12), dp(8))
        row.background = ContextCompat.getDrawable(this, R.drawable.row_bg)
        row.isFocusable = true
        row.isFocusableInTouchMode = true
        row.isClickable = true
        row.minimumHeight = dp(64)

        val isSelected = selected.contains(app.packageName)

        val marker = TextView(this)
        marker.text = if (isSelected) "[✓]" else "[ ]"
        marker.setTextColor(
            ContextCompat.getColor(this, if (isSelected) R.color.accent else R.color.text_dim)
        )
        marker.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        marker.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        marker.gravity = Gravity.CENTER
        row.addView(marker, LinearLayout.LayoutParams(dp(46), ViewGroup.LayoutParams.WRAP_CONTENT))

        val icon = ImageView(this)
        icon.layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        if (app.icon != null) {
            icon.setImageDrawable(app.icon)
        } else {
            icon.setImageResource(R.drawable.ic_launcher)
        }
        row.addView(icon)

        val name = TextView(this)
        name.text = app.label
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        name.setTypeface(Typeface.DEFAULT_BOLD)
        name.setTextColor(
            ContextCompat.getColor(this, if (isSelected) R.color.accent else R.color.text)
        )
        val lpName = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lpName.leftMargin = dp(12)
        lpName.rightMargin = dp(8)
        row.addView(name, lpName)

        if (app.active) {
            row.addView(badge("Aktif", "#173F2A", R.color.accent))
        } else if (app.stopped) {
            row.addView(badge("Berhenti", "#33404D", R.color.text_dim))
        }

        row.setOnClickListener {
            if (selected.contains(app.packageName)) {
                selected.remove(app.packageName)
            } else {
                selected.add(app.packageName)
            }
            val nowSelected = selected.contains(app.packageName)
            marker.text = if (nowSelected) "[✓]" else "[ ]"
            marker.setTextColor(ContextCompat.getColor(this, if (nowSelected) R.color.accent else R.color.text_dim))
            name.setTextColor(ContextCompat.getColor(this, if (nowSelected) R.color.accent else R.color.text))
            updateSelectionButton()
        }
        return row
    }

    private fun badge(text: String, bgHex: String, textColorRes: Int): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextColor(ContextCompat.getColor(this, textColorRes))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        t.setTypeface(Typeface.DEFAULT_BOLD)
        t.background = roundedBg(Color.parseColor(bgHex), 8)
        t.setPadding(dp(8), dp(3), dp(8), dp(3))
        return t
    }

    private fun updateSelectionButton() {
        btnCloseSelected.text = "Tutup Terpilih (${selected.size})"
    }

    // ------------------------------------------------------------ aksi tutup

    private fun closeSelected() {
        if (selected.isEmpty()) {
            actionStatus.text = "Pilih aplikasi dulu: sorot dengan D-pad lalu tekan OK."
            return
        }
        if (!ForceStopService.isReady()) {
            actionStatus.text = "Aksesibilitas belum aktif. Aktifkan dulu lewat tombol di atas."
            return
        }
        val pkgs = selected.toList()
        if (ForceStopService.enqueue(pkgs)) {
            actionStatus.text = "Menutup ${pkgs.size} aplikasi terpilih... daftar dimuat ulang setelah selesai."
            selected.clear()
            updateSelectionButton()
            renderApps()
            wasBusy = true
        } else {
            actionStatus.text = "Gagal mengirim antrean. Coba aktifkan ulang aksesibilitas."
        }
    }

    private fun closeAll() {
        if (currentApps.isEmpty()) {
            actionStatus.text = "Tidak ada aplikasi di daftar untuk ditutup."
            return
        }
        if (!ForceStopService.isReady()) {
            actionStatus.text = "Aksesibilitas belum aktif. Aktifkan dulu lewat tombol di atas."
            return
        }
        val pkgs = currentApps.map { it.packageName }
        if (ForceStopService.enqueue(pkgs)) {
            actionStatus.text = "Menutup semua aplikasi (${pkgs.size}) di daftar... daftar dimuat ulang setelah selesai."
            selected.clear()
            updateSelectionButton()
            renderApps()
            wasBusy = true
        } else {
            actionStatus.text = "Gagal mengirim antrean. Coba aktifkan ulang aksesibilitas."
        }
    }

    // ------------------------------------------------------------ status & pengaturan

    private fun refreshSide() {
        sideName.text = ServerState.tvName
        sideAddress.text = if (ServerState.running) ServerState.address() else "Server belum berjalan"
        sidePin.text = ServerState.pin

        val enabled = isAccessibilityEnabled()
        val ready = ForceStopService.isReady()
        if (enabled && ready) {
            sideAccessibility.text = "AKTIF ✓ — siap menutup aplikasi"
            sideAccessibility.setTextColor(ContextCompat.getColor(this, R.color.accent))
        } else if (enabled) {
            sideAccessibility.text = "Terdaftar, menunggu koneksi service..."
            sideAccessibility.setTextColor(Color.parseColor("#F1C40F"))
        } else {
            sideAccessibility.text = "BELUM AKTIF — tombol Tutup tidak bekerja"
            sideAccessibility.setTextColor(ContextCompat.getColor(this, R.color.danger))
        }
        warningPanel.visibility = if (enabled && ready) View.GONE else View.VISIBLE

        if (AppRepository.hasUsageAccess(this)) {
            sideUsage.text = "AKTIF ✓ — daftar diurutkan berdasarkan pemakaian terakhir"
            sideUsage.setTextColor(ContextCompat.getColor(this, R.color.accent))
        } else {
            sideUsage.text = "BELUM AKTIF — urutan default (Aktif lalu nama)"
            sideUsage.setTextColor(Color.parseColor("#F1C40F"))
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val component = ComponentName(this, ForceStopService::class.java)
        val expected = listOf(component.flattenToString(), component.flattenToShortString())
        val enabledServices = try {
            Settings.Secure.getString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
        } catch (_: Exception) {
            return false
        }
        return enabledServices.split(':').any { part -> expected.any { it.equals(part.trim(), true) } }
    }

    private fun openAccessibilitySettings() {
        try {
            val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (_: Exception) {
            try {
                val i = Intent(Settings.ACTION_SETTINGS)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
            } catch (_: Exception) {
            }
        }
    }

    private fun openUsageAccessSettings() {
        val unavailable = "Halaman Usage Access tidak tersedia di perangkat ini. Urutan default tetap dipakai."
        try {
            val i = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (_: ActivityNotFoundException) {
            actionStatus.text = unavailable
            Toast.makeText(this, unavailable, Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            actionStatus.text = unavailable
            Toast.makeText(this, unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun startRemoteService() {
        try {
            val svc = Intent(this, RemoteService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, svc)
            } else {
                startService(svc)
            }
        } catch (e: Exception) {
            ServerState.lastError = "Gagal memulai service: ${e.message}"
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    42
                )
            }
        }
    }
}
