package com.thirks.iptv

import android.content.Context
import android.content.Intent
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import java.util.*
import java.time.*

internal fun pounds(value:Long?)=value?.let { String.format(Locale.UK,"£%.6f",it/1000000.0) } ?: "unknown"
private fun amount(text:String)=text.toBigDecimalOrNull()?.movePointRight(6)?.longValueExact()
    ?.takeIf { it in -1000000000L..1000000000L } ?: error("Invalid amount")

@Composable internal fun AiControls(ctx:Context,enabled:Boolean) {
    val scope=rememberCoroutineScope()
    var book by remember { mutableStateOf(AiBook()) }
    var log by remember { mutableStateOf(emptyList<AiActivity>()) }
    var status by remember { mutableStateOf("Local snapshot · sync to check Dropbox") }
    var busy by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val local=AiLocal(ctx)
            book=local.book()
            log=local.log()
        }
    }
    fun sync(create:Boolean=false,edit:((AiBook)->Unit)?=null) {
        if(busy || !enabled) return
        busy=true
        scope.launch {
            status="Checking encrypted document…"
            try {
                book=withContext(Dispatchers.IO) { AiEngine.lock.withLock { AiRemote(ctx).update(create,edit) } }
                status="Synced · "+Date()
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { status="Unconfirmed · check Dropbox, saved passphrase and revision. Sync before retrying." }
            finally { busy=false }
        }
    }
    val now=System.currentTimeMillis()
    val spent=remember(book) { book.spent(now) }
    val month=monthAi(now)
    val day=Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).dayOfMonth
    val forecast=spent*month.lengthOfMonth()/day
    val balance=remember(book) { book.balance() }
    Text("Budget and usage · shared across all devices · estimates only")
    Text("UTC $month · ${pounds(spent)} of £0.50 · reserved ${pounds(book.held())} · projected ${pounds(forecast)}")
    if(spent+book.held()>=AI_WARNING) Text(if(spent+book.held()>=AI_LIMIT) "Budget reached" else "Warning · £0.40 reached")
    Text("Estimated credit ${pounds(balance)} · "+if(forecast>0) "%.1f months".format(balance.coerceAtLeast(0).toDouble()/forecast) else "lifespan unknown")
    Text("Check actual charges in Google AI Studio. No purchases or automatic top-ups. Automatic paid requests locked pending three-device tests.")
    Text("Shared cache · ${book.cache.values.count { it.expires>now }} fresh · $status")
    SettingsButton(enabled=enabled && !busy,onClick={ sync() }) { Text("Sync AI data now") }
    listOf("Features and schedules","Budget adjustments","Activity log","Advanced").forEach { name ->
        SettingsButton(onClick={ panel=if(panel==name) "" else name }) { Text(name) }
        if(panel==name) when(name) {
            "Features and schedules" -> {
                Text("Local switches · shared schedule in local time. Blank for manual only. 1234567 daily, 1 Monday, 15 Monday and Friday.")
                AiTask.values().forEach { task ->
                    val prefs=aiPrefs(ctx)
                    var active by remember { mutableStateOf(prefs.getBoolean(task.name,false)) }
                    SettingsButton(onClick={ active=!active; prefs.edit().putBoolean(task.name,active).apply() }) {
                        Text(task.label+if(active) " · On" else " · Off")
                    }
                    val slot=book.slots[task] ?: AiSlot()
                    var days by remember(slot) { mutableStateOf(slot.days) }
                    var hour by remember(slot) { mutableStateOf(slot.hour.toString()) }
                    ProviderField(days,{ days=it.filter { d -> d in '1'..'7' }.take(7) },"Weekdays")
                    ProviderField(hour,{ hour=it.take(2) },"Hour (0–23)")
                    SettingsButton(enabled=enabled && !busy && hour.toIntOrNull() in 0..23,onClick={
                        val next=AiSlot(days,hour.toInt())
                        sync { it.slots[task]=next }
                    }) { Text("Save schedule") }
                    val usage=remember(book,task) { book.ledger.values.filter { it.task==task && monthAi(it.time)==month } }
                    val last=remember(log,task) { log.firstOrNull { it.task==task && it.status in setOf("Verified","Free source","Shared cache") } }
                    Text("Last success · "+(last?.let { Date(it.time).toString() } ?: "none in local log"))
                    Text("Next slot · "+(slot.next(now)?.let { Date(it) } ?: "manual")+" · "+pounds(usage.sumOf { it.cost }))
                }
            }
            "Budget adjustments" -> {
                var value by remember { mutableStateOf("") }
                Text("Enter opening credit or a manual top-up as a positive amount. Use signed corrections to reconcile billing. Confirm against Google before recording.")
                ProviderField(value,{ value=it.take(12) },"GBP")
                fun adjust(spend:Boolean) {
                    val input=value
                    value=""
                    val id=UUID.randomUUID().toString()
                    sync { b ->
                        val delta=amount(input)
                        if(spend) require(b.spent(now)+delta>=0)
                        b.record(AiReceipt(id,now,if(spend) delta else 0,credit=if(spend) 0 else delta))
                    }
                }
                SettingsButton(enabled=enabled && !busy && value.isNotBlank(),onClick={ adjust(false) }) { Text("Record credit change") }
                SettingsButton(enabled=enabled && !busy && value.isNotBlank(),onClick={ adjust(true) }) { Text("Correct monthly spend") }
                book.holds.values.forEach { hold ->
                    Text("${hold.device} · ${hold.task.label} · ${pounds(hold.estimate)} held until reconciled. Check billing first.")
                    SettingsButton(enabled=enabled && !busy && now>=hold.end && value.isNotBlank(),onClick={
                        val input=value
                        value=""
                        sync { it.settle(hold,null,now,amount(input)) }
                    }) { Text("Confirm actual charge for expired request") }
                }
            }
            "Activity log" -> AiHistory(log) {
                scope.launch { withContext(Dispatchers.IO) { AiLocal(ctx).clear() }; log=emptyList() }
            }
            else -> {
                Text("First device only · link Dropbox and save a backup passphrase. Create never overwrites an existing document.")
                SettingsButton(enabled=enabled && !busy,onClick={ sync(true) }) { Text("Create encrypted shared AI document") }
                var fx by remember(book) { mutableStateOf(book.rates.fx.toString()) }
                var tax by remember(book) { mutableStateOf(book.rates.tax.toString()) }
                var safety by remember(book) { mutableStateOf(book.rates.safety.toString()) }
                ProviderField(fx,{ fx=it },"GBP per USD")
                ProviderField(tax,{ tax=it },"Tax %")
                ProviderField(safety,{ safety=it },"Safety multiplier")
                SettingsButton(enabled=enabled && !busy,onClick={
                    val inputs=listOf(fx,tax,safety)
                    sync {
                        require(it.holds.isEmpty())
                        val rates=AiRates(inputs[0].toDouble(),inputs[1].toDouble(),inputs[2].toDouble())
                        AiMeter(1,1,0,0).cost(AiModel.SEARCH,rates)
                        it.rates=rates
                    }
                }) { Text("Save shared rates") }
            }
        }
    }
}

@Composable private fun AiHistory(log:List<AiActivity>,clear:()->Unit) {
    val ctx=LocalContext.current
    var search by remember { mutableStateOf("") }
    var page by remember(search) { mutableIntStateOf(0) }
    ProviderField(search,{ search=it },"Filter by task, status, device or model")
    val rows by produceState(emptyList<AiActivity>(),log,search) {
        value=withContext(Dispatchers.Default) {
            log.filter { entry ->
                val detail=listOf(entry.task.label,entry.device,entry.reason,entry.status,entry.model?.id,
                    if(entry.manual) "manual" else "automatic",entry.citation,Date(entry.time)).joinToString(" ")
                detail.contains(search,true)
            }
        }
    }
    Text("${rows.size} entries · known estimates ${pounds(rows.sumOf { it.cost ?: 0 })} · ${rows.count { it.cost==null }} unknown")
    val totals=remember(rows) { rows.mapNotNull { it.usage } }
    Text("Reported tokens · in ${totals.sumOf { it.input }} · out ${totals.sumOf { it.output }} · thinking ${totals.sumOf { it.thinking ?: 0 }} · queries ${totals.sumOf { it.queries ?: 0 }}")
    rows.drop(page*8).take(8).forEach { row ->
        Text("${Date(row.time)} · ${row.task.label} · ${row.status} · ${pounds(row.cost)}")
        Text("${row.reason} · ${if(row.manual) "manual" else "automatic"} · ${row.device} · ${row.model?.id ?: "local"} · ${row.duration} ms")
        row.usage?.let { Text("In ${it.input} · out ${it.output} · thinking ${it.thinking ?: "?"} · queries ${it.queries ?: "?"}") }
        row.citation?.let { Text(it) }
    }
    if(page>0) SettingsButton(onClick={ page-- }) { Text("Previous") }
    if(rows.size>(page+1)*8) SettingsButton(onClick={ page++ }) { Text("Next") }
    SettingsButton(onClick={
        val intent=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,aiJson.toJson(rows))
        runCatching { ctx.startActivity(Intent.createChooser(intent,"Share sanitised log")) }
    }) { Text("Export filtered activity") }
    SettingsButton(onClick={ page=0; clear() }) { Text("Clear local activity · keep ledger") }
}
