package com.thirks.iptv

import com.google.gson.*

private val jsonPrinter=GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
private val hiddenField=Regex("(?i)password|credential|secret|authorization|apikey|api_key|signature|renderedContent|inlineData|fileData|thought$|^token$|accessToken|refreshToken|cookie|debug|prompt$|headers")
private val fieldName=Regex("[a-zA-Z_][a-zA-Z_0-9]{0,60}")
private val plainValue=Regex("""[\p{L}\p{M}\p{N} _.,:()'’&+–!?-]{0,2048}""")
private val sensitiveValue=Regex("""(?i)password|secret|bearer|credential|api[ _-]?key|\btoken\b|[a-z0-9_-]{24,}|\d{7,}|\d+[.]\d+[.]\d+[.]\d+|::|(?:[a-f0-9]{1,4}:){3}|www[.]""")

// Keep the envelope structure, sanitising JSON embedded in candidate text separately.
internal fun responseJson(root:JsonObject):String?=runCatching {
    val hidden=JsonPrimitive("[withheld]")
    fun clean(node:JsonElement,depth:Int):JsonElement {
        if(depth>20) return hidden
        if(node.isJsonArray) return JsonArray().apply {
            for(child in node.asJsonArray) add(clean(child,depth+1))
        }
        if(node.isJsonObject) {
            val obj=node.asJsonObject
            if(obj.field("thought")=="true") return hidden
            return JsonObject().apply {
                for((key,value) in obj.entrySet()) {
                    if(!fieldName.matches(key)) continue
                    val result=when {
                        hiddenField.containsMatchIn(key) -> hidden
                        key=="text" && value.isJsonPrimitive && value.asString.trimStart().startsWith("{") ->
                            runCatching { clean(JsonParser.parseString(value.asString),depth+1) }.getOrDefault(hidden)
                        else -> clean(value,depth+1)
                    }
                    add(key,result)
                }
            }
        }
        if(node.isJsonNull || !node.asJsonPrimitive.isString) return node
        val s=node.asString
        return when {
            ufcPost(s) -> node
            publicAiUrl(s) && !sensitiveValue.containsMatchIn(s.substringAfter("://").substringAfter('/')) -> node
            plainValue.matches(s) && !sensitiveValue.containsMatchIn(s) -> node
            else -> hidden
        }
    }
    jsonPrinter.toJson(clean(root,0)).takeIf { it.length<=32768 }
}.getOrNull()

// Never serialize the original response into activity, exports or Dropbox.
internal object SessionReplies {
    private val replies=linkedMapOf<String,String>()
    private val signed=Regex("""(?i)([?&](?:key|token|access_token|signature|sig|x-goog-signature|x-amz-signature)=)[^&\s"\\]+""")
    @Synchronized fun keep(id:String,body:String,key:String) {
        if(key.isBlank()) return
        val masked=body.replace(key,"[key hidden]")
        replies[id]=signed.replace(masked) { it.groupValues[1]+"[credential hidden]" }
        while(replies.size>4) replies.remove(replies.keys.first())
    }
    @Synchronized fun read(id:String)=replies[id]
    @Synchronized fun clear()=replies.clear()
}
