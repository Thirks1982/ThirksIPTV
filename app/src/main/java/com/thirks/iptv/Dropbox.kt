package com.thirks.iptv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.File
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KEY="z2xp284jngs9avh"
private const val SYNC_PATH="/thirks-sync-v1.tip"
private const val API="https://api.dropboxapi.com/"
private const val CONTENT="https://content.dropboxapi.com/2/files/"
private val json=Gson()
private fun encode(bytes:ByteArray)=Base64.encodeToString(bytes,Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
private fun parse(bytes:ByteArray)=json.fromJson(String(bytes,Charsets.UTF_8),JsonObject::class.java)

internal class Consent {
    val verifier=encode(ByteArray(48).also(SecureRandom()::nextBytes))
    private val challenge=encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    // Dropbox displays the single-use code when redirect_uri is omitted.
    val url="https://www.dropbox.com/oauth2/authorize?client_id=$KEY&response_type=code&token_access_type=offline"+
        "&code_challenge_method=S256&code_challenge=$challenge"+
        "&scope=account_info.read%20files.metadata.read%20files.content.read%20files.content.write"
}

internal class SyncConflict:Exception()
internal class CloudFailure(val safe:String):Exception()

internal fun deviceKey(alias:String,create:Boolean):SecretKey {
    val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(alias,null) as? SecretKey)?.let { return it }
    require(create)
    val spec=KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256).build()
    return KeyGenerator.getInstance("AES","AndroidKeyStore").apply { init(spec) }.generateKey()
}

internal class DevicePassphrase(ctx:Context) {
    private val alias="thirks.backup.passphrase.v1"
    private val file=AtomicFile(File(ctx.noBackupFilesDir,alias))

    // Each save uses a fresh GCM IV. Bind clean checks to that save so
    // unlocking an older backup forces validation with the new passphrase.
    var saveId:String?=null
        private set

    fun read():String? {
        val encrypted=try { file.readFully() } catch(e:java.io.FileNotFoundException) {
            if(file.baseFile.exists()) throw e
            return null
        }
        return PassphraseCipher.open(deviceKey(alias,false),encrypted).also { saveId=encode(encrypted.copyOf(12)) }
    }

    fun save(value:String) {
        val encrypted=PassphraseCipher.seal(deviceKey(alias,true),value)
        val output=file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch(e:Exception) {
            file.failWrite(output)
            throw e
        }
        check(read()==value)
    }

    fun forget() {
        file.delete()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        check(read()==null)
    }
}

private const val REJECTED="Dropbox rejected the request. Check permissions or reconnect."

// A null response represents HTTP 401 only. Compare token generations by identity
// so a late rejection cannot invalidate another request's replacement token.
internal class DropboxAccess(private val refresh:()->String) {
    private class Token(val value:String)
    private var current:Token?=null

    @Synchronized fun reset(value:String?) { current=value?.let(::Token) }

    private fun renew():Token {
        current=null
        return try {
            Token(refresh().also { check(it.isNotBlank()) }).also { current=it }
        } catch(e:CloudFailure) { throw e }
        catch(e:Exception) { throw CloudFailure(REJECTED) }
    }

    fun execute(send:(String)->ByteArray?):ByteArray {
        val first=synchronized(this) { current ?: renew() }
        send(first.value)?.let { return it }
        val retry=synchronized(this) {
            if(current===first) renew() else current ?: throw CloudFailure(REJECTED)
        }
        send(retry.value)?.let { return it }
        synchronized(this) { if(current===retry) current=null }
        throw CloudFailure(REJECTED)
    }
}

internal class Dropbox(ctx:Context):BackupStorage {
    private var requests=0
    private var downloaded=0L
    private var uploaded=0L
    fun traffic()="Dropbox · $requests requests including authentication · file data $downloaded B down / $uploaded B up"

    private val alias="thirks.dropbox.v1"
    private val token=AtomicFile(File(ctx.noBackupFilesDir,alias))
    val linked get()=token.baseFile.exists()
    private val access=DropboxAccess {
        exchange(mapOf("grant_type" to "refresh_token","refresh_token" to refresh()))["access_token"].asString
    }

    private fun refresh():String = try {
        val bytes=token.readFully()
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,deviceKey(alias,false),GCMParameterSpec(128,bytes,0,12))
        String(cipher.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8)
    } catch(e:Exception) {
        throw CloudFailure("Dropbox device key unavailable. Disconnect locally and reconnect.")
    }
    private fun exchange(fields:Map<String,String>):JsonObject {
        val body=(fields+("client_id" to KEY)).entries.joinToString("&") { it.key+"="+URLEncoder.encode(it.value,"UTF-8") }
        return parse(post(API+"oauth2/token",body.toByteArray(),"application/x-www-form-urlencoded",auth=false))
    }
    fun connect(consent:Consent,code:String) {
        val reply=exchange(mapOf("grant_type" to "authorization_code","code_verifier" to consent.verifier,"code" to code.trim()))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,deviceKey(alias,true))
        val encrypted=cipher.iv+cipher.doFinal(reply["refresh_token"].asString.toByteArray())
        val stream=token.startWrite()
        try { stream.write(encrypted); token.finishWrite(stream) }
        catch(e:Exception) { token.failWrite(stream); throw e }
        access.reset(reply["access_token"].asString)
    }
    fun disconnect():Boolean {
        val revoked=runCatching { rpc("auth/token/revoke",null) }.isSuccess
        token.delete()
        access.reset(null)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        check(!linked)
        return revoked
    }
    private fun post(url:String,body:ByteArray,type:String,arg:String?=null,auth:Boolean=true,max:Int=2_000_000):ByteArray {
        fun send(bearer:String?)=request(url,body,type,arg,max,bearer)
        return if(auth) access.execute(::send) else send(null) ?: throw CloudFailure(REJECTED)
    }
    private fun request(url:String,body:ByteArray,type:String,arg:String?,max:Int,bearer:String?):ByteArray? {
        requests++
        val c=MetadataRoutes.open(URL(url))
        try {
            c.redirects=false
            c.connectTimeout=12000
            c.readTimeout=30000
            if(bearer!=null) c.header("Authorization","Bearer "+bearer)
            c.header("Content-Type",type)
            if(arg!=null) c.header("Dropbox-API-Arg",arg)
            c.post(body)
            when(c.status) {
                200 -> return c.inputStream.limited(max).also {
                    if(url==CONTENT+"download") downloaded+=it.size
                    if(url==CONTENT+"upload") uploaded+=body.size
                }
                401 -> return null
                400 -> throw CloudFailure(REJECTED)
                409 -> if(url==API+"2/files/get_metadata" && (body.toString(Charsets.UTF_8).contains(AI_PATH) || body.toString(Charsets.UTF_8).contains(ART_PREFIX))) {
                    val missing=runCatching {
                        parse(c.errorStream!!.limited(16384)).child("error").child("path").field(".tag")=="not_found"
                    }.getOrDefault(false)
                    if(missing && body.toString(Charsets.UTF_8).contains(ART_PREFIX)) throw MissingArtFile()
                    if(missing) throw AiBlocked("AI document missing · check the Dropbox account. For first setup only, use Google AI → Create encrypted shared AI document.")
                    throw CloudFailure("Dropbox could not locate the AI document · check account and app permissions")
                } else if(arg?.contains(SYNC_PATH)==true || arg?.contains(AI_PATH)==true || arg?.contains(ART_PREFIX)==true) throw SyncConflict() else throw CloudFailure("Backup changed or unavailable. Refresh and retry.")
                507 -> throw CloudFailure("Dropbox is full. Upload paused.")
                else -> throw CloudFailure("Dropbox unavailable. Refresh before retrying.")
            }
        } finally { c.close() }
    }
    private fun rpc(path:String,args:Any?)=post(API+"2/"+path,json.toJson(args).toByteArray(),"application/json")
    private fun snapshot(obj:JsonObject)=Snapshot(obj["path_lower"].asString,obj["rev"].asString,obj["size"].asLong,obj["server_modified"].asString)
    fun artMetadata(task:AiTask):Snapshot? {
        val path=artPath(task)
        return try { snapshot(parse(rpc("files/get_metadata",mapOf("path" to path)))).also { check(it.path==path) } }
        catch(e:MissingArtFile) { null }
    }
    fun writeArt(task:AiTask,bytes:ByteArray,previous:Snapshot?)=writeDocument(bytes,previous,artPath(task))
    fun aiMetadata()=snapshot(parse(rpc("files/get_metadata",mapOf("path" to AI_PATH)))).also { check(it.path==AI_PATH) }
    fun syncMetadata():Snapshot {
        val metadata=parse(rpc("files/get_metadata",mapOf("path" to SYNC_PATH)))
        check(metadata["path_lower"].asString==SYNC_PATH)
        return snapshot(metadata)
    }

    override fun inventory():Inventory {
        val space=parse(rpc("users/get_space_usage",null))
        val allocation=space["allocation"].asJsonObject
        val files=mutableListOf<Snapshot>()
        var sync:Snapshot?=null
        var bytes=0L
        var page=parse(rpc("files/list_folder",mapOf("path" to "","recursive" to true,"limit" to 200)))
        val pattern=Regex("/thirks-v1-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.tip")
        while(true) {
            for(item in page["entries"].asJsonArray) {
                val obj=item.asJsonObject
                if(obj[".tag"].asString!="file") continue
                bytes+=obj["size"].asLong
                if(obj["path_lower"].asString==SYNC_PATH) sync=snapshot(obj)
                if(pattern.matches(obj["path_lower"].asString)) files.add(snapshot(obj))
            }
            if(!page["has_more"].asBoolean) break
            page=parse(rpc("files/list_folder/continue",mapOf("cursor" to page["cursor"].asString)))
        }
        return Inventory(files.sortedByDescending { it.date },allocation["used"]?.asLong ?: space["used"].asLong,
            allocation["allocated"]?.asLong ?: 0,bytes,sync)
    }
    fun writeSync(bytes:ByteArray,previous:Snapshot?)=writeDocument(bytes,previous,SYNC_PATH)
    fun writeAi(bytes:ByteArray,previous:Snapshot?)=writeDocument(bytes,previous,AI_PATH)
    private fun writeDocument(bytes:ByteArray,previous:Snapshot?,path:String):Snapshot {
        val mode:Any=if(previous==null) "add" else mapOf(".tag" to "update","update" to previous.rev)
        val arg=json.toJson(mapOf("path" to path,"mode" to mode,"strict_conflict" to true,"autorename" to false))
        val result=snapshot(parse(post(CONTENT+"upload",bytes,"application/octet-stream",arg)))
        check(result.path==path && download(result).contentEquals(bytes))
        return result
    }
    override fun upload(bytes:ByteArray):Snapshot {
        val path="/thirks-v1-"+UUID.randomUUID()+".tip"
        val arg=json.toJson(mapOf("path" to path,"mode" to "add","strict_conflict" to true))
        return snapshot(parse(post(CONTENT+"upload",bytes,"application/octet-stream",arg)))
    }
    override fun download(file:Snapshot):ByteArray {
        require(file.size in 53..9_000_000)
        val arg=json.toJson(mapOf("path" to file.path,"rev" to file.rev))
        return post(CONTENT+"download",byteArrayOf(),"application/octet-stream",arg,max=file.size.toInt())
            .also { check(it.size.toLong()==file.size) }
    }
    override fun delete(file:Snapshot) {
        rpc("files/delete_v2",mapOf("path" to file.path,"parent_rev" to file.rev))
    }
}
