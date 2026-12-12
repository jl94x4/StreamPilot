package com.servermanagerportal.mediaplayer.owp

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** The real sockets and timers for [OwpLink]: OkHttp WebSockets (TLS and hostname checks included) and one timer thread. */
class OwpOkEnv(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(OwpLink.CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(0, TimeUnit.MILLISECONDS)
        .build(),
    private val timers: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "owp-timers").apply { isDaemon = true } },
) : OwpEnv {
    override fun nowMs(): Long = System.nanoTime() / 1_000_000

    override fun post(task: () -> Unit) { timers.execute { try { task() } catch (ex: Throwable) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) } } }

    override fun later(delayMs: Long, task: () -> Unit): () -> Unit {
        val f = timers.schedule({ try { task() } catch (ex: Throwable) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) } }, delayMs.coerceIn(0, MAX_TIMER_MS), TimeUnit.MILLISECONDS)
        return { f.cancel(false) }
    }

    override fun connect(url: String, events: OwpSocketEvents): OwpSocket {
        val state = object { @Volatile var open = false; @Volatile var ended = false }
        val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { state.open = true; events.onOpen() }
            override fun onMessage(webSocket: WebSocket, text: String) = events.onText(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = events.onBinary()
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { state.ended = true; events.onClosed(code) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { state.ended = true; events.onClosed(code) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val wasOpen = state.open
                state.ended = true
                if (wasOpen) events.onClosed(1006) else events.onFailure()
            }
        })
        return object : OwpSocket {
            override val isOpen get() = state.open && !state.ended
            override fun send(text: String) = ws.send(text)
            override fun close(code: Int) { state.ended = true; try { ws.close(code, null) } catch (_: IllegalArgumentException) { ws.cancel() } }
        }
    }

    private companion object { const val MAX_TIMER_MS = 2_147_483_647L }
}
