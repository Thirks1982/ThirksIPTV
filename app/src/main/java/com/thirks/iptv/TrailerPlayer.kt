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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView

/** Plays a YouTube trailer inside the app via an origin-verified embed wrapper, avoiding Error 150/153 on Fire TV. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TrailerPlayer(youtubeId: String, title: String, onUnavailable: (() -> Unit)? = null, onClose: () -> Unit) {
    // Full-window dialog keeps the underlying movie / series / add-on detail state alive.
    androidx.compose.ui.window.Dialog(
        onDismissRequest=onClose,
        properties=androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth=false,dismissOnClickOutside=false,decorFitsSystemWindows=false
        )
    ) {
        val view=androidx.compose.ui.platform.LocalView.current
        val window=generateSequence(view.parent){it.parent}.filterIsInstance<androidx.compose.ui.window.DialogWindowProvider>().firstOrNull()?.window
        var web by remember { mutableStateOf<WebView?>(null) }
        val focus=remember { FocusRequester() }
        fun command(action:String) { web?.evaluateJavascript("window.trailerCommand && window.trailerCommand("+org.json.JSONObject.quote(action)+")",null) }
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
        LaunchedEffect(Unit){kotlinx.coroutines.delay(250);runCatching{focus.requestFocus()}}
        Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).onPreviewKeyEvent { event ->
            val e=event.nativeKeyEvent
            if(e.action!=android.view.KeyEvent.ACTION_DOWN) false else when(e.keyCode) {
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {command("toggle");true}
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> {command("play");true}
                android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> {command("pause");true}
                android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> {command("forward");true}
                android.view.KeyEvent.KEYCODE_MEDIA_REWIND,android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {command("back");true}
                else -> false
            }
        }.focusable()) {
            if(!youtubeId.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                Column(Modifier.align(Alignment.Center),horizontalAlignment=Alignment.CenterHorizontally) {
                    Text("Trailer unavailable",color=Color.White)
                    TextButton(onClick=onClose){Text("Close")}
                }
            } else AndroidView(
            modifier=Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    web=this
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
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        userAgentString = userAgentString.replace("; wv", "")
                    }
                    webChromeClient = object : WebChromeClient() {
                        // Only the top-level wrapper changes its title. Do not expose a
                        // JavaScript interface to third-party frames or launch external apps here.
                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            if (title == "embed-unavailable" && view === web) onUnavailable?.invoke()
                        }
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
                            return !allowedTrailer(url)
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
                            <iframe id="trailer"
                                src="https://www.youtube-nocookie.com/embed/$youtubeId?autoplay=1&playsinline=0&fs=1&rel=0&modestbranding=1&iv_load_policy=3&enablejsapi=1&origin=https://thirks.iptv"
                                allow="autoplay; encrypted-media; fullscreen"
                                allowfullscreen>
                            </iframe>
                            <script src="https://www.youtube.com/iframe_api"></script>
                            <script>
                              var player; var ready=false;
                              function onYouTubeIframeAPIReady() {
                                player = new YT.Player("trailer", {events: {
                                  onReady: function(){ready=true;},
                                  onError: function(){document.title="embed-unavailable";}
                                }});
                              }
                              window.trailerCommand=function(a){if(!ready)return;try{if(a==="play")player.playVideo();else if(a==="pause")player.pauseVideo();else if(a==="toggle"){if(player.getPlayerState()===1)player.pauseVideo();else player.playVideo();}else if(a==="forward"||a==="back")player.seekTo(Math.max(0,player.getCurrentTime()+(a==="forward"?10:-10)),true);}catch(e){}};
                            </script>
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
                if(web===webView)web=null
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        )
            customView?.let { v -> AndroidView(factory={ (v.parent as? ViewGroup)?.removeView(v);v },modifier=Modifier.fillMaxSize()) }
        }
    }
}

private val embedPath=Regex("/embed/[A-Za-z0-9_-]{11}")
private val videoHosts=setOf("youtube.com","www.youtube.com","youtube-nocookie.com","www.youtube-nocookie.com")
internal fun allowedTrailer(raw:String):Boolean = try {
    val uri=java.net.URI(raw)
    uri.scheme.equals("https",true) && uri.rawUserInfo==null && uri.port in setOf(-1,443) &&
        uri.host?.lowercase() in videoHosts && embedPath.matches(uri.rawPath.orEmpty())
} catch(_:java.net.URISyntaxException) { false }
