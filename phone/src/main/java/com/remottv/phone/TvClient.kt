package com.remottv.phone

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Klien HTTP untuk server di aplikasi TV (Remot TV).
 * Semua request memakai JSON; pairing memakai PIN dan mengembalikan token.
 */
class TvClient(private val host: String, private val port: Int) {

    data class AppInfo(
        val packageName: String,
        val label: String,
        val active: Boolean,
        val stopped: Boolean,
        val lastUsed: Long
    )

    class ApiException(
        message: String,
        val httpCode: Int = 0,
        val apiCode: String = ""
    ) : Exception(message)

    fun ping(): JSONObject = request("GET", "/api/ping", null, null)

    fun pair(pin: String): String {
        val res = request("POST", "/api/pair", null, JSONObject().put("pin", pin))
        return res.optString("token", "")
    }

    fun listApps(token: String, includeAll: Boolean = false): List<AppInfo> {
        val path = if (includeAll) "/api/apps?all=1" else "/api/apps"
        val res = request("GET", path, token, null)
        val arr = res.optJSONArray("apps") ?: JSONArray()
        val out = ArrayList<AppInfo>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val pkg = o.optString("package", "")
            if (pkg.isNotBlank()) {
                out.add(
                    AppInfo(
                        packageName = pkg,
                        label = o.optString("label", pkg),
                        active = o.optBoolean("active", false),
                        stopped = o.optBoolean("stopped", false),
                        lastUsed = o.optLong("lastUsed", 0L)
                    )
                )
            }
        }
        return out
    }

    fun state(token: String): JSONObject = request("GET", "/api/state", token, null)

    fun cancelClose(token: String): JSONObject = request("POST", "/api/cancel", token, JSONObject())

    fun action(token: String, action: String, pkg: String? = null): JSONObject {
        val body = JSONObject().put("action", action)
        if (pkg != null) body.put("package", pkg)
        return request("POST", "/api/action", token, body)
    }

    fun close(token: String, pkg: String): JSONObject {
        return request("POST", "/api/close", token, JSONObject().put("package", pkg))
    }

    fun closeAll(token: String): JSONObject {
        return request("POST", "/api/close_all", token, null)
    }

    private fun request(
        method: String,
        path: String,
        token: String?,
        body: JSONObject?
    ): JSONObject {
        var conn: HttpURLConnection? = null
        try {
            val url = URL("http://$host:$port$path")
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 4000
            conn.readTimeout = 8000
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            if (token != null) conn.setRequestProperty("X-Auth-Token", token)
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json = try {
                if (text.isBlank()) JSONObject() else JSONObject(text)
            } catch (_: Exception) {
                JSONObject()
            }
            val ok = json.optBoolean("ok", code in 200..299)
            if (code !in 200..299 || !ok) {
                val msg = json.optString("error", "Permintaan gagal (kode $code)")
                throw ApiException(msg, code, json.optString("code", ""))
            }
            return json
        } catch (e: ApiException) {
            throw e
        } catch (e: Exception) {
            throw ApiException("Tidak bisa terhubung ke TV (${e.message ?: "gangguan jaringan"})", 0, "network")
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }
}
