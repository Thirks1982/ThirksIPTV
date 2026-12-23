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
