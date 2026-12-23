package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class BackupTest {
    private val password="test only example"
    private val archive=Archive(listOf(Entry(Part.FAV,"favourites","names",listOf("one")),
        Entry(Part.VPN,"wg","dummy",listOf("dummy"))))
    private val bytes by lazy { Backup.seal(archive,password) }

    @Test fun wireGuardCrossDeviceReencryptsPersistedProfiles() {
        val generator=javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }
        val source=generator.generateKey()
        val destination=generator.generateKey()
        val configs=listOf("synthetic configuration one","synthetic configuration two")
        val entries=configs.mapIndexed { index, config ->
            val id=java.util.UUID.randomUUID().toString()
            val sealed=ProfileCipher.seal(source,id,"Location "+index,config.toByteArray())
            ProfileCipher.open(source,id,sealed) { name, bytes ->
                Entry(Part.VPN,"wg",id,listOf(name,java.util.Base64.getEncoder().encodeToString(bytes)))
            }
        }
        val uploaded=Backup.seal(Archive(entries),password)
        val restored=Backup.open(uploaded,password).select(setOf(Part.VPN))
        assertEquals(configs.size,restored.size)
        val directory=java.nio.file.Files.createTempDirectory("wg-test").toFile()
        try {
            restored.forEachIndexed { index, row ->
                val localId=java.util.UUID.randomUUID().toString()
                val bytes=java.util.Base64.getDecoder().decode(row.values.last())
                val file=java.io.File(directory,"wg-$localId")
                file.writeBytes(ProfileCipher.seal(destination,localId,row.values.first(),bytes))
                assertTrue(runCatching { ProfileCipher.open(source,localId,file.readBytes()) { _,_-> } }.isFailure)
                ProfileCipher.open(destination,localId,file.readBytes()) { name, data ->
                    assertEquals("Location "+index,name)
                    assertEquals(configs[index],String(data,Charsets.UTF_8))
                }
            }
            val visible=listProfiles(directory) { id ->
                ProfileCipher.open(destination,id,java.io.File(directory,"wg-$id").readBytes()) { name,_ -> name }
            }
            assertEquals(listOf("Location 0","Location 1"),visible.map { it.label })
            assertTrue(visible.none { item -> entries.any { it.key==item.id } })
        } finally { directory.deleteRecursively() }
    }

    @Test fun devicePassphraseRequiresOriginalKeyAndIntactCiphertext() {
        val generator=javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }
        val key=generator.generateKey()
        val value=password+" 🔐 "
        val encrypted=PassphraseCipher.seal(key,value)
        assertEquals(value,PassphraseCipher.open(key,encrypted))
        assertFalse(encrypted.contentEquals(PassphraseCipher.seal(key,value)))
        assertTrue(runCatching { PassphraseCipher.open(generator.generateKey(),encrypted) }.isFailure)
        encrypted[0]=encrypted[0].inc()
        assertTrue(runCatching { PassphraseCipher.open(key,encrypted) }.isFailure)
    }

    @Test fun revokedAccessStopsBeforeCleanupOrUpload() {
        val remote=object:BackupStorage {
            override fun inventory()=list(10)
            override fun download(file:Snapshot):ByteArray=throw SecurityException()
            override fun upload(bytes:ByteArray):Snapshot=error("unexpected upload")
            override fun delete(file:Snapshot)=error("unexpected deletion")
        }
        assertTrue(runCatching { remote.publish(bytes,password) }.exceptionOrNull() is SecurityException)
    }

    @Test fun embeddedSessionCredentials() {
        assertTrue(sessionBearing("https://example.invalid/?access_token=example"))
        assertTrue(sessionBearing("https://example.invalid/%3Frefresh_token%3Dexample"))
        assertTrue(sessionBearing("""{"url":"https://example.invalid/?token\u003dexample"}"""))
        assertFalse(sessionBearing("https://example.invalid/manifest.json"))
    }
    @Test fun nativeAndLegacyKeysMatch() {
        val salt=ByteArray(16) { (it*17).toByte() }
        for(value in listOf(password,"päss 密碼 🔐","e\u0301+%")) {
            assertArrayEquals(Backup.derive(value,salt,1024,25),Backup.derive(value,salt,1024,26))
        }
    }

    @Test fun knownPbkdfVector() {
        val hex=Backup.derive("password","salt".toByteArray(),2).joinToString("") { "%02x".format(it) }
        assertEquals("ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43",hex)
    }
    @Test fun roundTripAndRandomSalt() {
        assertFalse(bytes.contentEquals(Backup.seal(archive,password)))
        assertEquals("one",Backup.open(bytes,password).entries.first().values.single())
    }
    @Test fun manualBackupOffersEverySyncCategory() {
        assertEquals(Part.values().toSet(),Part.manual)
    }
    @Test fun selectiveAndVpnDefault() {
        assertEquals(setOf(Part.VPN),archive.defaultSelection())
        assertTrue(Archive(archive.select(setOf(Part.FAV))).defaultSelection().isEmpty())
        assertEquals(Part.FAV,archive.select(setOf(Part.FAV)).single().part)
        assertEquals(Part.VPN,archive.select(setOf(Part.VPN)).single().part)
        assertTrue(runCatching { archive.select(setOf(Part.UI)) }.isFailure)
    }
    @Test fun summaryShowsMissingAndDuplicateProfiles() {
        val summary=categorySummary(setOf(Part.VPN,Part.WATCH),mapOf(Part.WATCH to 2),mapOf(Part.VPN to 1),"already present")
        assertTrue(summary.contains("Watchlist: 2 item(s)"))
        assertTrue(summary.contains("Share WireGuard profiles: 0 item(s), 1 skipped (already present)"))
    }

    @Test fun wrongPassword() { assertTrue(runCatching { Backup.open(bytes,"wrong") }.isFailure) }
    @Test fun damagedAndTruncated() {
        val copy=bytes.clone()
        copy[40]=copy[40].inc()
        assertTrue(runCatching { Backup.open(copy,password) }.isFailure)
        assertTrue(runCatching { Backup.open(bytes.dropLast(7).toByteArray(),password) }.isFailure)
    }
    private fun list(n:Int,size:Long=100L)=Inventory((1..n).map { Snapshot("$it","rev",size,"") },0,100000000,n*size)
    @Test fun retention() {
        assertEquals("10",list(10).cleanup(100).single().path)
        assertEquals(listOf("5","4"),list(5,10000000).cleanup(11000000).map { it.path })
        assertTrue(runCatching { list(1,49000000).cleanup(2000000) }.isFailure)
    }
    @Test fun allowance() {
        fun quota(n:Long)=Inventory(emptyList(),n,100,0)
        assertTrue(quota(79).warning.isEmpty())
        assertTrue(quota(80).warning.contains("warning"))
        assertTrue(quota(90).warning.contains("Cleanup"))
        assertTrue(quota(95).warning.contains("paused"))
        assertTrue(runCatching { quota(100).cleanup(1) }.isFailure)
    }
    @Test fun interruptedUploadKeepsGoodCopy() {
        val deleted=mutableListOf<String>()
        val remote=object:BackupStorage {
            override fun inventory()=list(10)
            override fun download(file:Snapshot)=bytes
            override fun upload(bytes:ByteArray):Snapshot=throw java.io.IOException()
            override fun delete(file:Snapshot) { deleted.add(file.path) }
        }
        assertTrue(runCatching { remote.publish(bytes,password) }.exceptionOrNull() is java.io.IOException)
        assertEquals(listOf("10"),deleted)
    }
    @Test fun rollbackInReverseOrder() {
        val values=mutableListOf<Int>()
        assertTrue(runCatching {
            rollbackOnFailure {
                add { values.add(1) }
                add { values.add(2) }
                error("interrupted")
            }
        }.isFailure)
        assertEquals(listOf(2,1),values)
    }
}
