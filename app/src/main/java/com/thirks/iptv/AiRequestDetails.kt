package com.thirks.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.gson.JsonObject

internal const val AI_THINKING="LOW"

// Device-only, bounded and separate from the financial journal.
internal data class AiExchange(
    val prompt:String, val thinking:String, val rates:AiRates, val hold:Long,
    val response:String?=null, val finish:String?=null, val tokens:Long?=null,
    val input:Long?=null, val output:Long?=null, val thoughts:Long?=null, val searches:Long?=null
) {
    fun received(reply:AiReply,model:AiModel):AiExchange {
        val u=reply.meter
        fun price(i:Int=0,o:Int=0,t:Int=0,q:Int=0)=AiMeter(i,o,t,q).cost(model,rates)
        return copy(response=safeAnswer(reply.result),finish=reply.finish,
            input=u?.let { price(i=it.input) },output=u?.let { price(o=it.output) },
            thoughts=u?.thinking?.let { price(t=it) },searches=u?.queries?.let { price(q=it) },
            tokens=u?.copy(queries=0)?.cost(model,rates))
    }
}

private val privateText=Regex("""(?i)@|://|www[.]|[a-z0-9]+[.][a-z0-9]+|\b(password|secret|bearer|token|credential|authorization|api[ _-]?key)\b|[a-z0-9_-]{24,}|\d{7,}|[\r\n]""")
internal fun safePrompt(prompt:String)=if(prompt.length in 1..1500 && !privateText.containsMatchIn(prompt))
    prompt else "[Prompt withheld for privacy]"

// Never retain the raw Gemini envelope, thought parts, HTML, redirects or arbitrary extra keys.
internal fun safeAnswer(data:JsonObject?):String {
    if(data==null) return "No readable structured response"
    val clean=JsonObject()
    for(name in listOf("missing","id","title","date","value","territory","segment","mode","source")) {
        val item=data[name]?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: continue
        val value=item.asString
        val permitted=when(name) {
            "missing" -> item.isBoolean
            "id" -> item.isNumber && value.matches(Regex("[1-9][0-9]{0,8}"))
            "source" -> publicAiUrl(value) && !privateText.containsMatchIn(value.substringAfter("://").substringAfter('/'))
            else -> item.isString && safeAiText(value) && !privateText.containsMatchIn(value)
        }
        if(permitted) clean.add(name,item)
    }
    return if(clean.size()==0) "Response withheld · unsupported or sensitive fields" else clean.toString()
}

@Composable private fun DetailLine(label:String,value:String) {
    Row(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(label,Modifier.weight(.32f),color=Theme.accent,style=MaterialTheme.typography.bodySmall)
        Text(value,Modifier.weight(.68f),style=MaterialTheme.typography.bodySmall)
    }
}
@Composable private fun CostLine(label:String,count:String,price:String) {
    Row(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(label,Modifier.weight(.36f),style=MaterialTheme.typography.bodySmall)
        Text(count,Modifier.weight(.24f),style=MaterialTheme.typography.bodySmall)
        Text(price,Modifier.weight(.40f),style=MaterialTheme.typography.bodySmall)
    }
}
@Composable internal fun RequestTable(row:AiActivity) {
    val d=row.exchange
    val u=row.usage
    Column(Modifier.fillMaxWidth().background(Color.White.copy(alpha=.055f)).padding(10.dp)) {
        Text("Request",color=Theme.accent)
        if(row.model==null) DetailLine("Generation","No generation request")
        else {
            DetailLine("Model",row.model.id)
            DetailLine("Thinking",d?.thinking ?: "Not recorded")
            DetailLine("Prompt",d?.prompt ?: "Not recorded in this version")
            d?.let { DetailLine("Initial hold",pounds(it.hold)) }
        }
        Text("Response",color=Theme.accent)
        DetailLine("Outcome",row.status)
        if(row.model!=null) {
            DetailLine("Returned JSON",d?.response ?: if(d==null) "Not recorded" else "No readable reply captured")
            d?.finish?.let { DetailLine("Finish reason",it) }
        }
        row.citation?.let { DetailLine("Source",it) }
        if(row.model!=null) {
            Text("Usage and estimated cost",color=Theme.accent)
            CostLine("Item","Count","GBP")
            CostLine("Input",u?.input?.toString() ?: "?",pounds(d?.input))
            CostLine("Output",u?.output?.toString() ?: "?",pounds(d?.output))
            CostLine("Thinking",u?.thinking?.toString() ?: "?",pounds(d?.thoughts))
            CostLine("All tokens",u?.thinking?.let { (u.input+u.output+it).toString() } ?: "?",pounds(d?.tokens))
            CostLine("Searches",u?.queries?.toString() ?: "?",pounds(d?.searches))
        }
        DetailLine("Total estimate",pounds(row.cost))
        d?.rates?.let {
            Text("GBP/USD ${it.fx} · tax ${it.tax}% · safety ×${it.safety}. Each search is priced as billable. Rows round independently. Check Google for actual charges.",style=MaterialTheme.typography.bodySmall)
        }
    }
}
