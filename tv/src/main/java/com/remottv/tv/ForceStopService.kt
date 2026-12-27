package com.remottv.tv

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import java.util.ArrayDeque
import java.util.Locale

/**
 * AccessibilityService untuk force stop aplikasi tanpa root/ADB:
 * buka halaman Info aplikasi -> cari tombol "Force stop" -> klik -> klik "OK" di dialog.
 * Jika tombol Force stop nonaktif (aplikasi sudah berhenti), langkah dilewati.
 *
 * Selama proses berjalan, overlay TYPE_ACCESSIBILITY_OVERLAY (FLAG_NOT_FOCUSABLE) menampilkan
 * "Menutup 3 dari 14: nama". Proses bisa dibatalkan lewat tombol Back atau dari HP.
 * Setelah selesai/dibatalkan, Remot TV dibuka kembali dan menampilkan jumlah berhasil/gagal.
 */
class ForceStopService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<String>()
    private var busy = false
    private var stage = 0
    private var stageAt = 0L
    private var currentPkg: String? = null

    private var totalCount = 0
    private var successCount = 0
    private var failCount = 0
    private var cancelRequested = false

    private var overlayView: View? = null
    private var overlayText: TextView? = null
    private var overlayShown = false

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!busy) return
            poll()
            if (busy) handler.postDelayed(this, 250L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        handler.post {
            if (!busy && queue.isNotEmpty()) startNext()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Polling berbasis handler sudah cukup; event dipakai sebagai pemicu tambahan.
        if (busy) handler.post { poll() }
    }

    override fun onInterrupt() {
        // Tidak ada yang perlu dihentikan.
    }

    /** Tangkap tombol Back saat antrean berjalan untuk membatalkan penutupan. */
    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null || !busy) return super.onKeyEvent(event)
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) cancelInternal()
            return true
        }
        return super.onKeyEvent(event)
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        queue.clear()
        busy = false
        currentPkg = null
        hideOverlay()
        super.onDestroy()
    }

    private fun enqueueInternal(packages: List<String>) {
        val self = packageName
        val ex = Exclusions.load(applicationContext)
        val filtered = packages.filter { it.isNotBlank() && it != self && !ex.contains(it) }
        if (filtered.isEmpty()) return
        if (!busy) {
            totalCount = 0
            successCount = 0
            failCount = 0
            cancelRequested = false
        }
        for (p in filtered) {
            if (!queue.contains(p) && p != currentPkg) {
                queue.addLast(p)
                totalCount++
            }
        }
        if (!busy && queue.isNotEmpty()) startNext()
    }

    private fun startNext() {
        handler.removeCallbacks(pollRunnable)
        if (cancelRequested) {
            finishAll(cancelled = true)
            return
        }
        val next = queue.pollFirst()
        if (next == null) {
            finishAll(cancelled = false)
            return
        }
        currentPkg = next
        busy = true
        stage = 0
        stageAt = System.currentTimeMillis()
        updateOverlay(next)

        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        intent.data = Uri.parse("package:$next")
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        try {
            startActivity(intent)
        } catch (_: Exception) {
            failCount++
            currentPkg = null
            handler.postDelayed({ startNext() }, 300L)
            return
        }
        handler.postDelayed(pollRunnable, 350L)
    }

    private fun finishCurrent(success: Boolean) {
        if (success) successCount++ else failCount++
        currentPkg = null
        handler.postDelayed({ startNext() }, 200L)
    }

    private fun poll() {
        if (!busy) return
        val now = System.currentTimeMillis()
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        }

        when (stage) {
            0 -> {
                if (root != null) {
                    val btn = findForceStop(root)
                    if (btn != null) {
                        if (!btn.isEnabled) {
                            // Tombol nonaktif: aplikasi sudah dalam keadaan berhenti -> berhasil.
                            finishCurrent(true)
                            return
                        }
                        if (clickNode(btn)) {
                            stage = 1
                            stageAt = now
                            return
                        }
                    }
                }
                if (now - stageAt > 9000L) {
                    // Halaman Info aplikasi tidak muncul / tombol tidak ditemukan -> gagal.
                    finishCurrent(false)
                }
            }

            1 -> {
                if (root != null) {
                    val ok = findConfirmOk(root)
                    if (ok != null && clickNode(ok)) {
                        stage = 2
                        stageAt = now
                        return
                    }
                }
                if (now - stageAt > 4000L) {
                    // Tidak ada dialog konfirmasi: anggap force stop langsung selesai.
                    stage = 2
                    stageAt = now
                }
            }

            2 -> {
                if (now - stageAt > 900L) {
                    finishCurrent(true)
                }
            }
        }
    }

    // ------------------------------------------------------------ overlay & hasil

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun ensureOverlay(): View {
        overlayView?.let { return it }
        val ctx = this
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(12), dp(20), dp(12))
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#E619120E"))
        bg.cornerRadius = dp(16).toFloat()
        bg.setStroke(dp(1), Color.parseColor("#4A3A31"))
        box.background = bg
        val title = TextView(ctx)
        title.setTextColor(Color.parseColor("#F4DFD3"))
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        title.setTypeface(Typeface.DEFAULT_BOLD)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        box.addView(title)
        val sub = TextView(ctx)
        sub.text = "Tekan Back untuk batal"
        sub.setTextColor(Color.parseColor("#D5C0B5"))
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        box.addView(sub)
        overlayText = title
        overlayView = box
        return box
    }

    private fun updateOverlay(pkg: String) {
        try {
            val view = ensureOverlay()
            val remaining = queue.size
            val index = (totalCount - remaining).coerceIn(1, totalCount.coerceAtLeast(1))
            val label = try {
                val info = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(info).toString()
            } catch (_: Exception) {
                pkg
            }
            overlayText?.text = "Menutup $index dari $totalCount: $label"
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            if (!overlayShown) {
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                )
                lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                lp.y = dp(20)
                wm.addView(view, lp)
                overlayShown = true
            } else {
                wm.updateViewLayout(view, view.layoutParams)
            }
        } catch (_: Exception) {
        }
    }

    private fun hideOverlay() {
        try {
            if (overlayShown) {
                val wm = getSystemService(WINDOW_SERVICE) as WindowManager
                overlayView?.let { wm.removeView(it) }
            }
        } catch (_: Exception) {
        }
        overlayShown = false
    }

    private fun cancelInternal() {
        if (!busy && queue.isEmpty()) return
        cancelRequested = true
        queue.clear()
        handler.removeCallbacks(pollRunnable)
        busy = false
        currentPkg = null
        finishAll(cancelled = true)
    }

    private fun finishAll(cancelled: Boolean) {
        busy = false
        currentPkg = null
        handler.removeCallbacks(pollRunnable)
        hideOverlay()
        val ok = successCount
        val fail = failCount
        val wasCancelled = cancelled || cancelRequested
        cancelRequested = false

        val intent = Intent(this, MainActivity::class.java)
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        )
        intent.putExtra(EXTRA_CLOSED_OK, ok)
        intent.putExtra(EXTRA_CLOSED_FAIL, fail)
        intent.putExtra(EXTRA_CLOSED_CANCELLED, wasCancelled)
        try {
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable && cur.isEnabled) {
                val ok = try {
                    cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } catch (_: Exception) {
                    false
                }
                if (ok) return true
            }
            cur = try {
                cur.parent
            } catch (_: Exception) {
                null
            }
            depth++
        }
        return false
    }

    private fun nodeText(node: AccessibilityNodeInfo): String {
        val t = node.text?.toString() ?: ""
        val d = node.contentDescription?.toString() ?: ""
        return "$t $d".lowercase(Locale.ROOT).trim()
    }

    private fun findForceStop(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < 4000) {
            val (node, depth) = queue.removeFirst()
            visited++
            val txt = nodeText(node)
            val id = (node.viewIdResourceName ?: "").lowercase(Locale.ROOT)

            val isForceStopId = id.endsWith("force_stop_button") || id.endsWith("button_force_stop")
            val isForceStopText = txt.contains("force stop") ||
                txt.contains("force close") ||
                txt.contains("hentikan paksa") ||
                txt.contains("paksa berhenti") ||
                txt.contains("tutup paksa") ||
                txt.contains("stop paksa")
            val isAll = txt.contains("all") || txt.contains("semua")

            if ((isForceStopText && !isAll) || (isForceStopId && !isAll)) {
                return node
            }
            if (depth < 40) {
                val count = try {
                    node.childCount
                } catch (_: Exception) {
                    0
                }
                for (i in 0 until count) {
                    val child = try {
                        node.getChild(i)
                    } catch (_: Exception) {
                        null
                    }
                    if (child != null) queue.add(child to (depth + 1))
                }
            }
        }
        return null
    }

    private fun findConfirmOk(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        val labels = setOf("ok", "ya", "oke", "yes")
        while (queue.isNotEmpty() && visited < 4000) {
            val (node, depth) = queue.removeFirst()
            visited++
            val primary = (node.text?.toString() ?: node.contentDescription?.toString() ?: "")
                .lowercase(Locale.ROOT).trim()
            if (primary in labels) return node
            if (depth < 40) {
                val count = try {
                    node.childCount
                } catch (_: Exception) {
                    0
                }
                for (i in 0 until count) {
                    val child = try {
                        node.getChild(i)
                    } catch (_: Exception) {
                        null
                    }
                    if (child != null) queue.add(child to (depth + 1))
                }
            }
        }
        return null
    }

    companion object {
        const val EXTRA_CLOSED_OK = "closed_ok"
        const val EXTRA_CLOSED_FAIL = "closed_fail"
        const val EXTRA_CLOSED_CANCELLED = "closed_cancelled"

        @Volatile
        private var instance: ForceStopService? = null

        fun isReady(): Boolean = instance != null

        /**
         * Memasukkan satu/lebih package ke antrean force stop.
         * Pengecualian dan Remot TV sendiri selalu dibuang.
         * Mengembalikan false jika AccessibilityService belum aktif.
         */
        fun enqueue(packages: List<String>): Boolean {
            val svc = instance ?: return false
            svc.handler.post { svc.enqueueInternal(packages) }
            return true
        }

        /** Batalkan antrean force stop (dipanggil dari HP). */
        fun cancel(): Boolean {
            val svc = instance ?: return false
            svc.handler.post { svc.cancelInternal() }
            return true
        }

        fun performHome(): Boolean {
            val svc = instance ?: return false
            return svc.performGlobalAction(GLOBAL_ACTION_HOME)
        }

        fun performBack(): Boolean {
            val svc = instance ?: return false
            return svc.performGlobalAction(GLOBAL_ACTION_BACK)
        }

        /** True selama antrean force stop masih diproses. */
        fun isBusy(): Boolean {
            val svc = instance ?: return false
            return svc.busy
        }

        fun progress(): String {
            val svc = instance ?: return ""
            return svc.overlayText?.text?.toString() ?: ""
        }

        fun lastResult(): IntArray {
            val svc = instance ?: return intArrayOf(0, 0)
            return intArrayOf(svc.successCount, svc.failCount)
        }
    }
}
