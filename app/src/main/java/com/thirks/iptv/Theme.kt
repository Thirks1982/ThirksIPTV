package com.thirks.iptv

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

/** Persisted appearance preferences shared by TV and touch layouts. */
object Theme {
    const val MIDNIGHT = "midnight_blue"
    val midnight get() = mode == MIDNIGHT
    val midnightSelection = Color(0xFF284F77)
    val focusOutline get() = if (midnight) Color(0xFFC2F3FF) else Color.White
    private var p: android.content.SharedPreferences? = null
    var mode by mutableStateOf("aurora"); private set
    internal var typeface by mutableStateOf(AppTypeface.Android); private set
    internal fun changeTypeface(value: AppTypeface) {
        typeface = value
        p?.edit()?.putString("typeface", value.id)?.apply()
    }
    var posterSize by mutableStateOf("Medium"); private set
    var tvDensity by mutableStateOf("Standard"); private set
    val tvScale:Float get()=when(tvDensity) { "Compact"->0.90f; "Large"->1.13f; else->1f }
    val tvRowPadding:Int get()=when(tvDensity) { "Compact"->3; "Large"->7; else->4 }
    val tvLogoSize:Int get()=when(tvDensity) { "Compact"->24; "Large"->36; else->29 }
    fun changeTvDensity(value:String) { if(value in listOf("Compact","Standard","Large")) { tvDensity=value; p?.edit()?.putString("tvDensity",value)?.apply() } }
    fun tvTypography():Typography {
        val t=Typography()
        val scale=tvScale
        fun fit(style:TextStyle,size:Int,line:Int)=style.copy(fontSize=(size*scale).sp,lineHeight=(line*scale).sp)
        return t.copy(
            headlineLarge=fit(t.headlineLarge,30,36),headlineMedium=fit(t.headlineMedium,25,30),headlineSmall=fit(t.headlineSmall,21,26),
            titleLarge=fit(t.titleLarge,19,24),titleMedium=fit(t.titleMedium,15,20),titleSmall=fit(t.titleSmall,13,17),
            bodyLarge=fit(t.bodyLarge,14,18),bodyMedium=fit(t.bodyMedium,13,17),bodySmall=fit(t.bodySmall,11,15),
            labelLarge=fit(t.labelLarge,12,16),labelMedium=fit(t.labelMedium,11,14),labelSmall=fit(t.labelSmall,10,13))
    }
    val defaultMenu=listOf("Home","Search","Live TV","Sports Centre","Movies","Series","Streaming Hub","My Library","Recordings","Add-ons","Settings")
    var menuOrder by mutableStateOf(defaultMenu); private set
    var hideRecordings by mutableStateOf(true); private set
    var autoHideMenu by mutableStateOf(true); private set
    var fadeHeader by mutableStateOf(true); private set
    var clockSize by mutableStateOf("Medium"); private set
    val clockSizes = listOf("Extra Small","Small","Medium","Large")
    val clockSp get()=when(clockSize) {"Extra Small"->10.sp;"Small"->12.sp;"Large"->22.sp;else->16.sp}
    private var hubs by mutableStateOf<Map<String,HubPrefs>>(emptyMap())
    var hubUkOnly by mutableStateOf(false); private set
    internal fun setHubUkOnly(value:Boolean) {
        hubUkOnly=value
        p?.edit()?.putBoolean("hubUkOnly",value)?.apply()
    }
    internal fun prefs(service:HubService)=hubs[servicesByName.getValue(service.name).key] ?: HubPrefs(service.isNetflix,service.rows())
    internal fun saveHub(service:HubService,value:HubPrefs) {
        hubs=hubs+(servicesByName.getValue(service.name).key to value)
        p?.edit()?.putBoolean(service.pref+"Visible",value.enabled)?.putString(service.pref+"Rows",value.encode())?.apply()
    }
    val visibleMenu get()=menuOrder.filter { id ->
        (!hideRecordings || id!="Recordings")
    }
    fun moveMenu(id:String,delta:Int) {
        val list=menuOrder.toMutableList()
        val i=list.indexOf(id)
        val target=(i+delta).coerceIn(0,list.lastIndex)
        if(i>=0 && i!=target){list.add(target,list.removeAt(i));menuOrder=list.toList();p?.edit()?.putString("menuOrder",list.joinToString("|"))?.apply()}
    }
    fun resetMenu(){menuOrder=defaultMenu;p?.edit()?.remove("menuOrder")?.apply()}
    fun changeHideRecordings(value:Boolean){hideRecordings=value;p?.edit()?.putBoolean("hideRecordings",value)?.apply()}
    fun changeAutoHideMenu(value:Boolean){autoHideMenu=value;p?.edit()?.putBoolean("autoHideMenu",value)?.apply()}
    fun changeFadeHeader(value:Boolean){fadeHeader=value;p?.edit()?.putBoolean("fadeHeader",value)?.apply()}
    fun changeClockSize(value:String){if(value in clockSizes){clockSize=value;p?.edit()?.putString("clockSize",value)?.apply()}}
    val posterWidth: Int get() = when(posterSize) { "Small" -> 100; "Large" -> 160; else -> 128 }
    fun changePosterSize(size: String) { posterSize = size; p?.edit()?.putString("posterSize", size)?.apply() }
    fun init(ctx: Context) { p = ctx.getSharedPreferences("theme", 0); typeface = AppTypeface.fromId(p?.getString("typeface", null)); mode = when(val saved=p?.getString("mode", "aurora")) { "cinema", "adaptive", "grey", "dark", MIDNIGHT -> saved; else -> "aurora" }; posterSize = p?.getString("posterSize", "Medium") ?: "Medium"; tvDensity=p?.getString("tvDensity","Standard")?.takeIf{it in listOf("Compact","Standard","Large")} ?: "Standard"; val savedMenu=p?.getString("menuOrder","").orEmpty().split("|").map { if(it in servicesByName) "Streaming Hub" else it }.filter{it in defaultMenu}.distinct();hubs=servicesByName.values.associate { service ->
            service.key to HubPrefs.decode(p?.getBoolean(service.pref+"Visible",service==netflix) ?: false,
                p?.getString(service.pref+"Rows","").orEmpty(),service.rows())
        }
        hubUkOnly=p?.getBoolean("hubUkOnly",false) ?: false
        menuOrder=(savedMenu+defaultMenu).distinct().toMutableList().apply {
            var anchor="Series"
            for(id in listOf("Streaming Hub","My Library")) {
                if(id !in savedMenu) { remove(id);add(indexOf(anchor)+1,id) }
                anchor=id
            }
            if("Search" !in savedMenu) { remove("Search");add(indexOf("Home")+1,"Search") }
        }
        hideRecordings=p?.getBoolean("hideRecordings",true) ?: true;autoHideMenu=p?.getBoolean("autoHideMenu",true) ?: true;fadeHeader=p?.getBoolean("fadeHeader",true) ?: true;clockSize=p?.getString("clockSize","Medium")?.takeIf{it in clockSizes} ?: "Medium" }
    private var artworkAccent by mutableStateOf<Color?>(null)
    fun updateArtworkAccent(c: Color?) { artworkAccent = c }
    val accent: Color get() = when(mode) { MIDNIGHT -> Color(0xFF91DCFF); "dark" -> Color(0xFFB1C8E0); "cinema" -> Color(0xFFF2A66C); "grey" -> Color(0xFFCCD5DF); "adaptive" -> artworkAccent ?: Color(0xFF58DFFF); else -> Color(0xFF58DFFF) }
    val base: Color get() = when(mode) { MIDNIGHT -> Color(0xFF060F20); "dark" -> Color(0xFF080A0E); "cinema" -> Color(0xFF1B1014); "grey" -> Color(0xFF17191C); else -> Color(0xFF080F20) }
    val panel: Color get() = when(mode) { MIDNIGHT -> Color(0xF011253F); "dark" -> Color(0xEB181C24); "cinema" -> Color(0xE529191D); "grey" -> Color(0xE5212429); else -> Color(0xE5102036) }
    val glow: Color get() = when(mode) { MIDNIGHT -> Color(0xFF3079BC); "dark" -> Color(0xFF30394A); "cinema" -> Color(0xFFB95030); "grey" -> Color(0xFF68717B); "adaptive" -> accent; else -> Color(0xFF7951C9) }
    fun set(m: String) { mode = m; p?.edit()?.putString("mode", m)?.apply() }
}
