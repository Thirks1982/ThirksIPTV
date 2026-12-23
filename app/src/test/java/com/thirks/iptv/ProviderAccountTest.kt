package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class ProviderAccountTest {
    private val key=javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val login=Xtream("https://example.org","test ü","fixture密碼")
    private val plain=com.google.gson.Gson().toJson(login)
    private var disk:String?=plain
    private fun account()=ProviderAccount(disk,{ key }) { disk=it; true }

    @Test fun settingsExcludeLoginWithOrWithoutDatabase() {
        val state=State(xtream=login,active="saved")
        for(db in listOf(true,false)) {
            val json=Store.settingsJson(state,db)
            assertFalse(json.contains("xtream"))
            assertFalse(json.contains(login.pass))
            assertTrue(json.contains("saved"))
        }
        assertEquals(login,state.xtream)
    }

    @Test fun migratesPreferencesOrJsonOnceAndIgnoresStaleJsonAfterRemoval() {
        for(record in listOf(plain,null)) {
            disk=record
            val first=account()
            val loaded=first.load(if(record==null) login else null)
            assertEquals(login,loaded)
            first.save(loaded) { assertFalse(disk!!.contains(login.pass)) }
            val sealed=disk
            val restarted=account()
            assertEquals(login,restarted.load(null))
            restarted.save(login)
            assertEquals(sealed,disk)
            restarted.save(null)
            assertNull(account().load(login))
        }
    }

    @Test fun failedStateWriteOrPreferenceCommitRetainsOriginalAndCanRetry() {
        val account=account()
        assertThrows(IllegalStateException::class.java) { account.save(login) { error("disk") } }
        assertEquals(plain,disk)
        val failing=ProviderAccount(disk,{ key }) { disk=it; it==plain }
        assertThrows(IllegalStateException::class.java) { failing.save(login) { fail() } }
        assertEquals(plain,disk)
        account.save(login)
        assertEquals(login,account().load(null))
    }

    @Test fun keyLossCannotSilentlyReplaceEncryptedRecordWithLegacyLogin() {
        account().save(login)
        val unavailable=ProviderAccount(disk,{ error("unavailable") }) { fail(); false }
        assertThrows(IllegalStateException::class.java) { unavailable.load(Xtream()) }
    }
}
