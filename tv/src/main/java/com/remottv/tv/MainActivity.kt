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
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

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
    private lateinit var btnAccess: Button
    private lateinit var btnSideUsage: Button
    private lateinit var btnExceptions: Button
    private lateinit var btnUpdate: Button
    private var pendingResult: String? = null

    private val selected = LinkedHashSet<String>()
    private var currentApps: List<TvApp> = emptyList()
    private var showAll = false
    private var wasBusy = false

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val iconExecutor = Executors.newFixedThreadPool(2)

    private var rootView: View? = null
    private val iconRequested = HashSet<String>()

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
                actionStatus.text = pendingResult ?: "Daftar dimuat ulang setelah force stop ✓"
                pendingResult = null
                loadAppsAsync()
            }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Immersive fullscreen: layout menggambar di seluruh layar, termasuk area notch.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()
        setContentView(buildUi())
        requestNotificationPermissionIfNeeded()
        startRemoteService()
        handler.post(refresher)
        loadAppsAsync()
        handleResultIntent(intent)
        autoCheckUpdate()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleResultIntent(intent)
    }

    private fun handleResultIntent(intent: Intent?) {
        if (intent == null) return
        if (!intent.hasExtra(ForceStopService.EXTRA_CLOSED_OK)) return
        val ok = intent.getIntExtra(ForceStopService.EXTRA_CLOSED_OK, 0)
        val fail = intent.getIntExtra(ForceStopService.EXTRA_CLOSED_FAIL, 0)
        val cancelled = intent.getBooleanExtra(ForceStopService.EXTRA_CLOSED_CANCELLED, false)
        val text = if (cancelled) {
            "Dibatalkan: $ok berhasil, $fail gagal"
        } else if (fail == 0) {
            "Selesai: $ok berhasil, 0 gagal"
        } else {
            "Selesai: $ok berhasil, $fail gagal"
        }
        pendingResult = text
        actionStatus.text = text
        intent.removeExtra(ForceStopService.EXTRA_CLOSED_OK)
        loadAppsAsync()
    }

    private fun autoCheckUpdate() {
        val checker = UpdateChecker(applicationContext)
        if (!checker.shouldAutoCheck()) return
        checker.markAutoChecked()
        Thread {
            try {
                val info = checker.check() ?: return@Thread
                if (info.version == checker.dismissedVersion()) return@Thread
                handler.post {
                    if (!isFinishing && !isDestroyed) showUpdateDialog(checker, info, auto = true)
                }
            } catch (_: Exception) {
                // Gagal cek (offline / rate limit) tidak boleh crash.
            }
        }.start()
    }

    private fun manualCheckUpdate() {
        val checker = UpdateChecker(applicationContext)
        actionStatus.text = "Mengecek update..."
        Thread {
            try {
                val info = checker.check()
                handler.post {
                    if (isFinishing || isDestroyed) return@post
                    if (info == null) {
                        actionStatus.text = "Sudah versi terbaru (${checker.currentVersion()})"
                    } else {
                        showUpdateDialog(checker, info, auto = false)
                    }
                }
            } catch (e: UpdateChecker.NoReleaseException) {
                handler.post {
                    if (!isFinishing && !isDestroyed) actionStatus.text = "Belum ada rilis"
                }
            } catch (e: Exception) {
                handler.post {
                    if (!isFinishing && !isDestroyed) actionStatus.text = "Gagal cek update: ${e.message ?: "tidak ada koneksi"}"
                }
            }
        }.start()
    }

    private fun showUpdateDialog(checker: UpdateChecker, info: UpdateChecker.Info, auto: Boolean) {
        AlertDialog.Builder(this)
            .setTitle("Update tersedia: v${info.version}")
            .setMessage("Versi terpasang ${checker.currentVersion()}. Unduh dan pasang remot-tv.apk?")
            .setNegativeButton("Nanti", null)
            .setPositiveButton("Unduh") { _, _ -> downloadAndInstall(checker, info) }
            .show()
    }

    private fun downloadAndInstall(checker: UpdateChecker, info: UpdateChecker.Info) {
        actionStatus.text = "Mengunduh update v${info.version}..."
        Thread {
            try {
                val apk = checker.download(info)
                handler.post {
                    if (isFinishing || isDestroyed) return@post
                    if (checker.needsInstallPermission()) {
                        actionStatus.text = "Izinkan pemasangan dari Remot TV, lalu cek update lagi."
                        checker.openInstallPermissionSettings()
                    } else {
                        actionStatus.text = "Membuka pemasang untuk v${info.version}..."
                        try {
                            checker.install(apk)
                        } catch (e: Exception) {
                            actionStatus.text = "Gagal membuka pemasang: ${e.message}"
                        }
                    }
                }
            } catch (e: Exception) {
                handler.post {
                    if (!isFinishing && !isDestroyed) actionStatus.text = "Gagal unduh update: ${e.message}"
                }
            }
        }.start()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresher)
        executor.shutdownNow()
        iconExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        refreshSide()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        try {
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } catch (_: Exception) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }

    // ------------------------------------------------------------ UI helpers

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
        ).toInt()
    }

    private fun roundedBg(color: Int, radiusDp: Int, strokeColor: Int? = null): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) g.setStroke(dp(1), strokeColor)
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
        b.letterSpacing = 0.01f
        b.background = ContextCompat.getDrawable(this, style)
        b.isFocusable = true
        b.isClickable = true
        b.minHeight = dp(heightDp)
        b.minimumHeight = dp(heightDp)
        b.minWidth = 0
        b.minimumWidth = 0
        b.setPadding(dp(12), 0, dp(12), 0)
        b.includeFontPadding = false
        b.stateListAnimator = null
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
        root.fitsSystemWindows = false
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.bg))
        rootView = root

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
        val title = textView("Remot TV", 26f, R.color.text, bold = true)
        title.letterSpacing = -0.02f
        titleRow.addView(title)
        val subtitle = textView("  ·  Tekan OK untuk memilih", 12f, R.color.text_dim)
        titleRow.addView(subtitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        listStatus = textView("", 12f, R.color.text_dim)
        listStatus.gravity = Gravity.END
        listStatus.maxLines = 1
        titleRow.addView(listStatus)
        left.addView(titleRow)

        // Status aksi / peringatan aksesibilitas (satu baris).
        actionStatus = textView("", 13f, R.color.accent, bold = true)
        actionStatus.maxLines = 1
        actionStatus.setPadding(0, dp(6), 0, 0)
        left.addView(actionStatus)

        warningLine = textView("Aksesibilitas belum aktif — tombol Tutup tidak akan bekerja.", 12f, R.color.danger_text, bold = true)
        warningLine.maxLines = 1
        warningLine.background = roundedBg(ContextCompat.getColor(this, R.color.danger), 12)
        warningLine.setPadding(dp(12), dp(6), dp(12), dp(6))
        warningLine.visibility = View.GONE
        left.addView(
            warningLine,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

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
        row1.addView(btnRefresh, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f).apply { marginEnd = dp(8) })
        btnExceptions = makeButton("Pengecualian (0)", 40, 12f)
        btnExceptions.setOnClickListener { showExceptionsDialog() }
        row1.addView(btnExceptions, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f))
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
        grid.setPadding(0, dp(10), 0, dp(18))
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
        sideScroll.clipToPadding = false
        sideScroll.setVerticalScrollBarEnabled(false)
        sideScroll.setPadding(0, 0, 0, dp(18))
        root.addView(sideScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.62f))

        val side = LinearLayout(this)
        side.orientation = LinearLayout.VERTICAL
        side.setPadding(dp(16), dp(14), dp(16), dp(14))
        side.background = roundedBg(
            ContextCompat.getColor(this, R.color.panel),
            24,
            ContextCompat.getColor(this, R.color.outline)
        )
        sideScroll.addView(side, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        side.addView(textView("Hubungkan HP ke", 11f, R.color.text_dim))
        sideName = textView(ServerState.tvName, 17f, R.color.text, bold = true)
        sideName.maxLines = 1
        sideName.ellipsize = TextUtils.TruncateAt.END
        sideName.setPadding(0, dp(2), 0, 0)
        side.addView(sideName)
        sideAddress = textView("-", 13f, R.color.accent, bold = true)
        sideAddress.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        sideAddress.setSingleLine(true)
        sideAddress.setTextIsSelectable(true)
        sideAddress.setPadding(0, dp(2), 0, 0)
        side.addView(sideAddress)

        val pinBox = LinearLayout(this)
        pinBox.orientation = LinearLayout.HORIZONTAL
        pinBox.gravity = Gravity.CENTER_VERTICAL
        pinBox.setPadding(dp(12), dp(8), dp(8), dp(8))
        pinBox.background = roundedBg(
            ContextCompat.getColor(this, R.color.panel_strong),
            18,
            ContextCompat.getColor(this, R.color.outline)
        )
        val pinCol = LinearLayout(this)
        pinCol.orientation = LinearLayout.VERTICAL
        pinCol.addView(textView("PIN pairing", 10f, R.color.text_dim))
        sidePin = textView(ServerState.pin, 24f, R.color.text, bold = true)
        sidePin.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        sidePin.letterSpacing = 0.12f
        sidePin.setPadding(0, dp(2), 0, 0)
        pinCol.addView(sidePin)
        pinBox.addView(pinCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val btnPin = makeButton("PIN Baru", 36, 12f)
        btnPin.setOnClickListener {
            ServerState.newPin()
            refreshSide()
        }
        pinBox.addView(btnPin, LinearLayout.LayoutParams(dp(82), ViewGroup.LayoutParams.WRAP_CONTENT))
        side.addView(pinBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        val pinHint = textView("Berganti otomatis setelah dipakai pairing", 10f, R.color.text_dim)
        pinHint.maxLines = 1
        pinHint.setPadding(dp(2), dp(4), 0, 0)
        side.addView(pinHint)

        // Status aksesibilitas (tombol aktivasi hanya tampil bila belum aktif).
        side.addView(statusCard("Aksesibilitas", true))
        btnAccess = makeButton("Aktifkan Aksesibilitas", 38, 12.5f)
        btnAccess.setOnClickListener { openAccessibilitySettings() }
        side.addView(btnAccess, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        // Status usage access (tombol pengaturan hanya tampil bila belum aktif).
        side.addView(statusCard("Akses penggunaan", false))
        btnSideUsage = makeButton("Pengaturan Usage Access", 38, 12.5f)
        btnSideUsage.setOnClickListener { openUsageAccessSettings() }
        side.addView(btnSideUsage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        btnUpdate = makeButton("Cek update", 36, 12f)
        btnUpdate.setOnClickListener { manualCheckUpdate() }
        side.addView(btnUpdate, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        // Insets system bar + notch diterapkan lewat listener; padding bawah ada di grid & panel.
        // Wajib lewat ViewCompat agar parameter insets adalah WindowInsetsCompat (aman di API 24-28),
        // bukan android.view.WindowInsets platform yang getInsets(int)-nya baru ada API 29.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(dp(24) + bars.left, dp(18) + bars.top, dp(24) + bars.right, 0)
            grid.setPadding(0, dp(10), 0, dp(18) + bars.bottom)
            sideScroll.setPadding(0, 0, 0, dp(18) + bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
        // Fokus awal D-pad ke tombol utama setelah view terpasang.
        root.post { if (!hasWindowFocus() || currentFocus == null) btnCloseSelected.requestFocus() }
        return root
    }

    private fun statusCard(title: String, accessibility: Boolean): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(12), dp(8), dp(12), dp(8))
        card.background = roundedBg(
            ContextCompat.getColor(this, R.color.panel_strong),
            16,
            ContextCompat.getColor(this, R.color.outline)
        )
        card.addView(textView(title, 12.5f, R.color.text, bold = true))
        val status = textView("", 11.5f, R.color.text_dim)
        status.maxLines = 1
        status.ellipsize = TextUtils.TruncateAt.END
        status.setPadding(0, dp(2), 0, 0)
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
                loadIconsAsync(apps)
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

    /** Muat ikon aplikasi secara async (cache di AppIconCache), lalu update item tanpa mengganggu fokus. */
    private fun loadIconsAsync(apps: List<TvApp>) {
        for (app in apps) {
            if (app.icon != null) continue
            val pkg = app.packageName
            val cached = AppIconCache.peek(pkg)
            if (cached != null) {
                currentApps = currentApps.map { if (it.packageName == pkg) it.copy(icon = cached) else it }
                gridAdapter.updateIcon(pkg, cached)
                continue
            }
            if (!iconRequested.add(pkg)) continue
            iconExecutor.execute {
                val d = AppRepository.loadIcon(applicationContext, pkg)
                handler.post {
                    if (isFinishing || isDestroyed) return@post
                    if (d != null) {
                        currentApps = currentApps.map { if (it.packageName == pkg) it.copy(icon = d) else it }
                        gridAdapter.updateIcon(pkg, d)
                    } else {
                        iconRequested.remove(pkg)
                    }
                }
            }
        }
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
        val pkgs = Exclusions.filterCloseAll(this, currentApps.map { it.packageName })
        if (pkgs.isEmpty()) {
            actionStatus.text = "Semua aplikasi ada di daftar pengecualian."
            return
        }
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
        btnAccess.visibility = if (enabled && ready) View.GONE else View.VISIBLE

        if (AppRepository.hasUsageAccess(this)) {
            sideUsage.text = "Aktif · urut pemakaian"
            sideUsage.setTextColor(ContextCompat.getColor(this, R.color.ok))
            btnSideUsage.visibility = View.GONE
        } else {
            sideUsage.text = "Belum aktif · urutan default"
            sideUsage.setTextColor(ContextCompat.getColor(this, R.color.accent))
            btnSideUsage.visibility = View.VISIBLE
        }
        btnExceptions.text = "Pengecualian (${Exclusions.load(this).size})"
    }

    private fun showExceptionsDialog() {
        val apps = currentApps
        if (apps.isEmpty()) {
            actionStatus.text = "Tidak ada aplikasi di daftar."
            return
        }
        val excluded = Exclusions.load(this).toMutableSet()
        val labels = apps.map { it.label }.toTypedArray()
        val checked = apps.map { excluded.contains(it.packageName) }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle("Pengecualian Tutup Semua")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val pkg = apps[which].packageName
                if (isChecked) excluded.add(pkg) else excluded.remove(pkg)
                Exclusions.save(applicationContext, excluded)
                btnExceptions.text = "Pengecualian (${excluded.size})"
            }
            .setPositiveButton("Selesai", null)
            .show()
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
