package com.thirks.iptv

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.Closeable
import java.io.IOException
import java.net.Proxy
import java.net.URL
import java.util.concurrent.TimeUnit

/** No shared cookies, credentials, response cache or logging interceptors. */
internal object SharedHttp {
    private val base by lazy { OkHttpClient.Builder().retryOnConnectionFailure(false).build() }
    @Volatile var connectivity: ConnectivityManager? = null
    private var active: Network? = null
    private var normal: OkHttpClient? = null

    private var physical:Pair<Network,OkHttpClient>?=null
    // Android 9 can perform TLS shutdown even when closing an idle socket.
    // Cleanup must outlive the screen or coroutine that requested it.
    val cleanup = Dispatchers.IO.asExecutor()
    private val mainThread by lazy { runCatching { android.os.Looper.getMainLooper().thread }.getOrNull() }
    internal fun closeNetwork(ui:Thread?=mainThread,finish:()->Unit) {
        if(Thread.currentThread()===ui) cleanup.execute { runCatching(finish) } else finish()
    }
    internal fun closeResponse(response:Response,ui:Thread?=mainThread) =
        closeNetwork(ui) { response.close() }

    // Snapshot now so delayed cleanup cannot cancel the replacement stream.
    internal fun cancelPlayback(client:OkHttpClient) {
        val calls=client.dispatcher.runningCalls()+client.dispatcher.queuedCalls()
        if(calls.isNotEmpty()) cleanup.execute { calls.forEach { it.cancel() } }
    }

    private fun retire(pool: ConnectionPool?) {
        if (pool != null) cleanup.execute { pool.evictAll() }
    }

    @Synchronized fun invalidate() {
        val oldDefault = normal?.connectionPool
        val oldPhysical = physical?.second?.connectionPool
        normal = null
        physical = null
        retire(oldDefault)
        retire(oldPhysical)
    }
    @Synchronized fun metadata(url:URL,network:Network):HttpExchange {
        val client=physical?.takeIf { it.first==network }?.second ?: run {
            retire(physical?.second?.connectionPool)
            base.newBuilder().proxy(Proxy.NO_PROXY).connectionPool(ConnectionPool())
                .socketFactory(network.socketFactory).dns(object:Dns {
                    override fun lookup(hostname:String)=network.getAllByName(hostname).toList()
                }).build().also { physical=network to it }
        }
        return HttpExchange(url,client).apply { redirects=false }
    }

    // Never lend a pooled default socket from before a VPN/network switch.
    @Synchronized fun client(): OkHttpClient {
        val current = connectivity?.activeNetwork
        normal?.takeIf { current == active }?.let { return it }
        invalidate()
        active = current
        return base.newBuilder().connectionPool(ConnectionPool()).build().also { normal = it }
    }

    fun bound(url: URL, network: Network?): HttpExchange {
        // Verification and explicit routes must establish their own connection.
        val builder = base.newBuilder().proxy(Proxy.NO_PROXY).connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        if (network != null) builder.socketFactory(network.socketFactory).dns(object : Dns {
            override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
        })
        return HttpExchange(url, builder.build()).apply { redirects = false }
    }
}

/** One synchronous call. The caller owns the response until close, including error paths. */
internal class HttpExchange(private val target: URL, private val route: OkHttpClient? = null) : Closeable {
    var connectTimeout = 10000
    var readTimeout = 10000
    var redirects = true
    private val request = Request.Builder().url(target)
    @Volatile private var closed=false
    @Volatile private var response: Response? = null
    @Volatile private var call: Call? = null

    fun header(name: String, value: String) { request.header(name, value) }
    fun post(bytes: ByteArray) { request.post(bytes.toRequestBody()) }
    fun head() { request.head() }

    internal fun routeKey()=route ?: SharedHttp.client()
    private fun execute(): Response {
        if(closed) throw IOException("Exchange closed")
        response?.let { return it }
        val client = (route ?: SharedHttp.client()).newBuilder()
            .connectTimeout(connectTimeout.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(readTimeout.toLong(), TimeUnit.MILLISECONDS)
            .writeTimeout(readTimeout.toLong(), TimeUnit.MILLISECONDS)
            .followRedirects(redirects).followSslRedirects(false).build()
        val pending = client.newCall(request.build())
        call = pending
        if (closed || Thread.currentThread().isInterrupted) pending.cancel()
        val received=pending.execute()
        synchronized(this) {
            if(closed) {
                SharedHttp.closeResponse(received)
                throw IOException("Exchange closed")
            }
            response=received
        }
        return received
    }

    val url get() = response?.request?.url?.toUrl() ?: target
    val status get() = execute().code
    fun responseHeader(name: String) = execute().header(name)
    // Readers may close the stream before HttpExchange.close gets control.
    private fun stream(response:Response)=response.body?.byteStream()?.let { raw ->
        object:java.io.FilterInputStream(raw) {
            override fun close() { SharedHttp.closeNetwork { raw.close() } }
        } as java.io.InputStream
    }
    val errorStream get() = stream(execute())
    val inputStream get() = execute().let {
        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
        stream(it) ?: throw IOException("No response body")
    }
    @Synchronized override fun close() {
        if (closed) return
        closed=true
        if (response == null) call?.let { SharedHttp.cleanup.execute(it::cancel) }
        else response?.let { received -> SharedHttp.closeResponse(received) }
    }
}
