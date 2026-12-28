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
    var initialized by remember { mutableStateOf(false) }
    var readiness by remember { mutableStateOf("") }
    var panel by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val local=AiLocal(ctx)
            status=try {
                aiPass(Dropbox(ctx).linked) { DevicePassphrase(ctx).read() }
                "Dropbox linked · passphrase saved · sync to verify ledger"
            } catch(e:Exception) { aiFailure(e,"Dropbox setup") }
            initialized=local.hasSnapshot()
            book=local.book()
            log=local.log()
        }
    }
    fun sync(create:Boolean=false,checkModels:Boolean=false,edit:((AiBook)->Unit)?=null) {
        if(busy || !enabled) return
        busy=true
        readiness=""
        scope.launch {
            status="Checking encrypted document…"
            try {
                book=withContext(Dispatchers.IO) { AiEngine.lock.withLock { AiRemote(ctx).update(create,edit) } }
                initialized=true
                status="Synced · "+Date()
                if(checkModels) {
                    readiness="Checking Google models without generating content…"
                    readiness=withContext(Dispatchers.IO) {
                        val key=aiKey(ctx).read()
                        AiModel.values().map { model ->
                            try {
                                AiRest.available(key,model)
                                val ready=when {
                                    book.holds.isNotEmpty() -> "reservation pending · review Budget adjustments"
                                    book.balance()<model.reservation(book.rates) -> "insufficient recorded credit · check Budget adjustments"
                                    book.spent(System.currentTimeMillis())+model.reservation(book.rates)>AI_LIMIT -> "monthly limit"
                                    else -> "estimated credit available"
                                }
                                model.id+" · accessible · "+ready
                            } catch(e:Exception) { model.id+" · "+aiFailure(e,"Google model check") }
                        }.joinToString("\n")
                    }
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                if(readiness.isNotEmpty()) readiness=aiFailure(e,"Reading device key")
                else status=aiFailure(e,if(create) "Creating AI document" else "Checking Dropbox ledger")
            }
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
    Text("Spent in $month UTC · ${pounds(spent)} of £0.50 · reserved ${pounds(book.held())} · projected ${pounds(forecast)}")
    if(spent+book.held()>=AI_WARNING) Text(if(spent+book.held()>=AI_LIMIT) "Budget reached" else "Warning · £0.40 reached")
    Text("Estimated credit remaining ${pounds(balance)} · "+if(forecast>0) "%.1f months".format(balance.coerceAtLeast(0).toDouble()/forecast) else "lifespan unknown")
    Text("Estimates count every search as billable. Included searches may reduce actual charges. Check actual charges in Google AI Studio. No purchases or automatic top-ups. Automatic paid requests locked pending three-device tests.")
    Text("Shared cache · ${book.cache.values.count { it.expires>now }} fresh · $status")
    if(!initialized) {
        Text("First setup · Google AI needs its own encrypted Dropbox document. Your normal backup does not create it. Sync first to check for an existing document.")
        if(status.startsWith("AI document missing")) {
            Text("Create once on the first device only. If you used AI on another device, verify the Dropbox account before continuing.")
            SettingsButton(enabled=enabled && !busy,onClick={ sync(true) }) { Text("Create encrypted shared AI document") }
        }
    }
    SettingsButton(enabled=enabled && !busy,onClick={ sync() }) { Text("Sync AI data now") }
    SettingsButton(enabled=enabled && !busy,onClick={ sync(checkModels=true) }) { Text("Check AI setup · no generation or charge") }
    if(readiness.isNotBlank()) Text(readiness)
    if(initialized && balance<=0) Text("No available credit recorded. After syncing, use Budget adjustments to enter your verified remaining balance. This does not buy credit.")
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
                val opening=book.ledger.isEmpty() && book.holds.isEmpty()
                Text(status)
                Text("Recorded available credit "+pounds(balance)+" · monthly limit £0.50")
                Text(if(!initialized) "Sync AI data first to check for an existing balance."
                    else if(opening) "Enter your current Google prepaid balance in pounds, once for all devices. This does not purchase credit."
                    else "Enter the remaining balance shown by Google, including any top-ups. Set balance records only the difference. Monthly spend corrections are separate signed changes.")
                ProviderField(value,{ value=it.take(12) },"GBP")
                fun adjust(spend:Boolean) {
                    val expected=balance
                    val input=value
                    value=""
                    val id=UUID.randomUUID().toString()
                    sync { b ->
                        val delta=try { amount(input.trim()) } catch(e:Exception) { throw AiBlocked("Enter a GBP amount such as 4.83 without a currency symbol") }
                        if(opening && !spend) {
                            b.openCredit(id,now,delta)
                            return@sync
                        }
                        if(spend) {
                            if(b.spent(now)+delta<0) throw AiBlocked("Monthly spend cannot be negative")
                            b.record(AiReceipt(id,now,delta))
                        } else b.setCredit(id,now,expected,delta)
                    }
                }
                SettingsButton(enabled=enabled && initialized && !busy && value.isNotBlank(),onClick={ adjust(false) }) { Text(if(opening) "Save opening balance" else "Set exact remaining balance") }
                SettingsButton(enabled=enabled && initialized && !opening && !busy && value.isNotBlank(),onClick={ adjust(true) }) { Text("Correct monthly spend") }
                book.holds.values.forEach { hold ->
                    Text("${java.util.Date(hold.start)} · ${hold.device} · ${hold.task.label} · ${pounds(hold.estimate)} held until reconciled. Check billing first.")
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
                    if(entry.manual) "manual" else "automatic",entry.citation,entry.exchange?.prompt,entry.exchange?.response,Date(entry.time)).joinToString(" ")
                detail.contains(search,true)
            }
        }
    }
    Text("${rows.size} entries · known estimates ${pounds(rows.sumOf { it.cost ?: 0 })} · ${rows.count { it.cost==null }} unknown")
    val totals=remember(rows) { rows.mapNotNull { it.usage } }
    if(totals.any { it.queries==null }) Text("Search total excludes unreported queries.")
    Text("Reported tokens · in ${totals.sumOf { it.input }} · out ${totals.sumOf { it.output }} · thinking ${totals.sumOf { it.thinking ?: 0 }} · queries ${totals.sumOf { it.queries ?: 0 }}")
    var expanded by remember(search,page,log) { mutableStateOf<Int?>(null) }
    rows.drop(page*8).take(8).forEachIndexed { index,row ->
        Text("${Date(row.time)} · ${row.task.label} · ${row.status} · ${pounds(row.cost)}")
        Text("${row.reason} · ${if(row.manual) "manual" else "automatic"} · ${row.device} · ${row.model?.id ?: "local"} · ${row.duration} ms")
        row.usage?.let { Text("In ${it.input} · out ${it.output} · thinking ${it.thinking ?: "?"} · queries ${it.queries ?: "?"}") }
        SettingsButton(onClick={ expanded=if(expanded==index) null else index }) {
            Text(if(expanded==index) "Hide details" else "Request, response and costs")
        }
        if(expanded==index) RequestTable(row)
    }
    if(page>0) SettingsButton(onClick={ page-- }) { Text("Previous") }
    if(rows.size>(page+1)*8) SettingsButton(onClick={ page++ }) { Text("Next") }
    SettingsButton(onClick={
        val intent=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,aiJson.toJson(rows.map { it.copy(exchange=null) }))
        runCatching { ctx.startActivity(Intent.createChooser(intent,"Share sanitised log")) }
    }) { Text("Export filtered activity") }
    SettingsButton(onClick={ page=0; clear() }) { Text("Clear local activity · keep ledger") }
}
