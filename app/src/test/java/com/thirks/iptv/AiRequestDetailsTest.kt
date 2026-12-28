package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class AiRequestDetailsTest {
    private val model=AiModel.SEARCH
    private val rates=AiRates()
    private val request=AiExchange("Find UFC artwork",AI_THINKING,rates,model.reservation(rates))

    @Test fun missingSearchUsageKeepsTokenPriceAndResponse() {
        val data=JsonParser.parseString("""{"missing":true}""").asJsonObject
        val reply=AiReply(AiMeter(78,5,0,null),data,emptyList(),null,"STOP")
        assertTrue(reply.reportedMissing())
        assertFalse(reply.copy(finish="MAX_TOKENS").reportedMissing())
        assertFalse(reply.copy(result=null).reportedMissing())
        val details=request.received(reply,model)
        assertEquals(88L,details.tokens)
        assertEquals(0L,details.thoughts)
        assertNull(details.searches)
        assertNull(reply.meter!!.cost(model,rates))
        assertEquals("""{"missing":true}""",details.response)
        val saved=aiJson.fromJson(aiJson.toJson(details),AiExchange::class.java)
        assertEquals(details,saved)
        assertEquals(0L,request.received(reply.copy(meter=AiMeter(78,5,0,0)),model).searches)
    }
    @Test fun privateFieldsDoNotPersist() {
        val data=JsonParser.parseString("""{"title":"UFC Fight Night","source":"https://private.example/token","debug":"secret","value":"192.0.2.1","thought":"private"}""").asJsonObject
        assertEquals("""{"title":"UFC Fight Night"}""",safeAnswer(data))
        assertFalse(safePrompt("Find https://private.example/key").contains("example"))
        assertEquals(request.prompt,safePrompt(request.prompt))
    }
    @Test fun oldActivityDoesNotInventDetails() {
        val row=aiJson.fromJson("""{"time":1,"task":"UFC","status":"Unknown usage","model":"SEARCH"}""",AiActivity::class.java)
        assertNull(row.exchange)
        assertNull(row.cost)
    }
}
