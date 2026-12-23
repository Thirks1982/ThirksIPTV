package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class ProviderBackupTest {
    @Test fun existingProviderRowSurvivesManualAndSyncArchivesAcrossKeys() {
        val generator=javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }
        val origin=generator.generateKey()
        val destination=generator.generateKey()
        val pass="portable test 密碼"
        val fields=listOf("https://example.org","ü +","密/%","")
        val row=Entry(Part.ACCOUNT,"provider","login",fields)
        val id="a".repeat(64)
        fun transfer(archive:Archive)=Backup.open(Backup.seal(archive,pass),pass)
        val manual=transfer(Archive(listOf(row))).select(setOf(Part.ACCOUNT)).single()
        val synced=decodeSync(transfer(encodeSync(mapOf(id to SyncItem(Part.ACCOUNT,"1",row))))).getValue(id).row!!
        for(restored in listOf(manual,synced)) {
            assertEquals(fields,restored.values)
            val v=restored.values
            val login=Xtream(v[0],v[1],v[2])
            val gson=com.google.gson.Gson()
            val bytes=PassphraseCipher.seal(destination,gson.toJson(login))
            assertEquals(login,gson.fromJson(PassphraseCipher.open(destination,bytes),Xtream::class.java))
            assertTrue(runCatching { PassphraseCipher.open(origin,bytes) }.isFailure)
        }
    }
}
