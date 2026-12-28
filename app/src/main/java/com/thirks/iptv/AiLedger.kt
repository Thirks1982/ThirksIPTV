package com.thirks.iptv

import java.time.*
import java.util.UUID
import kotlin.math.ceil

internal const val AI_PATH="/thirks-ai-v1.tip"
internal const val AI_LIMIT=500000L // integer millionths of a pound
internal const val AI_WARNING=400000L
internal const val AUTOMATIC_PAID_ACCEPTED=false

internal enum class AiTask(val label:String,val artwork:Boolean=false) {
    BOXING("Boxing artwork",true), UFC("UFC artwork",true), MOVIE("Movie artwork",true),
    TV("TV artwork",true), CHANNEL("Event broadcasters"), VENUE("Sports metadata · venue")
}
internal enum class AiModel(val id:String,val input:Double,val output:Double) {
    SEARCH("gemini-3.7-flash",0.75,3.75), LIGHT("gemini-3.5-flash-lite",0.30,2.50)
}
internal data class AiMeter(val input:Int,val output:Int,val thinking:Int?,val queries:Int?) {
    fun cost(model:AiModel,rates:AiRates):Long? {
        if(thinking==null || queries==null) return null
        require(listOf(input,output,thinking,queries).all { it in 0..1000000 })
        require(rates.fx in 0.1..5.0 && rates.tax in 0.0..100.0 && rates.safety in 1.0..5.0)
        return ceil((input*model.input+(output+thinking)*model.output+queries*14000.0)*
            rates.fx*(1+rates.tax/100)*rates.safety).toLong()
    }
}
internal fun AiModel.reservation(rates:AiRates,searchCovered:Boolean=false)=requireNotNull(
    AiMeter(4096,2048,0,if(this==AiModel.SEARCH && !searchCovered) 8 else 0).cost(this,rates)
)
internal fun aiPence(micros:Long)=String.format(java.util.Locale.UK,"%.2fp",micros/10000.0)
internal fun AiModel.holdDescription(rates:AiRates):String {
    val hold=reservation(rates)
    val tokens=reservation(rates,searchCovered=true)
    return if(this==AiModel.SEARCH)
        "Budget hold · ${aiPence(hold)} assuming 8 paid searches. Tokens alone · ${aiPence(tokens)} if Google covers all searches. Both include configured tax and safety margin. Search allowance unknown."
    else "Budget hold · ${aiPence(hold)} including configured tax and safety margin."
}
internal data class AiRates(val fx:Double=0.79,val tax:Double=20.0,val safety:Double=1.2)
internal data class AiSlot(val days:String="",val hour:Int=3) {
    fun next(after:Long):Long? {
        val start=Instant.ofEpochMilli(after).atZone(ZoneId.systemDefault())
        return (0L..7L).map { start.toLocalDate().plusDays(it).atTime(hour,0).atZone(start.zone) }
            .firstOrNull { it.isAfter(start) && it.dayOfWeek.value.toString() in days }?.toInstant()?.toEpochMilli()
    }
}
internal fun AiCached?.forLookup(retryMiss:Boolean) = this?.takeUnless { retryMiss && it.value==null && it.source==null }

internal data class AiCached(val time:Long,val expires:Long,val value:String?,val source:String?)
internal data class AiHold(val id:String,val key:String,val device:String,val task:AiTask,
    val model:AiModel,val start:Long,val estimate:Long,val manual:Boolean) {
    val end get()=start+180000
}
internal data class AiReceipt(val id:String,val time:Long,val cost:Long,val meter:AiMeter?=null,
    val credit:Long=0,val task:AiTask?=null,val device:String="")
internal class AiBlocked(val reason:String,val canOverride:Boolean=false):Exception()
internal fun monthAi(now:Long)=YearMonth.from(Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC))

internal class AiBook {
    val ledger=linkedMapOf<String,AiReceipt>()
    val holds=linkedMapOf<String,AiHold>()
    val cache=linkedMapOf<String,AiCached>()
    val slots=linkedMapOf<AiTask,AiSlot>()
    var rates=AiRates()
    fun spent(now:Long)=ledger.values.filter { monthAi(it.time)==monthAi(now) }.sumOf { it.cost }
    fun held()=holds.values.sumOf { it.estimate }
    fun balance()=ledger.values.sumOf { it.credit-it.cost }-held()
    fun setCredit(id:String,now:Long,expected:Long,target:Long) {
        if(holds.isNotEmpty()) throw AiBlocked("Reconcile pending reservations before setting credit")
        if(target<0) throw AiBlocked("Enter the current non-negative Google balance")
        if(balance()==target) return
        if(balance()!=expected) throw AiBlocked("Credit changed on another device · sync before setting the balance")
        record(AiReceipt(id,now,0,credit=target-expected))
    }
    fun openCredit(id:String,now:Long,amount:Long) {
        if(holds.isNotEmpty() || ledger.isNotEmpty())
            throw AiBlocked("Ledger already in use · sync again before adjusting credit")
        if(amount<=0) throw AiBlocked("Enter the positive balance shown by Google in GBP")
        record(AiReceipt(id,now,0,credit=amount))
    }
    fun record(event:AiReceipt) {
        val old=ledger[event.id]
        require(old==null || old==event)
        if(old==null) ledger[event.id]=event
    }
    fun put(key:String,result:AiCached,now:Long) {
        require(result.expires>now && result.time<=now && result.expires-result.time<=30*DAY_MS)
        cache.entries.removeAll { it.value.expires<=now }
        cache.remove(key)
        cache[key]=result
        while(cache.size>128) cache.remove(cache.keys.first())
    }
    fun fresh(key:String,now:Long)=cache[key]?.takeIf { now in it.time until it.expires }
    fun reserve(key:String,device:String,task:AiTask,model:AiModel,now:Long,manual:Boolean,override:Boolean,retryMiss:Boolean=false):AiHold {
        if(!manual && !AUTOMATIC_PAID_ACCEPTED) throw AiBlocked("Automatic paid requests locked")
        if(fresh(key,now).forLookup(manual && task.combatArt && retryMiss)!=null) throw AiBlocked("Shared result available")
        // Expiry ends ownership, never the financial hold. Even a timed-out POST may have run.
        if(holds.values.any { it.end>now }) throw AiBlocked("Another request is still reserved · wait for the three-minute lease to expire")
        val amount=model.reservation(rates)
        if(balance()<amount) throw AiBlocked("Insufficient estimated credit · "+pounds(balance())+" available · "+pounds(amount)+" required for the hold. Check Google AI → Budget adjustments.")
        val overLimit=spent(now)+held()+amount>AI_LIMIT
        if(!(manual && override) && (holds.isNotEmpty() || overLimit)) {
            val warning=buildList {
                if(holds.isNotEmpty()) add("Earlier charges unknown · ${pounds(held())} stays reserved. Another lookup may charge again.")
                if(overLimit) add("Including reservations this would exceed £0.50 this month.")
                add("Confirm only to allow one additional paid request, including any monthly overrun.")
            }
            throw AiBlocked(warning.joinToString(" "),canOverride=manual)
        }
        val hold=AiHold(UUID.randomUUID().toString(),key,device,task,model,now,amount,manual)
        holds[hold.id]=hold
        return hold
    }
    fun settle(hold:AiHold,meter:AiMeter?,now:Long,correction:Long?=null) {
        if(ledger.containsKey(hold.id)) return
        require(holds[hold.id]==hold)
        if(correction!=null) require(now>=hold.end && correction>=0)
        val amount=correction ?: meter?.cost(hold.model,rates) ?: return
        record(AiReceipt(hold.id,hold.start,amount,meter,task=hold.task,device=hold.device))
        holds.remove(hold.id)
    }
}
