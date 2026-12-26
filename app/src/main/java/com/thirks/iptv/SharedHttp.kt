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
    private data class Options(val connect: Int, val read: Int, val redirects: Boolean)
    private val configured = object : LinkedHashMap<Options, OkHttpClient>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Options, OkHttpClient>?) = size > 12
    }

    @Synchronized fun configured(connect: Int, read: Int, redirects: Boolean): OkHttpClient {
        val parent = client()
        return configured.getOrPut(Options(connect, read, redirects)) {
            parent.forExchange(connect, read, redirects)
        }
    }


    // Never lend a pooled default socket from before a VPN/network switch.
    @Synchronized fun client(): OkHttpClient {
        val current = connectivity?.activeNetwork
        normal?.takeIf { current == active }?.let { return it }
        normal?.connectionPool?.evictAll()
        configured.clear()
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

private fun OkHttpClient.forExchange(connect: Int, read: Int, redirects: Boolean) = newBuilder()
    .connectTimeout(connect.toLong(), TimeUnit.MILLISECONDS)
    .readTimeout(read.toLong(), TimeUnit.MILLISECONDS)
    .writeTimeout(read.toLong(), TimeUnit.MILLISECONDS)
    .followRedirects(redirects).followSslRedirects(false).build()

/** One synchronous call. The caller owns the response until close, including error paths. */
internal class HttpExchange(private val target: URL, private val route: OkHttpClient? = null) : Closeable {
    var connectTimeout = 10000
    var readTimeout = 10000
    var redirects = true
    private val request = Request.Builder().url(target)
    private var response: Response? = null
    @Volatile private var call: Call? = null

    fun header(name: String, value: String) { request.header(name, value) }
    fun post(bytes: ByteArray) { request.post(bytes.toRequestBody()) }
    fun head() { request.head() }

    private fun execute(): Response {
        response?.let { return it }
        val client = route?.forExchange(connectTimeout, readTimeout, redirects)
            ?: SharedHttp.configured(connectTimeout, readTimeout, redirects)
        val pending = client.newCall(request.build())
        call = pending
        RequestOwner.local.get()?.attach(pending)
        if (Thread.currentThread().isInterrupted) pending.cancel()
        return pending.execute().also { response = it }
    }

    val url get() = response?.request?.url?.toUrl() ?: target
    val status get() = execute().code
    fun responseHeader(name: String) = execute().header(name)
    val errorStream get() = execute().body?.byteStream()
    val inputStream get() = execute().let {
        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
        it.body?.byteStream() ?: throw IOException("No response body")
    }
    override fun close() {
        if (response == null) call?.cancel() else response?.close()
    }
}
