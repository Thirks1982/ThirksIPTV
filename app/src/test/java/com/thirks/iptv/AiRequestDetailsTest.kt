package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class AiRequestDetailsTest {
    @Test fun sessionViewKeepsPublicLinksAndDropsSecrets() {
        SessionReplies.clear()
        val body="""{"source":"https://example.org/poster/123456789","key":"exampleKey","url":"https://example.org/a?token=private"}"""
        SessionReplies.keep("a",body,"exampleKey")
        val value=SessionReplies.read("a")!!
        assertTrue(value.contains("https://example.org/poster/123456789"))
        assertFalse(value.contains("exampleKey"))
        assertFalse(value.contains("private"))
        assertFalse(aiJson.toJson(request.copy(sessionId="a")).contains("example.org"))
        repeat(4) { SessionReplies.keep(it.toString(),body,"exampleKey") }
        assertNull(SessionReplies.read("a"))
        SessionReplies.clear()
        assertNull(SessionReplies.read("3"))
    }
    @Test fun fullEnvelopeSanitisesNestedAnswerAndThoughts() {
        val body="""{"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"text":"private reasoning"},{"text":"{\"title\":\"UFC Dallas\",\"extra\":\"poster\",\"source\":\"https://private.example/key\"}","thoughtSignature":"sensitive"}]},"groundingMetadata":{"webSearchQueries":["UFC Dallas"],"searchEntryPoint":{"renderedContent":"private markup"}}}],"usageMetadata":{"promptTokenCount":124,"candidatesTokenCount":67,"totalTokenCount":191}}"""
        val saved=request.received(AiRest.parse(body,model),model).json!!
        val root=JsonParser.parseString(saved).asJsonObject
        assertEquals(124,root.getAsJsonObject("usageMetadata").get("promptTokenCount").asInt)
        assertTrue(saved.contains("poster"))
        assertTrue(saved.contains("webSearchQueries"))
        assertFalse(saved.contains("private"))
        assertFalse(saved.contains("sensitive"))
    }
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
    @Test fun unknownBillingDoesNotHideEvidenceFailure() {
        val data=JsonParser.parseString("""{"title":"UFC Rodriguez vs Garcia","date":"2027-01-16"}""").asJsonObject
        val reply=AiReply(AiMeter(124,67,0,null),data,emptyList(),null,"STOP")
        val details=request.received(reply,model)
        assertEquals(392L,details.tokens)
        assertTrue(details.evidence!!.contains("No source"))
        assertTrue(lookupOutcome(reply,null,null).contains("No source"))
        data.addProperty("source","https://private.example/token")
        val filtered=request.received(reply,model)
        assertTrue(filtered.evidence!!.contains("withheld"))
        assertFalse(filtered.response!!.contains("private"))
        assertTrue(lookupOutcome(reply,null,null).contains("No Google citation"))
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
