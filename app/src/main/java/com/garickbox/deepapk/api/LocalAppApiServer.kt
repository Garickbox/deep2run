package com.garickbox.deepapk.api

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

object LocalAppApiServer {
    private const val MAX_BODY_BYTES = 1_048_576
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var acceptJob: Job? = null
    @Volatile
    private var runningPort: Int = 0

    fun isRunning(): Boolean = serverSocket != null && serverSocket?.isClosed == false

    fun currentPort(): Int = runningPort

    fun syncWithConfig(ctx: Context) {
        val appCtx = ctx.applicationContext
        if (LocalAppApiConfig.isEnabled(appCtx)) {
            val targetPort = LocalAppApiConfig.getPort(appCtx)
            if (!isRunning() || runningPort != targetPort) {
                start(appCtx, targetPort)
            }
        } else {
            stop()
        }
    }

    fun start(ctx: Context, port: Int = LocalAppApiConfig.getPort(ctx)): Boolean = synchronized(lock) {
        stopLocked()
        val appCtx = ctx.applicationContext
        LocalAppApiConfig.getOrCreateToken(appCtx)
        return try {
            val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            val ss = ServerSocket(port, 16, loopback)
            serverSocket = ss
            runningPort = ss.localPort
            acceptJob = scope.launch {
                while (isActive && !ss.isClosed) {
                    val sock = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch { handleConnection(appCtx, sock) }
                }
            }
            true
        } catch (e: Exception) {
            Log.w("deep2run", "LocalAppApiServer start failed on $port: ${e.message}")
            runningPort = 0
            false
        }
    }

    fun stop() = synchronized(lock) {
        stopLocked()
    }

    private fun stopLocked() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runningPort = 0
    }

    private suspend fun handleConnection(ctx: Context, socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 30_000
                val inp = BufferedInputStream(s.getInputStream())
                val reqLine = readAsciiLine(inp) ?: return
                val parts = reqLine.trim().split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawTarget = parts[1]

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readAsciiLine(inp) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                }

                val contentLen = headers["content-length"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                if (contentLen > MAX_BODY_BYTES) {
                    writeResponse(s, ApiHttpResponse(413, "Payload Too Large", JSONObject().put("ok", false).put("error", "Body > 1MB").toString()))
                    return
                }
                val bodyBytes = if (contentLen > 0) readExactBytes(inp, contentLen) else ByteArray(0)
                val bodyText = String(bodyBytes, Charsets.UTF_8)

                val qIdx = rawTarget.indexOf('?')
                val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
                val queryStr = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
                val query = parseQuery(queryStr)

                val resp = LocalAppApiRouter.route(
                    ctx = ctx,
                    method = method,
                    path = path,
                    query = query,
                    authHeader = headers["authorization"],
                    body = bodyText
                )
                writeResponse(s, resp)
            }
        }
    }

    private fun readAsciiLine(inp: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var b = inp.read()
        if (b == -1) return null
        while (b != -1 && b != '\n'.code) {
            if (b != '\r'.code && baos.size() < 8192) baos.write(b)
            b = inp.read()
        }
        return baos.toString(Charsets.UTF_8.name())
    }

    private fun readExactBytes(inp: BufferedInputStream, len: Int): ByteArray {
        val out = ByteArray(len)
        var offset = 0
        while (offset < len) {
            val read = inp.read(out, offset, len - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == len) out else out.copyOf(offset)
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        raw.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            val k = if (idx >= 0) pair.substring(0, idx) else pair
            val v = if (idx >= 0) pair.substring(idx + 1) else ""
            runCatching {
                map[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
            }
        }
        return map
    }

    private fun writeResponse(socket: Socket, resp: ApiHttpResponse) {
        val payload = resp.bodyJson.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 ").append(resp.statusCode).append(' ').append(resp.statusText).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(payload.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)
        val os = socket.getOutputStream()
        os.write(header)
        os.write(payload)
        os.flush()
    }
}
