package com.thirks.iptv

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** Plays a YouTube trailer inside the app via an origin-verified embed wrapper, avoiding Error 150/153 on Fire TV. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TrailerPlayer(youtubeId: String, title: String, onClose: () -> Unit) {
    // Full-window dialog keeps the underlying movie / series / add-on detail state alive.
    androidx.compose.ui.window.Dialog(
        onDismissRequest=onClose,
        properties=androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth=false,dismissOnClickOutside=false,decorFitsSystemWindows=false
        )
    ) {
        val view=androidx.compose.ui.platform.LocalView.current
        val window=generateSequence(view.parent){it.parent}.filterIsInstance<androidx.compose.ui.window.DialogWindowProvider>().firstOrNull()?.window
        var customView by remember { mutableStateOf<android.view.View?>(null) }
        var customCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
        fun closeTrailer() { customCallback?.onCustomViewHidden();customCallback=null;customView=null;onClose() }
        androidx.compose.runtime.SideEffect {
            window?.let { w ->
                w.setBackgroundDrawableResource(android.R.color.black)
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT)
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w,false)
                androidx.core.view.WindowInsetsControllerCompat(w,w.decorView).apply {
                    systemBarsBehavior=androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                }
            }
        }
        BackHandler { closeTrailer() }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if(!youtubeId.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                Column(Modifier.align(Alignment.Center),horizontalAlignment=Alignment.CenterHorizontally) {
                    Text("Trailer unavailable",color=Color.White)
                    TextButton(onClick=onClose){Text("Close")}
                }
            } else AndroidView(
            modifier=Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        cacheMode = WebSettings.LOAD_DEFAULT
                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        userAgentString = userAgentString.replace("; wv", "")
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onShowCustomView(v:android.view.View,callback:CustomViewCallback) {
                            if(customView!=null){callback.onCustomViewHidden();return}
                            customView=v;customCallback=callback
                        }
                        override fun onHideCustomView() {customCallback?.onCustomViewHidden();customCallback=null;customView=null}
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val url = request?.url?.toString().orEmpty()
                            return !url.contains("youtube.com/embed") && !url.contains("youtube-nocookie.com/embed")
                        }
                    }

                    val embedHtml = """
                        <!DOCTYPE html>
                        <html>
                        <head>
                        <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
                        <style>
                            html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #000; overflow: hidden; }
                            iframe { position: absolute; top: 0; left: 0; width: 100%; height: 100%; border: 0; }
                        </style>
                        </head>
                        <body>
                            <iframe
                                src="https://www.youtube-nocookie.com/embed/$youtubeId?autoplay=1&playsinline=0&fs=1&rel=0&modestbranding=1&iv_load_policy=3&enablejsapi=1&origin=https://thirks.iptv"
                                allow="autoplay; encrypted-media; fullscreen"
                                allowfullscreen>
                            </iframe>
                        </body>
                        </html>
                    """.trimIndent()

                    loadDataWithBaseURL(
                        "https://thirks.iptv",
                        embedHtml,
                        "text/html",
                        "utf-8",
                        null
                    )
                }
            },
            onRelease = { webView ->
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        )
            customView?.let { v -> AndroidView(factory={ (v.parent as? ViewGroup)?.removeView(v);v },modifier=Modifier.fillMaxSize()) }
            TextButton(onClick={closeTrailer()},modifier=Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color(0x99000000))) { Text("Close trailer",color=Color.White) }
        }
    }
}
