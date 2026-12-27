package com.thirks.iptv

import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest

fun installedVersion(ctx: Context):String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName,0).versionName.orEmpty()
}.getOrDefault("").ifBlank{"Unknown"}

@Composable fun LibraryLoadingScreen(stage:String) {
    val ctx=LocalContext.current
    val version=remember(ctx){installedVersion(ctx)}
    val transition=rememberInfiniteTransition(label="loading")
    val pulse by transition.animateFloat(initialValue=0.94f,targetValue=1.04f,animationSpec=infiniteRepeatable(tween(1000,easing=FastOutSlowInEasing),RepeatMode.Reverse),label="logoPulse")
    Box(Modifier.fillMaxSize().glassBackdrop().padding(24.dp)) {
        Column(Modifier.align(Alignment.Center).widthIn(max=380.dp).fillMaxWidth().glass(RoundedCornerShape(28.dp),tint=Theme.base.copy(alpha=0.24f)).padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Image(painterResource(R.drawable.logo_mark),contentDescription=null,modifier=Modifier.size(76.dp).graphicsLayer{scaleX=pulse;scaleY=pulse})
            Text("ThirksIPTV",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold,color=Color.White)
            Text("Your entertainment. Your way.",style=MaterialTheme.typography.bodyMedium,color=Theme.accent)
            LinearProgressIndicator(modifier=Modifier.fillMaxWidth(0.7f).height(3.dp),color=Theme.accent,trackColor=Color(0x33FFFFFF))
            Text(stage,style=MaterialTheme.typography.bodySmall,color=Color.LightGray)
            Text("v"+version,style=MaterialTheme.typography.labelMedium,color=Color.LightGray)
        }
    }
}

/** Keep foreground posters readable and preserve the same background treatment across details. */
@Composable fun DetailArtworkPanel(title:String,poster:String,backdrop:String,posterWidth:Dp,metadata:String="",chosen:String?=null,content:@Composable ColumnScope.()->Unit) {
    val ctx=LocalContext.current
    val art=backdrop.takeIf{it.startsWith("http")} ?: poster.takeIf{it.startsWith("http")}.orEmpty()
    val tv=isTelevision(ctx)
    Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(if(tv) 10.dp else 18.dp),tint=if(tv) Theme.base.copy(alpha=0.18f) else Theme.panel)) {
        if(!tv && art.isNotBlank()) {
            AsyncImage(model=ImageRequest.Builder(ctx).data(art).crossfade(220).build(),contentDescription=null,modifier=Modifier.matchParentSize(),contentScale=ContentScale.Crop,alignment=Alignment.TopCenter)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Theme.base.copy(alpha=0.66f),Theme.base.copy(alpha=0.78f),Theme.base.copy(alpha=0.57f)))))
        }
        Row(Modifier.fillMaxWidth().padding(if(tv) 6.dp else 10.dp),horizontalArrangement=Arrangement.spacedBy(if(tv) 8.dp else 12.dp),verticalAlignment=if(tv) Alignment.Top else Alignment.CenterVertically) {
            Box(Modifier.width(posterWidth).aspectRatio(2f/3f).clip(RoundedCornerShape(10.dp)).background(Theme.panel),contentAlignment=Alignment.Center) {
                var loaded by remember(poster,backdrop){mutableStateOf(false)}
                if(!loaded) Text(title.take(2).uppercase(),color=Theme.accent,style=MaterialTheme.typography.titleLarge)
                val image=chosen ?: poster.takeIf{it.startsWith("http")} ?: backdrop.takeIf{it.startsWith("http")}.orEmpty()
                if(image.isNotBlank()) AsyncImage(model=ImageRequest.Builder(ctx).data(image).crossfade(180).build(),contentDescription=title+" artwork",modifier=Modifier.fillMaxSize(),contentScale=if(chosen!=null || poster.startsWith("http")) ContentScale.Fit else ContentScale.Crop,onSuccess={loaded=true},onError={loaded=false})
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(if(tv) 3.dp else 5.dp)) {
                val titleStyle=if(tv) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall
                val metadataStyle=MaterialTheme.typography.labelLarge
                Text(androidx.compose.ui.text.buildAnnotatedString {
                    append(title)
                    if(metadata.isNotBlank()) {
                        pushStyle(androidx.compose.ui.text.SpanStyle(color=Theme.accent,fontSize=metadataStyle.fontSize,fontWeight=FontWeight.Medium))
                        append("  ·  "+metadata)
                        pop()
                    }
                },style=titleStyle,fontWeight=FontWeight.SemiBold,color=Color.White,maxLines=if(tv) 3 else 4,overflow=TextOverflow.Ellipsis)
                content()
            }
        }
    }
}
