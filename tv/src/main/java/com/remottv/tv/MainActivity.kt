package com.remottv.tv

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var addressText: TextView
    private lateinit var pinText: TextView
    private lateinit var accessibilityText: TextView
    private lateinit var serverErrorText: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val refresher = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        requestNotificationPermissionIfNeeded()
        startRemoteService()
        handler.post(refresher)
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresher)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
        ).toInt()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(48), dp(32), dp(48), dp(32))
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.bg))

        val title = TextView(this)
        title.text = "Remot TV — Penerima"
        title.setTextColor(ContextCompat.getColor(this, R.color.text))
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        title.setTypeface(Typeface.DEFAULT_BOLD)
        root.addView(title)

        val subtitle = TextView(this)
        subtitle.text = "Kendalikan aplikasi TV ini dari HP di jaringan Wi-Fi yang sama. Tanpa root, tanpa ADB."
        subtitle.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        subtitle.setPadding(0, dp(4), 0, dp(16))
        root.addView(subtitle)

        val statusPanel = panel()

        tvStatus = TextView(this)
        tvStatus.setTextColor(ContextCompat.getColor(this, R.color.text))
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        statusPanel.addView(tvStatus)

        addressText = TextView(this)
        addressText.setTextColor(ContextCompat.getColor(this, R.color.accent))
        addressText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        addressText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        addressText.setPadding(0, dp(8), 0, dp(8))
        addressText.setTextIsSelectable(true)
        statusPanel.addView(addressText)

        pinText = TextView(this)
        pinText.setTextColor(ContextCompat.getColor(this, R.color.text))
        pinText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
        pinText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        pinText.gravity = Gravity.CENTER
        pinText.setPadding(0, dp(8), 0, dp(4))
        statusPanel.addView(pinText)

        val pinHint = TextView(this)
        pinHint.text = "Masukkan 6 digit PIN ini di HP. PIN berganti otomatis setelah berhasil dipakai pairing."
        pinHint.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
        pinHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        pinHint.gravity = Gravity.CENTER
        statusPanel.addView(pinHint)

        accessibilityText = TextView(this)
        accessibilityText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        accessibilityText.setPadding(0, dp(14), 0, 0)
        statusPanel.addView(accessibilityText)

        serverErrorText = TextView(this)
        serverErrorText.setTextColor(Color.parseColor("#F1C40F"))
        serverErrorText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        serverErrorText.setPadding(0, dp(6), 0, 0)
        statusPanel.addView(serverErrorText)

        root.addView(statusPanel)

        val btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.setPadding(0, dp(16), 0, dp(8))

        val btnAccess = makeButton("Aktifkan Aksesibilitas")
        btnAccess.setOnClickListener { openAccessibilitySettings() }
        btnRow.addView(btnAccess, LinearLayout.LayoutParams(0, dp(60), 1f).apply {
            marginEnd = dp(12)
        })

        val btnPin = makeButton("Buat PIN Baru")
        btnPin.setOnClickListener {
            ServerState.newPin()
            refreshUi()
        }
        btnRow.addView(btnPin, LinearLayout.LayoutParams(0, dp(60), 1f))

        root.addView(btnRow)

        val guide = TextView(this)
        guide.text = "PANDUAN SINGKAT\n" +
            "1. Tekan \"Aktifkan Aksesibilitas\", pilih \"Remot TV — Kontrol Aplikasi\", lalu aktifkan.\n" +
            "2. Pastikan HP dan TV terhubung ke Wi-Fi yang sama.\n" +
            "3. Buka aplikasi Remot TV di HP, pilih TV yang muncul otomatis (atau masukkan IP di layar ini), lalu ketik PIN di atas.\n" +
            "4. Setelah terpasang, HP bisa membuka aplikasi, menutup aplikasi (Force stop), Tutup Semua, Home, Back, dan volume.\n\n" +
            "CATATAN\n" +
            "• Menutup aplikasi memakai AccessibilityService: TV membuka halaman Info aplikasi lalu menekan \"Force stop\" dan \"OK\" otomatis. Jika tombol Force stop nonaktif, aplikasi sudah berhenti dan langkah dilewati.\n" +
            "• Server tetap berjalan di background selama TV menyala. Jika TV restart, nyalakan lagi aplikasi ini (atau aktifkan autostart di pengaturan TV)."
        guide.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
        guide.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        guide.setLineSpacing(0f, 1.25f)
        guide.setPadding(0, dp(12), 0, dp(12))
        root.addView(guide)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.bg))
        scroll.isFillViewport = true
        scroll.addView(root)
        return scroll
    }

    private fun panel(): LinearLayout {
        val p = LinearLayout(this)
        p.orientation = LinearLayout.VERTICAL
        p.setPadding(dp(20), dp(16), dp(20), dp(16))
        val bg = android.graphics.drawable.GradientDrawable()
        bg.setColor(ContextCompat.getColor(this, R.color.panel))
        bg.cornerRadius = dp(14).toFloat()
        bg.setStroke(dp(1), Color.parseColor("#3A4C5E"))
        p.background = bg
        return p
    }

    private fun makeButton(label: String): Button {
        val b = Button(this)
        b.text = label
        b.setTextColor(ContextCompat.getColor(this, R.color.text))
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        b.setTypeface(Typeface.DEFAULT_BOLD)
        b.isAllCaps = false
        b.background = ContextCompat.getDrawable(this, R.drawable.btn_bg)
        b.isFocusable = true
        b.isClickable = true
        b.setPadding(dp(16), 0, dp(16), 0)
        return b
    }

    private fun refreshUi() {
        tvStatus.text = "Nama TV: ${ServerState.tvName}"
        if (ServerState.running) {
            addressText.text = "Alamat: ${ServerState.address()}"
        } else {
            addressText.text = "Alamat: server belum berjalan"
        }
        pinText.text = "PIN  ${ServerState.pin}"
        val enabled = isAccessibilityEnabled()
        val ready = ForceStopService.isReady()
        if (enabled && ready) {
            accessibilityText.text = "Aksesibilitas: AKTIF ✓  (Force stop siap dipakai)"
            accessibilityText.setTextColor(ContextCompat.getColor(this, R.color.accent))
        } else if (enabled) {
            accessibilityText.text = "Aksesibilitas: terdaftar, menunggu koneksi service..."
            accessibilityText.setTextColor(Color.parseColor("#F1C40F"))
        } else {
            accessibilityText.text = "Aksesibilitas: BELUM AKTIF — tombol Tutup tidak akan bekerja"
            accessibilityText.setTextColor(ContextCompat.getColor(this, R.color.danger))
        }
        serverErrorText.text = ServerState.lastError
        serverErrorText.visibility = if (ServerState.lastError.isBlank()) View.GONE else View.VISIBLE
    }

    private fun isAccessibilityEnabled(): Boolean {
        val component = ComponentName(this, ForceStopService::class.java)
        val expected = listOf(component.flattenToString(), component.flattenToShortString())
        val enabled = try {
            Settings.Secure.getString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
        } catch (_: Exception) {
            return false
        }
        return enabled.split(':').any { part -> expected.any { it.equals(part.trim(), true) } }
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
