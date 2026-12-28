package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class AiLedgerTest {
    private val book=AiBook().apply { record(AiReceipt("credit",1,0,credit=1000000)) }
    private fun reserve(now:Long=10,manual:Boolean=true,override:Boolean=false)=
        book.reserve("test","A",AiTask.BOXING,AiModel.SEARCH,now,manual,override)
    @Test fun expiryAndUnknownNeverReleaseFunds() {
        val hold=reserve()
        book.settle(hold,null,11)
        assertThrows(AiBlocked::class.java) { reserve(12) }
        assertThrows(AiBlocked::class.java) { reserve(hold.end+1) }
        assertEquals(1000000-hold.estimate,book.balance())
        book.settle(hold,null,hold.end,1400)
        assertEquals(1400L,book.spent(hold.end))
    }
    @Test fun oneOverridePreservesUncertainChargeAndCannotBypassActiveLease() {
        val first=reserve()
        assertFalse(assertThrows(AiBlocked::class.java) { reserve(11,override=true) }.canOverride)
        assertTrue(assertThrows(AiBlocked::class.java) { reserve(first.end) }.canOverride)
        assertThrows(AiBlocked::class.java) { reserve(first.end,manual=false,override=true) }
        val second=reserve(first.end,override=true)
        assertEquals(first.estimate+second.estimate,book.held())
        assertThrows(AiBlocked::class.java) { reserve(first.end+1,override=true) }
        book.settle(second,null,second.end,123)
        assertEquals(1000000-first.estimate-123,book.balance())
        assertTrue(assertThrows(AiBlocked::class.java) { reserve(second.end) }.canOverride)
        book.record(AiReceipt("spent",second.end,800000))
        assertFalse(assertThrows(AiBlocked::class.java) { reserve(second.end,override=true) }.canOverride)
    }

    @Test fun manualArtworkRetrySkipsOnlyNegativeEntries() {
        val miss=AiCached(1,100,null,null)
        assertSame(miss,miss.forLookup(false))
        assertNull(miss.forLookup(true))
        val found=miss.copy(source="https://www.ufc.com/event/card")
        assertSame(found,found.forLookup(true))
        book.put("test",miss,1)
        assertThrows(AiBlocked::class.java) { reserve() }
        val hold=book.reserve("test","A",AiTask.BOXING,AiModel.SEARCH,10,true,false,retryMiss=true)
        assertTrue(book.held()>0)
        assertThrows(AiBlocked::class.java) {
            book.reserve("test","B",AiTask.BOXING,AiModel.SEARCH,11,true,true,retryMiss=true)
        }
        assertEquals(hold,book.holds[hold.id])
    }

    @Test fun confirmationIsManualOnly() {
        book.record(AiReceipt("expense",5,499999))
        assertThrows(AiBlocked::class.java) { reserve() }
        assertThrows(AiBlocked::class.java) { reserve(manual=false,override=true) }
        assertNotNull(reserve(override=true))
    }
    @Test fun settlementIsIdempotentAcrossRestore() {
        val h=reserve()
        val copy=aiJson.fromJson(aiJson.toJson(book),AiBook::class.java)
        val usage=AiMeter(100,200,300,2)
        repeat(2) { copy.settle(h,usage,11) }
        assertEquals(2,copy.ledger.size)
        assertEquals(usage.cost(h.model,copy.rates),copy.spent(11))
        assertThrows(IllegalArgumentException::class.java) { copy.record(AiReceipt(h.id,11,0)) }
    }
    @Test fun cacheIncludesNegativeResults() {
        repeat(129) { book.put(it.toString(),AiCached(1,100,null,null),1) }
        assertNull(book.fresh("0",2))
        assertNotNull(book.fresh("1",99))
        assertNull(book.fresh("1",100))
    }
    @Test fun malformedOutputStillCounts() {
        val response="""{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"bad"}]},"groundingMetadata":{"webSearchQueries":["a","b"]}}],"usageMetadata":{"promptTokenCount":4,"candidatesTokenCount":5,"thoughtsTokenCount":6}}"""
        val parsed=AiRest.parse(response,AiModel.SEARCH)
        assertNull(parsed.result)
        assertEquals(AiMeter(4,5,6,2),parsed.meter)
        assertNull(AiRest.parse("{}",AiModel.SEARCH).meter)
        assertNull(AiMeter(1,2,null,null).cost(AiModel.SEARCH,AiRates()))
    }
    @Test fun simultaneousDevicesOnlyOneCanCommit() {
        val storage=object:AiStorage {
            var revision=1
            var state=book
            override fun read()=revision.toString() to aiJson.fromJson(aiJson.toJson(state),AiBook::class.java)
            override fun write(revision:String?,book:AiBook) {
                if(this.revision.toString()!=revision) throw SyncConflict()
                this.revision++
                state=book
            }
        }
        assertThrows(SyncConflict::class.java) {
            transactAi(storage,AiBook()) { a ->
                a.reserve("key","A",AiTask.UFC,AiModel.SEARCH,1,true,false)
                transactAi(storage,AiBook()) { b ->
                    b.reserve("key","B",AiTask.UFC,AiModel.SEARCH,1,true,false)
                }
            }
        }
        assertEquals("B",storage.state.holds.values.single().device)
        assertThrows(AiBlocked::class.java) {
            transactAi(storage,AiBook()) { it.reserve("other","C",AiTask.UFC,AiModel.SEARCH,2,true,false) }
        }
    }
    @Test fun setupFailuresAreActionableAndRedacted() {
        val offline=assertThrows(AiBlocked::class.java) { aiPass(false) { error("private") } }
        assertTrue(offline.reason.contains("Link Dropbox"))
        val missing=assertThrows(AiBlocked::class.java) { aiPass(true) { null } }
        assertTrue(missing.reason.contains("No saved passphrase"))
        val invalid=assertThrows(AiBlocked::class.java) { aiPass(true) { error("secret") } }
        assertFalse(invalid.reason.contains("secret"))
        assertEquals("locked",aiFailure(AiBlocked("locked"),"setup"))
        assertEquals("Dropbox · timed out",aiFailure(java.net.SocketTimeoutException("secret"),"Dropbox"))
        assertEquals("Free sources · failed",aiFailure(IllegalStateException("secret"),"Free sources"))
    }
    @Test fun budgetIsNotCreditAndOpeningCannotDoubleCount() {
        val empty=AiBook()
        val error=assertThrows(AiBlocked::class.java) {
            empty.reserve("fight","phone",AiTask.UFC,AiModel.SEARCH,1,true,false)
        }
        assertTrue(error.reason.contains("£0.000000 available"))
        assertTrue(error.reason.contains("£0.139643 required"))
        empty.openCredit("phone",2,4830000)
        assertThrows(AiBlocked::class.java) { empty.openCredit("tv",3,4830000) }
        assertEquals(4830000L,empty.balance())
        assertEquals(0L,empty.spent(3))
    }
    @Test fun includedSearchScenarioDoesNotLowerReservation() {
        val model=AiModel.SEARCH
        assertEquals("1.22p",aiPence(model.reservation(book.rates,searchCovered=true)))
        assertEquals("13.96p",aiPence(model.reservation(book.rates)))
        assertEquals(139643L,reserve().estimate)
        assertEquals(AiModel.LIGHT.reservation(book.rates),AiModel.LIGHT.reservation(book.rates,true))
    }
    @Test fun repeatedExactBalanceIsSafeAndPreservesSpend() {
        val b=AiBook()
        b.openCredit("first",1,4830000)
        b.record(AiReceipt("second",2,0,credit=4820000))
        repeat(2) { b.setCredit("adjust$it",3,9650000,4820000) }
        assertEquals(4820000L,b.balance())
        assertEquals(3,b.ledger.size)
        assertEquals(0L,b.spent(3))
        assertThrows(AiBlocked::class.java) { b.setCredit("stale",4,9650000,4000000) }
        b.reserve("fight","phone",AiTask.UFC,AiModel.SEARCH,5,true,false)
        assertThrows(AiBlocked::class.java) { b.setCredit("held",6,b.balance(),4820000) }
    }
}
