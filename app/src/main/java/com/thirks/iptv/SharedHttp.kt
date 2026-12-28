package com.thirks.iptv

import android.net.ConnectivityManager
import android.net.Network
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
    @Synchronized fun invalidate() {
        normal?.connectionPool?.evictAll()
        physical?.second?.connectionPool?.evictAll()
        normal=null
        physical=null
    }
    @Synchronized fun metadata(url:URL,network:Network):HttpExchange {
        val client=physical?.takeIf { it.first==network }?.second ?: run {
            physical?.second?.connectionPool?.evictAll()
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
                received.close()
                throw IOException("Exchange closed")
            }
            response=received
        }
        return received
    }

    val url get() = response?.request?.url?.toUrl() ?: target
    val status get() = execute().code
    fun responseHeader(name: String) = execute().header(name)
    val errorStream get() = execute().body?.byteStream()
    val inputStream get() = execute().let {
        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
        it.body?.byteStream() ?: throw IOException("No response body")
    }
    @Synchronized override fun close() {
        closed=true
        if (response == null) call?.cancel() else response?.close()
    }
}
