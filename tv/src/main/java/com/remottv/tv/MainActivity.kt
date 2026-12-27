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
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

/**
 * Layar utama TV (landscape 16:9):
 * - Kiri (~70%): judul, satu baris tombol ringkas, grid aplikasi yang bisa di-scroll.
 * - Kanan (~30%): panel info sekunder (nama TV, IP, PIN, status aksesibilitas & usage).
 * Semua fitur bisa dipakai mandiri tanpa HP dan seluruh kontrol bisa dinavigasi D-pad.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var sideName: TextView
    private lateinit var sideAddress: TextView
    private lateinit var sidePin: TextView
    private lateinit var sideAccessibility: TextView
    private lateinit var sideUsage: TextView
    private var lastUsageAccess: Boolean? = null
    private lateinit var warningLine: TextView
    private lateinit var listStatus: TextView
    private lateinit var actionStatus: TextView
    private lateinit var grid: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var gridAdapter: AppGridAdapter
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

    private fun roundedBg(color: Int, radiusDp: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radiusDp).toFloat()
        return g
    }

    private fun makeButton(
        label: String,
        heightDp: Int = 44,
        textSizeSp: Float = 14f,
        style: Int = R.drawable.btn_bg,
        textColor: Int = R.color.text
    ): Button {
        val b = Button(this)
        b.text = label
        b.setTextColor(ContextCompat.getColor(this, textColor))
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        b.setTypeface(Typeface.DEFAULT_BOLD)
        b.isAllCaps = false
        b.background = ContextCompat.getDrawable(this, style)
        b.isFocusable = true
        b.isClickable = true
        b.minHeight = dp(heightDp)
        b.minimumHeight = dp(heightDp)
        b.minWidth = 0
        b.minimumWidth = 0
        b.setPadding(dp(8), 0, dp(8), 0)
        b.includeFontPadding = false
        return b
    }

    private fun textView(text: String, sizeSp: Float, colorRes: Int, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextColor(ContextCompat.getColor(this, colorRes))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD)
        t.includeFontPadding = false
        return t
    }

    private fun buildUi(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.HORIZONTAL
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.bg))
        root.setPadding(dp(24), dp(18), dp(24), dp(18))

        // ------------------------------------------------------ kiri: area utama (70%)
        val left = LinearLayout(this)
        left.orientation = LinearLayout.VERTICAL
        val lpLeft = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.45f)
        lpLeft.marginEnd = dp(18)
        root.addView(left, lpLeft)

        // Judul kecil + jumlah aplikasi di kanan.
        val titleRow = LinearLayout(this)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL
        val title = textView("Remot TV", 24f, R.color.text, bold = true)
        titleRow.addView(title)
        val subtitle = textView("  Tekan OK untuk memilih aplikasi", 12f, R.color.text_dim)
        titleRow.addView(subtitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        listStatus = textView("", 12f, R.color.text_dim)
        listStatus.gravity = Gravity.END
        listStatus.maxLines = 1
        titleRow.addView(listStatus)
        left.addView(titleRow)

        // Status aksi / peringatan aksesibilitas (satu baris).
        actionStatus = textView("", 13f, R.color.accent, bold = true)
        actionStatus.maxLines = 1
        actionStatus.setPadding(0, dp(4), 0, 0)
        left.addView(actionStatus)

        warningLine = textView("Aksesibilitas belum aktif — tombol Tutup tidak akan bekerja.", 12f, R.color.danger_text, bold = true)
        warningLine.maxLines = 1
        warningLine.setPadding(0, dp(4), 0, 0)
        warningLine.visibility = View.GONE
        left.addView(warningLine)

        // Satu baris tombol ringkas: utama, bahaya, lalu tombol kecil.
        val row1 = LinearLayout(this)
        row1.orientation = LinearLayout.HORIZONTAL
        row1.gravity = Gravity.CENTER_VERTICAL
        row1.addView(
            makeButton("Tutup Terpilih (0)", 46, 15f, R.drawable.btn_bg_accent, R.color.on_accent).also { btnCloseSelected = it },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f).apply { marginEnd = dp(8) }
        )
        btnCloseSelected.setOnClickListener { closeSelected() }
        val btnCloseAll = makeButton("Tutup Semua", 46, 15f, R.drawable.btn_danger, R.color.danger_text)
        btnCloseAll.setOnClickListener { confirmCloseAll() }
        row1.addView(
            btnCloseAll,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        btnToggleAll = makeButton("Tampilkan Semua", 40, 12f)
        btnToggleAll.setOnClickListener {
            showAll = !showAll
            selected.clear()
            updateSelectionButton()
            loadAppsAsync()
        }
        row1.addView(btnToggleAll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f).apply { marginEnd = dp(8) })
        val btnRefresh = makeButton("Muat Ulang", 40, 12f)
        btnRefresh.setOnClickListener {
            actionStatus.text = "Memuat ulang daftar..."
            loadAppsAsync()
        }
        row1.addView(btnRefresh, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f))
        left.addView(row1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // Grid aplikasi mengisi sisa tinggi, bisa di-scroll.
        val gridFrame = android.widget.FrameLayout(this)
        grid = RecyclerView(this)
        grid.layoutManager = GridLayoutManager(this, spanCount())
        gridAdapter = AppGridAdapter(this) { app -> toggleApp(app) }
        grid.adapter = gridAdapter
        grid.setHasFixedSize(true)
        grid.setBackgroundColor(Color.TRANSPARENT)
        grid.clipToPadding = false
        grid.setPadding(0, dp(10), 0, dp(4))
        grid.isFocusable = true
        grid.isFocusableInTouchMode = true
        grid.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        grid.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && grid.focusedChild == null) {
                grid.post {
                    val first = grid.layoutManager?.findViewByPosition(0)
                    (first ?: grid.getChildAt(0))?.let { if (!it.hasFocus()) it.requestFocus() }
                }
            }
        }
        gridFrame.addView(grid, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        emptyView = textView("Tidak ada aplikasi yang cocok untuk ditampilkan.", 15f, R.color.text_dim)
        emptyView.setPadding(dp(8), dp(24), dp(8), dp(8))
        emptyView.visibility = View.GONE
        gridFrame.addView(emptyView, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        left.addView(gridFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ------------------------------------------------------ kanan: panel info sekunder (30%)
        val sideScroll = ScrollView(this)
        sideScroll.isFillViewport = true
        sideScroll.setVerticalScrollBarEnabled(false)
        root.addView(sideScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.62f))

        val side = LinearLayout(this)
        side.orientation = LinearLayout.VERTICAL
        side.setPadding(dp(16), dp(14), dp(16), dp(14))
        side.background = roundedBg(ContextCompat.getColor(this, R.color.panel), 26)
        sideScroll.addView(side, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        side.addView(textView("Hubungkan HP ke", 11f, R.color.text_dim))
        sideName = textView(ServerState.tvName, 17f, R.color.text, bold = true)
        sideName.setPadding(0, dp(2), 0, 0)
        side.addView(sideName)
        sideAddress = textView("-", 13f, R.color.accent, bold = true)
        sideAddress.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        sideAddress.setTextIsSelectable(true)
        side.addView(sideAddress)

        val pinBox = LinearLayout(this)
        pinBox.orientation = LinearLayout.HORIZONTAL
        pinBox.gravity = Gravity.CENTER_VERTICAL
        pinBox.setPadding(dp(12), dp(8), dp(12), dp(8))
        pinBox.background = roundedBg(Color.parseColor("#3A2B24"), 18)
        val pinCol = LinearLayout(this)
        pinCol.orientation = LinearLayout.VERTICAL
        pinCol.addView(textView("PIN pairing", 11f, R.color.text_dim))
        sidePin = textView(ServerState.pin, 24f, R.color.text, bold = true)
        sidePin.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        pinCol.addView(sidePin)
        pinBox.addView(pinCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val btnPin = makeButton("PIN Baru", 38, 12f)
        btnPin.setOnClickListener {
            ServerState.newPin()
            refreshSide()
        }
        pinBox.addView(btnPin, LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT))
        side.addView(pinBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        val pinHint = textView("Berganti otomatis setelah dipakai pairing", 10f, R.color.text_dim)
        pinHint.setPadding(dp(2), dp(4), 0, 0)
        side.addView(pinHint)

        // Status aksesibilitas
        side.addView(statusCard("Aksesibilitas", true))
        val btnAccess = makeButton("Aktifkan Aksesibilitas", 40, 13f)
        btnAccess.setOnClickListener { openAccessibilitySettings() }
        side.addView(btnAccess, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // Status usage access
        side.addView(statusCard("Akses penggunaan", false))
        val btnSideUsage = makeButton("Pengaturan Usage Access", 40, 13f)
        btnSideUsage.setOnClickListener { openUsageAccessSettings() }
        side.addView(btnSideUsage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val guide = textView(
            "TV bisa dipakai mandiri tanpa HP. Tekan OK pada aplikasi untuk memilih, lalu \"Tutup Terpilih\". " +
                "Launcher, keyboard, aplikasi sistem, CetusPlay, dan Remot TV tidak pernah ditutup.",
            10f, R.color.text_dim
        )
        guide.setLineSpacing(0f, 1.15f)
        guide.setPadding(dp(2), dp(10), dp(2), 0)
        side.addView(guide)

        // Fokus awal D-pad ke tombol utama setelah view terpasang.
        root.post { if (!hasWindowFocus() || currentFocus == null) btnCloseSelected.requestFocus() }
        return root
    }

    private fun statusCard(title: String, accessibility: Boolean): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(12), dp(8), dp(12), dp(8))
        card.background = roundedBg(ContextCompat.getColor(this, R.color.panel_strong), 16)
        card.addView(textView(title, 13f, R.color.text, bold = true))
        val status = textView("", 12f, R.color.text_dim)
        status.maxLines = 2
        card.addView(status)
        if (accessibility) sideAccessibility = status else sideUsage = status
        return card.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        }
    }

    private fun spanCount(): Int {
        val w = resources.configuration.screenWidthDp
        val gridWidth = w * 0.70f
        return (gridWidth / 300f).toInt().coerceIn(2, 4)
    }

    // ------------------------------------------------------------ daftar aplikasi

    private fun loadAppsAsync() {
        val includeAll = showAll
        listStatus.text = "Memuat..."
        executor.execute {
            val apps = AppRepository.loadApps(applicationContext, includeAll)
            val usageOk = AppRepository.hasUsageAccess(applicationContext)
            handler.post {
                if (isFinishing || isDestroyed || includeAll != showAll) return@post
                currentApps = apps
                selected.retainAll(apps.map { it.packageName }.toSet())
                renderApps()
                val mode = if (showAll) "semua" else "berjalan"
                val sortInfo = if (usageOk) "urutan pemakaian" else "urutan default"
                listStatus.text = "${apps.size} $mode · $sortInfo"
                btnToggleAll.text = if (showAll) "Hanya Running" else "Tampilkan Semua"
                updateSelectionButton()
            }
        }
    }

    private fun renderApps() {
        gridAdapter.submit(currentApps, selected)
        emptyView.visibility = if (currentApps.isEmpty()) View.VISIBLE else View.GONE
        grid.visibility = if (currentApps.isEmpty()) View.INVISIBLE else View.VISIBLE
    }

    private fun toggleApp(app: TvApp) {
        if (selected.contains(app.packageName)) {
            selected.remove(app.packageName)
        } else {
            selected.add(app.packageName)
        }
        gridAdapter.submit(currentApps, selected)
        updateSelectionButton()
    }

    fun onGridFocusChanged(hasFocus: Boolean, label: String) {
        if (hasFocus) actionStatus.text = "Dipilih: $label — tekan OK untuk centang"
    }

    private fun updateSelectionButton() {
        btnCloseSelected.text = "Tutup Terpilih (${selected.size})"
    }

    // ------------------------------------------------------------ aksi tutup

    private fun confirmCloseAll() {
        if (currentApps.isEmpty()) {
            actionStatus.text = "Tidak ada aplikasi di daftar untuk ditutup."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Tutup semua aplikasi?")
            .setMessage("${currentApps.size} aplikasi di daftar akan ditutup paksa lewat Info aplikasi.")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Tutup Semua") { _, _ -> closeAll() }
            .show()
    }

    private fun closeSelected() {
        if (selected.isEmpty()) {
            actionStatus.text = "Pilih aplikasi dulu: sorot dengan D-pad lalu tekan OK."
            return
        }
        if (!ForceStopService.isReady()) {
            actionStatus.text = "Aksesibilitas belum aktif. Aktifkan dulu lewat panel kanan."
            return
        }
        val pkgs = selected.toList()
        if (ForceStopService.enqueue(pkgs)) {
            actionStatus.text = "Menutup ${pkgs.size} aplikasi terpilih..."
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
            actionStatus.text = "Aksesibilitas belum aktif. Aktifkan dulu lewat panel kanan."
            return
        }
        val pkgs = currentApps.map { it.packageName }
        if (ForceStopService.enqueue(pkgs)) {
            actionStatus.text = "Menutup semua aplikasi (${pkgs.size}) di daftar..."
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
            sideAccessibility.text = "Aktif, siap menutup aplikasi"
            sideAccessibility.setTextColor(ContextCompat.getColor(this, R.color.ok))
        } else if (enabled) {
            sideAccessibility.text = "Terdaftar, menunggu service..."
            sideAccessibility.setTextColor(ContextCompat.getColor(this, R.color.accent))
        } else {
            sideAccessibility.text = "Belum aktif"
            sideAccessibility.setTextColor(ContextCompat.getColor(this, R.color.danger_text))
        }
        warningLine.visibility = if (enabled && ready) View.GONE else View.VISIBLE

        if (AppRepository.hasUsageAccess(this)) {
            sideUsage.text = "Aktif, urut berdasarkan pemakaian"
            sideUsage.setTextColor(ContextCompat.getColor(this, R.color.ok))
        } else {
            sideUsage.text = "Belum aktif, urutan default"
            sideUsage.setTextColor(ContextCompat.getColor(this, R.color.accent))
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
