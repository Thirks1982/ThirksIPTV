package com.thirks.iptv

import androidx.compose.animation.Crossfade
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.*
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
        // Short spoken phrases, by title and year of the film or episode.
        // Append only: local history stores indices into this list.
        film("Jaws (1975)","You’re gonna need a bigger boat.")
        film("Star Wars (1977)","May the Force be with you.")
        film("Happy Days (1976)","Sit on it!")
        film("Taxi Driver (1976)","You talkin’ to me?")
        film("The Terminator (1984)","I’ll be back.")
        film("E.T. the Extra-Terrestrial (1982)","E.T. phone home.")
        film("The Princess Bride (1987)","As you wish.")
        film("Star Trek: The Next Generation (1987)","Make it so.")
        film("The A-Team (1983)","I love it when a plan comes together.")
        film("Home Alone (1990)","I made my family disappear.")
        film("The Matrix (1999)","There is no spoon.")
        film("The Sixth Sense (1999)","I see dead people.")
        film("Friends (1999)","Pivot!")
        film("The Simpsons (1993)","Dental plan!")
        film("Finding Nemo (2003)","Fish are friends, not food.")
        film("Gladiator (2000)","Are you not entertained?")
        film("The Dark Knight (2008)","Why so serious?")
        film("Lost (2007)","We have to go back!")
        film("Heroes (2006)","Save the cheerleader, save the world.")
        film("Game of Thrones (2011)","Winter is coming.")
        film("Stranger Things (2016)","Friends don’t lie.")
        film("The Mandalorian (2019)","This is the way.")
        film("Black Panther (2018)","Wakanda forever!")
        film("Avengers: Endgame (2019)","I love you 3000.")
        film("Ted Lasso (2020)","Be a goldfish.")
        film("The Bear (2022)","Yes, Chef!")
        film("Severance (2022)","The work is mysterious and important.")
        film("Barbie (2023)","Hi, Barbie!")
        film("Dune: Part Two (2024)","As written.")
    }
}

// One draw per era before starting a new round. Keep the large classic
// collection without letting its size determine the first quote.
internal fun quoteDeck(recent:List<Int>):List<Int> {
    val buckets=filmLines.indices.filterNot { it in recent.takeLast(8) }
        .groupBy { filmLines[it].film.substringAfterLast('(').take(3).toInt().coerceAtLeast(196) }
        .values.map { it.shuffled().iterator() }
    return buildList {
        while(buckets.any { it.hasNext() }) buckets.shuffled().forEach { if(it.hasNext()) add(it.next()) }
    }
}
internal fun pickLine(recent:List<Int>)=quoteDeck(recent).first()

@Composable private fun StartupQuotes(motion:Boolean) {
    val context=LocalContext.current
    val quote by produceState<FilmLine?>(null,context) {
        withContext(Dispatchers.IO) {
            val prefs=context.getSharedPreferences("local_cinema",0)
            var history=prefs.getString("seen","").orEmpty().split(',').mapNotNull(String::toIntOrNull)
            for(index in quoteDeck(history)) {
                ensureActive()
                value=filmLines[index]
                history=(history+index).takeLast(8)
                prefs.edit().putString("seen",history.joinToString(",")).apply()
                delay(3000)
            }
        }
    }
    Crossfade(quote,animationSpec=tween(if(motion) 180 else 0),label="Startup quote") { line ->
        Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
            Text(line?.let { "“${it.line}”" }.orEmpty(),color=Color.White,textAlign=TextAlign.Center,
                minLines=3,maxLines=3)
            Text(line?.film.orEmpty(),color=Color(0xffafd4ee),style=MaterialTheme.typography.bodySmall,
                textAlign=TextAlign.Center,minLines=2,maxLines=2)
        }
    }
}

internal enum class LaunchStage(val percent:Int,val description:String) {
    Update(0,"Checking for updates"), Library(10,"Loading your library"),
    Catalogue(25,"Reading saved catalogue"), Channels(45,"Preparing your TV channels"),
    Titles(70,"Preparing movies and TV shows"), Home(85,"Restoring your Home screen"),
    Layout(95,"Finishing touches")
}

@Composable internal fun StartupProgress(stage:LaunchStage):Boolean {
    val motion=remember { android.os.Build.VERSION.SDK_INT>=26 &&
        android.animation.ValueAnimator.areAnimatorsEnabled() && DeviceMemory.budget.workers>1 }
    val activity=LocalContext.current as? MainActivity
    val live=if(stage==LaunchStage.Channels && activity!=null) activity.liveProgress.collectAsState().value else null
    val percent=live?.percent ?: stage.percent
    val label=live?.label ?: stage.description
    val progress=animateFloatAsState(percent/100f,tween(if(motion) 220 else 0),label="Startup")
    Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)) {
        androidx.compose.foundation.Canvas(Modifier.width(194.dp).height(3.dp)) {
            drawRect(Color(0xff294361))
            drawRect(Color(0xff71ccff),size=size.copy(width=size.width*progress.value))
        }
        Text("$percent%  ·  $label",style=MaterialTheme.typography.bodySmall,
            color=Color(0xffafd4ee),textAlign=TextAlign.Center)
    }
    return motion
}

@Composable internal fun Cinema(quotes:Boolean,stage:LaunchStage) {
    val brush=remember { Brush.verticalGradient(listOf(Color(0xff102846),Color(0xff040914))) }
    Box(Modifier.fillMaxSize().background(brush),contentAlignment=Alignment.Center) {
        Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp),modifier=Modifier.padding(24.dp)) {
            Text("ThirksIPTV",color=Color.White,style=MaterialTheme.typography.headlineLarge)
            Text("Getting your entertainment ready for you...",color=Color.White)
            val motion=StartupProgress(stage)
            if(quotes) {
                Spacer(Modifier.height(16.dp))
                StartupQuotes(motion)
            }
        }
    }
}

internal fun homeUsable(snapshot:Boolean,index:Boolean,content:Boolean,loading:Boolean,count:Int)=
    snapshot && index && (content || !loading || count==0)

internal fun showCinema(cold:Boolean,recoverySettings:Boolean,enabled:Boolean=true)=cold && enabled && !recoverySettings
