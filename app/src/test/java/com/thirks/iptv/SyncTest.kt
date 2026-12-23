package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class SyncTest {
    private val id="a".repeat(64)
    private val enabled=Part.values().toSet()
    private fun item(value:String?,version:String="1",event:Long=0):SyncItem {
        val part=if(event==0L) Part.UI else Part.PROGRESS
        return SyncItem(part,version,value?.let { Entry(part,"theme","mode",listOf(it)) },event)
    }
    private val original=item("old")
    private val seen=mapOf(id to Seen("1",original.row!!.fingerprint()))
    private fun merge(here:SyncItem?,there:SyncItem)=reconcile(
        if(here==null) emptyMap() else mapOf(id to here),mapOf(id to there),seen,enabled).getValue(id)

    @Test fun revisionShortcutRequiresConfirmedUnchangedScopeAndRows() {
        val rows=mapOf(id to original)
        val fingerprint=stateFingerprint(rows,enabled)
        val base=SyncBase("rev",seen,confirmedState=fingerprint)
        assertTrue(base.matches(rows,enabled))
        assertFalse(base.matches(emptyMap(),enabled))
        assertFalse(base.matches(mapOf(id to item("edited")),enabled))
        assertFalse(base.matches(rows,enabled-Part.VPN))
        assertFalse(SyncBase("rev",seen).matches(rows,enabled))
        assertFalse(SyncBase("rev",seen,seen,fingerprint).matches(rows,enabled))
        assertTrue(base.matches(rows+("gone" to item(null)),enabled))
    }

    @Test fun legacyJournalMustReconcileBeforeMetadataOnlyChecks() {
        val gson=com.google.gson.Gson()
        val legacy=gson.fromJson("""{"revision":"rev","seen":{},"attempted":{}}""",SyncBase::class.java)
        assertFalse(legacy.matches(emptyMap(),enabled))
        val rows=mapOf(id to original)
        val current=SyncBase("rev",seen,confirmedState=stateFingerprint(rows,enabled),saveId="save")
        val decoded=gson.fromJson(gson.toJson(current),SyncBase::class.java)
        assertEquals("save",decoded.saveId)
        assertTrue(decoded.matches(rows,enabled))
    }

    @Test fun threeDevicesConvergeOnReplayAfterOfflineCompletion() {
        val initial=mapOf(id to item("80","old",100))
        val prior=mapOf(id to Seen("old",initial.getValue(id).row!!.fingerprint()))
        val replay=mapOf(id to item("5","local",300))
        val finished=reconcile(emptyMap(),initial,prior,enabled,mapOf(id to 200L))
        assertNull(finished.getValue(id).row)
        assertEquals(200L,finished.getValue(id).event)
        val stale=reconcile(initial,finished,prior,enabled)
        assertSame(finished[id],stale[id])
        val latest=reconcile(replay,stale,prior,enabled)
        assertEquals("5",latest.getValue(id).row!!.values.single())
        val uploadedFirst=reconcile(replay,initial,prior,enabled)
        assertSame(uploadedFirst[id],reconcile(emptyMap(),uploadedFirst,prior,enabled,mapOf(id to 200L))[id])
        assertNull(reconcile(emptyMap(),uploadedFirst,prior,enabled,mapOf(id to 400L)).getValue(id).row)
        assertSame(finished[id],reconcile(emptyMap(),finished,prior,enabled,mapOf(id to 200L))[id])
    }

    @Test fun futureClockCannotOverwriteValidPlayback() {
        val remote=mapOf(id to item("80","remote",200))
        val skewed=mapOf(id to item("1","fast",800000))
        assertSame(remote[id],reconcile(skewed,remote,emptyMap(),enabled,now=500L)[id])
        assertSame(remote[id],reconcile(emptyMap(),remote,seen,enabled,mapOf(id to 800000L),500L)[id])
    }

    @Test fun rollingWindowsDoNotPublishDeletesOrRemoveWatchlist() {
        val all=(1..40).associate { "progress$it" to item("$it","v$it",it.toLong()) } +
            (1..40).associate { "recent$it" to SyncItem(Part.HISTORY,"r$it",Entry(Part.HISTORY,"library","recent",listOf("$it")),it.toLong()) } +
            mapOf(id to original)
        val local=displayWindow(all)
        assertEquals(51,local.size)
        assertTrue("recent40" in local && "progress11" in local && id in local)
        assertFalse("recent20" in local || "progress10" in local)
        val previous=all.mapValues { Seen(it.value.version,it.value.row!!.fingerprint()) }
        assertEquals(all,reconcile(local,all,previous,enabled))
    }

    @Test fun recentRewatchWinsWithoutChangingWatchedMovieMarks() {
        fun recent(ts:Long)=SyncItem(Part.HISTORY,"v$ts",Entry(Part.HISTORY,"library","recent",listOf("$ts")),ts)
        val older=mapOf(id to recent(100))
        val newer=mapOf(id to recent(200))
        assertEquals(200L,reconcile(newer,older,emptyMap(),enabled).getValue(id).event)
        assertSame(newer[id],reconcile(older,newer,emptyMap(),enabled)[id])
        assertEquals(older,reconcile(newer,older,emptyMap(),enabled-Part.HISTORY))
    }

    @Test fun timedResetSurvivesV1AndLostReply() {
        val cloud=reconcile(emptyMap(),emptyMap(),emptyMap(),enabled,mapOf(id to 200L))
        val decoded=decodeSync(encodeSync(cloud))
        val tombstone=decoded.getValue(id)
        val attempted=SyncBase("",emptyMap(),mapOf(id to Seen(tombstone.version,null)))
        val replay=reconcile(emptyMap(),decoded,attempted.confirmed(decoded),enabled,mapOf(id to 200L))
        assertSame(tombstone,replay[id])
        assertNull(tombstone.row)
        assertEquals(200L,tombstone.event)
    }

    @Test fun recentRoundTripOrdersLegacyLastAndUsesNewestDuplicate() {
        val converter=SyncRows { false }
        val input="""[{"name":"old","streamId":"a"},{"name":"B","streamId":"b","recentAt":100},{"name":"A","streamId":"a","recentAt":200},{"name":"legacy","streamId":"c"}]"""
        val split=converter.split(listOf(Entry(Part.HISTORY,"library","recent",listOf(input))))
        assertEquals(3,split.size)
        val published=reconcile(split,emptyMap(),emptyMap(),enabled)
        val restored=converter.join(decodeSync(encodeSync(published))).single()
        val records=com.google.gson.JsonParser.parseString(restored.values.single()).asJsonArray
        assertEquals(listOf("A","B","legacy"),records.map { it.asJsonObject["name"].asString })
        assertEquals(200L,converter.split(listOf(restored)).values.first().event)
    }

    @Test fun equalTimeCompletionWinsInBothOrders() {
        val live=mapOf(id to item("40","local",200))
        val done=reconcile(emptyMap(),live,emptyMap(),enabled,mapOf(id to 200L))
        assertNull(done.getValue(id).row)
        assertSame(done[id],reconcile(live,done,emptyMap(),enabled)[id])
    }

    @Test fun ciphertextReuseNeedsExactRevisionAndConfirmedWrite() {
        val bytes=ByteArray(64) { it.toByte() }
        val file=Snapshot("sync","rev",64,"")
        val hash=ciphertextHash(bytes)
        assertTrue(SyncBase("rev",seen,cipherHash=hash).canReuse(file))
        assertFalse(SyncBase("other",seen,cipherHash=hash).canReuse(file))
        assertFalse(SyncBase("rev",seen,seen,cipherHash=hash).canReuse(file))
        assertFalse(SyncBase("rev",seen).canReuse(file))
        bytes[0]=1
        assertNotEquals(hash,ciphertextHash(bytes))
    }

    @Test fun independentEditsSurvive() {
        val second="b".repeat(64)
        val result=reconcile(mapOf(id to item("offline")),mapOf(id to original,second to item("remote")),seen,enabled)
        assertEquals("offline",result[id]!!.row!!.values.single())
        assertEquals("remote",result[second]!!.row!!.values.single())
        assertNotEquals("1",result[id]!!.version)
    }
    @Test fun staleEditsAndStaleDeletesCannotOverwriteNewRevision() {
        val newer=item("new","2")
        assertSame(newer,merge(item("offline"),newer))
        assertSame(newer,merge(null,newer))
    }
    @Test fun deletionSurvivesStaleClientAndAllowsDeliberateRecreation() {
        val deleted=merge(null,original)
        assertNull(deleted.row)
        assertSame(deleted,merge(original,deleted))
        val recreated=reconcile(mapOf(id to original),mapOf(id to deleted),
            mapOf(id to Seen(deleted.version,null)),enabled)
        assertNotNull(recreated[id]!!.row)
    }
    @Test fun newerRewindWinsAndResetIsNotResurrected() {
        assertEquals("10",merge(item("10","local",200),item("90","remote",100)).row!!.values.single())
        val reset=SyncItem(Part.PROGRESS,"2",null)
        assertSame(reset,merge(item("90","local",100),reset))
    }
    @Test fun optedOutRowsAreUntouched() {
        val result=reconcile(emptyMap(),mapOf(id to original),seen,enabled-Part.UI)
        assertSame(original,result[id])
    }
    @Test fun encryptedJournalRoundTripAndReplay() {
        val deleted=merge(null,original)
        val pass="temporary test fixture"
        val remote=mapOf(id to deleted,"b".repeat(64) to original)
        val bytes=Backup.seal(encodeSync(remote),pass)
        val decoded=decodeSync(Backup.open(bytes,pass))
        assertNull(decoded[id]!!.row)
        assertEquals(deleted.version,decoded[id]!!.version)
        assertEquals(decoded,reconcile(emptyMap(),decoded,emptyMap(),enabled))
        assertTrue(runCatching { decodeSync(Archive(listOf(original.row!!))) }.isFailure)
    }
    @Test fun lostResponseDoesNotDiscardLaterOfflineEdit() {
        val uploaded=merge(item("first edit"),original)
        val journal=SyncBase("rev",seen,mapOf(id to Seen(uploaded.version,uploaded.row!!.fingerprint())))
        val remote=mapOf(id to uploaded)
        val latest=mapOf(id to item("second edit"))
        val retry=reconcile(latest,remote,journal.confirmed(remote),enabled)
        assertEquals("second edit",retry[id]!!.row!!.values.single())
        val competing=mapOf(id to item("other device","different"))
        assertEquals(competing,reconcile(latest,competing,journal.confirmed(competing),enabled))
    }
    @Test fun firstContactMergesMissingItemsWithoutDeletingRemote() {
        val existing=mapOf(id to original)
        val result=reconcile(mapOf("other" to item("new")),existing,emptyMap(),enabled)
        assertSame(original,result[id])
        assertEquals(2,result.size)
        assertEquals(existing,reconcile(mapOf(id to item("local default")),existing,emptyMap(),enabled))
    }
    @Test fun interruptedWriteAlreadyCommittedIsIdempotent() {
        val uploaded=merge(item("offline"),original)
        assertSame(uploaded,merge(item("offline"),uploaded))
    }
}
