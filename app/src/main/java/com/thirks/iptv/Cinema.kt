package com.thirks.iptv

import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp

internal data class FilmLine(val film:String,val line:String)
internal val filmLines by lazy {
    buildList {
        fun film(name:String,vararg lines:String) { lines.forEach { add(FilmLine(name,it)) } }
        // Short dialogue and intertitles, including lines from the original public-domain books.
        film("Alice in Wonderland (1951)","Curiouser and curiouser!","Oh, my ears and whiskers!","Who are you?","Off with her head!","No room! No room!","Why is a raven like a writing desk?","Twinkle, twinkle, little bat!")
        film("The Wizard of Oz (1939)","There’s no place like home.","Follow the Yellow Brick Road.","Lions and tigers and bears!","If I only had a brain.","Are you a good witch or a bad witch?","I’m melting!")
        film("A Christmas Carol (1938)","Bah! Humbug!","God bless us, every one!","Merry Christmas, Uncle!","What day is it?","I am the Ghost of Christmas Past.")
        film("Peter Pan (1953)","All it takes is faith and trust.","Here we go!","I can fly!","Second star to the right and straight on till morning.")
        film("Snow White and the Seven Dwarfs (1937)","Magic mirror on the wall","Who’s the fairest one of all?","What a cute little chair!","Oh, how silly of me!")
        film("Cinderella (1950)","Even miracles take a little time.","It’s midnight!","Why, it’s like a dream.","Oh, thank you so much!")
        film("The Jungle Book (1967)","I’m not afraid.","Look me in the eye.","You can count on me.","Hey, man-cub!")
        film("Pinocchio (1940)","I’m a real boy!","Let your conscience be your guide.","I can move!","I can talk!")
        film("The Adventures of Robin Hood (1938)","Welcome to Sherwood!","You speak treason!","Fluently.")
        film("The General (1926)","I want to enlist.")
        film("Sherlock Jr. (1924)","Follow your man closely.")
        film("Charade (1963)","Do we know each other?","Why do people have to tell lies?","How do you shave in there?")
        film("His Girl Friday (1940)","I’m getting married tomorrow.","You’re a newspaper man.")
    }
}
internal fun pickLine(recent:List<Int>):Int =
    filmLines.indices.filterNot { it in recent.takeLast(8) }.random()

internal object LaunchQuote {
    private var selected:FilmLine?=null
    fun read(ctx:Context):FilmLine = selected ?: run {
        val prefs=ctx.getSharedPreferences("local_cinema",0)
        val past=prefs.getString("seen","").orEmpty().split(',').mapNotNull(String::toIntOrNull)
        val next=pickLine(past)
        prefs.edit().putString("seen",(past+next).takeLast(8).joinToString(",")).apply()
        filmLines[next].also { selected=it }
    }
}

@Composable internal fun Cinema(quote:FilmLine?) {
    val motion=android.animation.ValueAnimator.areAnimatorsEnabled() && DeviceMemory.budget.workers>1
    val reveal=remember { Animatable(if(motion) 0.45f else 1f) }
    if(motion) LaunchedEffect(Unit) { reveal.animateTo(1f,tween(550)) }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xff102846),Color(0xff040914)))),contentAlignment=Alignment.Center) {
        if(motion) {
            val light=rememberInfiniteTransition(label="light").animateFloat(-.2f,1.2f,infiniteRepeatable(tween(4300),RepeatMode.Reverse),label="sweep")
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.radialGradient(listOf(Color(0x3845B9FF),Color.Transparent),
                    androidx.compose.ui.geometry.Offset(size.width*light.value,size.height*.38f),size.width*.48f))
            }
        }
        Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp),modifier=Modifier.padding(24.dp)) {
            Text("ThirksIPTV",color=Color.White,style=MaterialTheme.typography.headlineLarge,modifier=Modifier.graphicsLayer { alpha=reveal.value })
            Text("Getting your entertainment ready for you...",color=Color.White)
            if(motion) LinearProgressIndicator(Modifier.width(164.dp).height(2.dp),color=Color(0xff71ccff))
            quote?.let {
                Spacer(Modifier.height(16.dp))
                Text("“${it.line}”",color=Color.White)
                Text(it.film,color=Color(0xffafd4ee),style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}

internal fun homeUsable(snapshot:Boolean,index:Boolean,content:Boolean,loading:Boolean,count:Int)=
    snapshot && index && (content || !loading || count==0)

internal fun showCinema(cold:Boolean,recoverySettings:Boolean,enabled:Boolean=true)=cold && enabled && !recoverySettings
