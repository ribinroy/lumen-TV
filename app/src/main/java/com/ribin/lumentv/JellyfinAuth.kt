package com.ribin.lumentv

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Jellyfin easy-setup auth: Quick Connect (code pairing, no password) plus LAN
 * server discovery, so a user needn't type a URL or credentials.
 */
object JellyfinAuth {
    private const val TAG = "JellyfinAuth"

    private val http = Http.client

    data class JfQuick(val secret: String, val code: String)

    /** A server that answered LAN discovery. */
    data class Server(val url: String, val name: String)

    private fun Request.Builder.jfHeaders(): Request.Builder = this
        .header("X-Emby-Authorization", JELLYFIN_AUTH_HEADER)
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
                val text = resp.limitedBody()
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
                val text = resp.limitedBody()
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
                    .url("$base/QuickConnect/Connect?Secret=${android.net.Uri.encode(secret)}")
                    .get()
                    .jfHeaders()
                    .build()
                val authenticated = http.newCall(connectReq).execute().use { resp ->
                    val text = resp.limitedBody()
                    if (!resp.isSuccessful) error("Connect failed: HTTP ${resp.code}")
                    JSONObject(text).optBoolean("Authenticated", false)
                }
                if (authenticated) {
                    val body = JSONObject().put("Secret", secret).toString().toRequestBody(JELLYFIN_JSON)
                    val authReq = Request.Builder()
                        .url("$base/Users/AuthenticateWithQuickConnect")
                        .header("Content-Type", "application/json")
                        .jfHeaders()
                        .post(body)
                        .build()
                    return@runCatching http.newCall(authReq).execute().use { resp ->
                        val text = resp.limitedBody()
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
     * collect the servers that reply. A reply only counts if the Address it advertises
     * points at the host that actually sent it (so another device on the LAN can't
     * redirect us to an arbitrary URL). De-duped; failures → empty list.
     */
    suspend fun discoverServers(): List<Server> = withContext(Dispatchers.IO) {
        runCatching {
            val found = LinkedHashMap<String, Server>()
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
                    val json = runCatching { JSONObject(reply) }.getOrNull() ?: continue
                    val address = json.optString("Address").trimUrl()
                    val host = address.toHttpUrlOrNull()?.host ?: continue
                    val sender = packet.address?.hostAddress ?: continue
                    if (!sameHost(host, sender)) {
                        Log.w(TAG, "ignoring discovery reply: $address advertised by $sender")
                        continue
                    }
                    val name = json.optString("Name").ifBlank { host }
                    found[address] = Server(address, name)
                }
            }
            found.values.toList()
        }.getOrElse {
            Log.w(TAG, "discoverServers failed", it)
            emptyList()
        }
    }

    /** Advertised host == the packet's sender (literal IP, or a name resolving to it). */
    private fun sameHost(advertised: String, sender: String): Boolean {
        if (advertised.equals(sender, ignoreCase = true)) return true
        return runCatching {
            InetAddress.getAllByName(advertised).any { it.hostAddress == sender }
        }.getOrDefault(false)
    }
}
