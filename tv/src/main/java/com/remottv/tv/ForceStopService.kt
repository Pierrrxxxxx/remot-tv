package com.remottv.tv

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale

/**
 * AccessibilityService untuk force stop aplikasi tanpa root/ADB:
 * buka halaman Info aplikasi -> cari tombol "Force stop" -> klik -> klik "OK" di dialog.
 * Jika tombol Force stop nonaktif (aplikasi sudah berhenti), langkah dilewati.
 */
class ForceStopService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<String>()
    private var busy = false
    private var stage = 0
    private var stageAt = 0L
    private var currentPkg: String? = null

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

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        queue.clear()
        busy = false
        currentPkg = null
        super.onDestroy()
    }

    private fun enqueueInternal(packages: List<String>) {
        for (p in packages) {
            if (p.isNotBlank() && !queue.contains(p)) queue.addLast(p)
        }
        if (!busy && queue.isNotEmpty()) startNext()
    }

    private fun startNext() {
        handler.removeCallbacks(pollRunnable)
        val next = queue.pollFirst()
        if (next == null) {
            busy = false
            currentPkg = null
            handler.postDelayed({
                if (!busy) performGlobalAction(GLOBAL_ACTION_HOME)
            }, 300L)
            return
        }
        currentPkg = next
        busy = true
        stage = 0
        stageAt = System.currentTimeMillis()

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
            handler.postDelayed({ startNext() }, 300L)
            return
        }
        handler.postDelayed(pollRunnable, 350L)
    }

    private fun finishCurrent() {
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
                            // Tombol nonaktif: aplikasi sudah dalam keadaan berhenti -> lewati.
                            finishCurrent()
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
                    // Halaman Info aplikasi tidak muncul / tombol tidak ditemukan -> lewati.
                    finishCurrent()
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
                    finishCurrent()
                }
            }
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
        @Volatile
        private var instance: ForceStopService? = null

        fun isReady(): Boolean = instance != null

        /**
         * Memasukkan satu/lebih package ke antrean force stop.
         * Mengembalikan false jika AccessibilityService belum aktif.
         */
        fun enqueue(packages: List<String>): Boolean {
            val svc = instance ?: return false
            svc.handler.post { svc.enqueueInternal(packages) }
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
    }
}
