package com.ribin.lumentv

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Jellyfin easy-setup auth: Quick Connect (code pairing, no password) plus LAN
 * server discovery, so a user needn't type a URL or credentials.
 */
object JellyfinAuth {
    private const val TAG = "JellyfinAuth"

    private const val AUTH_HEADER =
        "MediaBrowser Client=\"LumenTV\", Device=\"AndroidTV\", DeviceId=\"lumentv\", Version=\"0.1\""

    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private fun String.trimUrl(): String = trim().trimEnd('/')

    data class JfQuick(val secret: String, val code: String)

    private fun Request.Builder.jfHeaders(): Request.Builder = this
        .header("X-Emby-Authorization", AUTH_HEADER)
        .header("Accept", "application/json")

    /** GET /QuickConnect/Enabled → whether the server allows Quick Connect. */
    suspend fun quickConnectEnabled(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimUrl()}/QuickConnect/Enabled")
                .get()
                .jfHeaders()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                resp.isSuccessful && text.trim().equals("true", ignoreCase = true)
            }
        }.getOrElse {
            Log.w(TAG, "quickConnectEnabled failed", it)
            false
        }
    }

    /** GET /QuickConnect/Initiate → a fresh (Secret, Code) pairing. */
    suspend fun initiate(baseUrl: String): Result<JfQuick> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimUrl()}/QuickConnect/Initiate")
                .get()
                .jfHeaders()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("initiate failed: HTTP ${resp.code}")
                val obj = JSONObject(text)
                val secret = obj.optString("Secret")
                val code = obj.optString("Code")
                if (secret.isBlank() || code.isBlank()) error("initiate: missing Secret/Code")
                JfQuick(secret = secret, code = code)
            }
        }.onFailure { Log.w(TAG, "initiate failed", it) }
    }

    /**
     * Poll /QuickConnect/Connect until the user approves the code, then exchange
     * the secret for a session. Returns (accessToken, userId, userName).
     */
    suspend fun poll(
        baseUrl: String,
        secret: String,
        timeoutMs: Long = 120_000,
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl.trimUrl()
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                val connectReq = Request.Builder()
                    .url("$base/QuickConnect/Connect?Secret=$secret")
                    .get()
                    .jfHeaders()
                    .build()
                val authenticated = http.newCall(connectReq).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error("Connect failed: HTTP ${resp.code}")
                    JSONObject(text).optBoolean("Authenticated", false)
                }
                if (authenticated) {
                    val body = JSONObject().put("Secret", secret).toString().toRequestBody(JSON)
                    val authReq = Request.Builder()
                        .url("$base/Users/AuthenticateWithQuickConnect")
                        .header("Content-Type", "application/json")
                        .jfHeaders()
                        .post(body)
                        .build()
                    return@runCatching http.newCall(authReq).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error("AuthenticateWithQuickConnect: HTTP ${resp.code}")
                        val json = JSONObject(text)
                        val token = json.getString("AccessToken")
                        val user = json.getJSONObject("User")
                        Triple(token, user.getString("Id"), user.optString("Name"))
                    }
                }
                if (System.currentTimeMillis() >= deadline) error("Timed out waiting for approval")
                delay(2_000)
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }.onFailure { Log.w(TAG, "poll failed", it) }
    }

    /**
     * Jellyfin LAN discovery: UDP-broadcast "who is JellyfinServer?" on :7359 and
     * collect the base URLs servers reply with. De-duped; failures → empty list.
     */
    suspend fun discoverServers(): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val found = LinkedHashSet<String>()
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 500
                val payload = "who is JellyfinServer?".toByteArray()
                val dest = InetAddress.getByName("255.255.255.255")
                socket.send(DatagramPacket(payload, payload.size, dest, 7359))

                val deadline = System.currentTimeMillis() + 2_000
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    val reply = String(packet.data, 0, packet.length)
                    val address = runCatching {
                        JSONObject(reply).optString("Address")
                    }.getOrDefault("")
                    if (address.isNotBlank()) found += address.trimUrl()
                }
            }
            found.toList()
        }.getOrElse {
            Log.w(TAG, "discoverServers failed", it)
            emptyList()
        }
    }
}
