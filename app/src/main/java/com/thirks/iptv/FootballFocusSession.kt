package com.thirks.iptv

import android.content.Context
import androidx.compose.runtime.*

internal class FootballFocusSession(context: Context) {
    private val prefs = context.getSharedPreferences("football_focus", Context.MODE_PRIVATE)
    private val gson=com.google.gson.Gson()
    private val restored=runCatching {
        gson.fromJson(prefs.getString("session",null),SavedFocus::class.java)?.restored(System.currentTimeMillis())
    }.getOrNull()
    var active by mutableStateOf(restored?.active==true)
        private set
    var selection by mutableStateOf(restored?.selection ?:
        FocusSelection(leagues = prefs.getStringSet("leagues", emptySet()).orEmpty().toSet()))
        private set
    var boundSource=restored?.boundSource
        private set
    private var pinned by mutableStateOf(restored?.pinned?.let { FocusMainGame(it) })
    var main:FocusMainGame?
        get()=pinned
        set(value) {
            val old=pinned
            val source=value?.channel?.let(LiveIdentity::source) ?:
                boundSource?.takeIf { value!=null && old?.event?.let { sameFocusMatch(it,value.event) }==true }
            if(old?.event!=value?.event || boundSource!=source) {
                boundSource=source
                pinned=value
                persistSession()
            } else pinned=value
        }
    var pollStatus by mutableStateOf(FocusPollStatus())

    fun diagnostics():String {
        fun time(value:Long)=if(value<=0) "—" else java.text.DateFormat.getTimeInstance().format(java.util.Date(value))
        return "Football Focus · "+(if(active) "Alerts active" else "Alerts off")+
            "\nPinned fixture · "+(main?.event?.title ?: "—")+
            "\nSubscriptions · ${selection.matches.size} fixtures, ${selection.teams.size} teams, ${selection.leagues.size} competitions"+
            "\nLast successful poll · ${time(pollStatus.success)} · Next poll · ${time(pollStatus.next)}"+
            "\nLast failure · "+pollStatus.failure.ifBlank { "—" }
    }

    private fun persistSession() {
        val subscriptions=if(active) selection else FocusSelection(leagues=if(rememberLeagues) selection.leagues else emptySet())
        prefs.edit().putString("session",gson.toJson(SavedFocus(active,subscriptions,pinned?.event,boundSource))).apply()
    }

    var seconds by mutableIntStateOf(footballFocusInterval(prefs.getInt("interval", 30)))
        private set
    var incidents by mutableStateOf(FocusIncident.entries.filter {
        it != FocusIncident.Correction && prefs.getBoolean("alert_" + it.name, it.enabledByDefault)
    }.toSet())
        private set
    var showScorer by mutableStateOf(prefs.getBoolean("scorer", true))
        private set
    var rememberLeagues by mutableStateOf(prefs.getBoolean("remember", true))
        private set
    var autoFlip by mutableStateOf(prefs.getBoolean("auto_flip",false))
        private set
    var matches by mutableStateOf<List<FocusMatch>>(emptyList())
        private set
    fun saveAutoFlip(value:Boolean){autoFlip=value;prefs.edit().putBoolean("auto_flip",value).apply()}
    fun updateMatches(rows:List<FocusMatch>,failed:Boolean){
        val cutoff=System.currentTimeMillis()-4*60*60_000L
        if(main?.event?.let { event -> !restorableFocusFixture(event,System.currentTimeMillis()) ||
            rows.any { sameFocusMatch(event,it.event) && it.event.phase=="post" } }==true) main=null
        matches=(rows+matches.filter { old -> old.event.start>=cutoff && (failed || old.event.phase=="post") && rows.none{sameFocusMatch(old.event,it.event)} }).distinctBy{footballFocusMatchId(it.event)}
    }
    var waiting by mutableStateOf(false)
    var liveCount by mutableIntStateOf(0)
    var alert by mutableStateOf<FocusAlert?>(null)
        private set
    var flipEvent by mutableStateOf<SportEvent?>(null)
        private set

    private val queued = ArrayDeque<FocusAlert>()

    fun setInterval(value: Int) {
        seconds = footballFocusInterval(value)
        prefs.edit().putInt("interval", seconds).apply()
    }

    fun setOptions(value: Set<FocusIncident>) {
        incidents = value
        prefs.edit().apply { FocusIncident.entries.forEach { putBoolean("alert_" + it.name, it in value) } }.apply()
    }

    fun setScorer(value: Boolean) {
        showScorer = value
        prefs.edit().putBoolean("scorer", value).apply()
    }

    fun setRemember(value: Boolean) {
        rememberLeagues = value
        persistLeagues()
        persistSession()
    }

    private fun persistLeagues() {
        prefs.edit().putBoolean("remember", rememberLeagues)
            .putStringSet("leagues", if (rememberLeagues) selection.leagues else emptySet()).apply()
    }

    fun start(value: FocusSelection) {
        if (selection != value) {clearAlerts();matches=emptyList()}
        selection = value
        persistLeagues()
        active = !value.empty
        persistSession()
    }

    fun stop() {
        active = false
        main = null
        selection = FocusSelection(leagues = if (rememberLeagues) selection.leagues else emptySet())
        liveCount = 0
        matches=emptyList()
        waiting = false
        pollStatus=FocusPollStatus()
        clearAlerts()
        persistSession()
    }

    fun clearAlerts() {
        alert = null
        flipEvent = null
        queued.clear()
    }

    fun enqueue(value: FocusAlert) {
        if (value.kind == FocusIncident.Correction) {
            queued.removeAll { it.kind == FocusIncident.Goal && sameFocusMatch(it.event, value.event) }
            if (alert?.let { it.kind == FocusIncident.Goal && sameFocusMatch(it.event, value.event) } == true) {
                show(value)
                return
            }
        }
        if (alert == null) show(value)
        else if (queued.size < 12) queued.addLast(value)
    }

    /** Update a still-visible or queued alert; never resurrect a dismissed goal. */
    fun enrichGoal(value:FocusAlert) {
        fun matches(old:FocusAlert)=old.kind==FocusIncident.Goal && old.actor.isBlank() &&
            old.event.score==value.event.score && sameFocusMatch(old.event,value.event)
        if(alert?.let(::matches)==true) alert=value
        for(i in queued.indices) if(matches(queued[i]))queued[i]=value
    }

    fun dismiss() {
        alert = null
        queued.removeFirstOrNull()?.let(::show)
    }

    private fun show(value: FocusAlert) {
        alert = value
        flipEvent = value.event
    }
}
