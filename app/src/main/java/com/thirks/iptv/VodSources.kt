package com.thirks.iptv

import android.content.Context
import kotlinx.coroutines.*
import java.util.Locale

internal val audioNames = linkedMapOf("en" to "English","it" to "Italian","fr" to "French","de" to "German",
    "es" to "Spanish","pt" to "Portuguese","hi" to "Hindi","ar" to "Arabic")
internal val audioModes = listOf("Any") + audioNames.values.flatMap { listOf("Prefer $it","$it only") }
internal val priorities = listOf("Any","Prefer","Require")
internal val audioFormats = listOf("Any","E-AC-3","AC-3","AAC","DTS","TrueHD","FLAC","Opus")
internal val streamSorts = listOf("Provider order","Quality","Largest","Smallest")
internal val resolutions = listOf("Any","2160p","1080p","720p")

internal data class VodFilters(
    val family:String="All", val resolution:String="Any", val language:String="Any",
    val hdr:String="Any", val dv:String="Any", val atmos:String="Any",
    val format:String="Any",val sort:String="Provider order",val remember:Boolean=true,val strictResolution:Boolean=false,
    val movieMaxGb:Double=30.0,val episodeMaxGb:Double=10.0,val allowUnknownSize:Boolean=false,
    val includeInferredEnglish:Boolean=false
) {
    fun encode()=listOf(family,resolution,language,hdr,dv,atmos,format,sort,remember,strictResolution,movieMaxGb,episodeMaxGb,allowUnknownSize,includeInferredEnglish).joinToString("|")
    companion object {
        fun decode(raw:String?,audio:String):VodFilters {
            val fields=raw.orEmpty().split('|')
            fun read(i:Int,options:List<String>,fallback:String=options.first())=fields.getOrNull(i)?.takeIf { it in options } ?: fallback
            return VodFilters(read(0,listOf("All","IPTV","Add ons")),read(1,resolutions),
                read(2,audioModes,audioNames[audio]?.let { "Prefer $it" } ?: "Any"),
                read(3,priorities),read(4,priorities),read(5,priorities),read(6,audioFormats),read(7,streamSorts),
                fields.getOrNull(8)!="false",fields.getOrNull(9)=="true",
                parseLimit(fields.getOrNull(10)) ?: 30.0,parseLimit(fields.getOrNull(11)) ?: 10.0,
                fields.getOrNull(12)=="true",fields.getOrNull(13)=="true")
        }
        fun load(ctx:Context)=ctx.getSharedPreferences("video_cache",0).let {
            decode(it.getString("vod_filters",null),it.getString("audio_language","en").orEmpty())
        }
    }
}

data class ReleaseInfo(
    val provider:String="",val file:String="",val description:String="",val rawTitle:String="",
    val cache:String="",val audio:String="",val subtitles:String=""
)

private val languageTags = listOf("en|eng|english","it|ita|italian","fr|fra|fre|french","de|deu|ger|german",
    "es|spa|spanish","pt|por|portuguese","hi|hin|hindi","ar|ara|arabic").zip(audioNames.values)
    .map { (codes,label)->Regex("""(?i)\b($codes)\b""") to label }
internal fun parseLimit(value:String?)=value?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..9_000_000_000.0 }

private val langLine=Regex("""(?im)(?:^|[\s|·])(?:audio(?: languages?)?)\s*[:=-]\s*([^\n|;]+)""")
private val subLine=Regex("""(?im)\b(?:subtitles?|subs?)\s*[:=-]\s*([^\n|;]+)""")
private val sizePattern=Regex("""(?i)(?<![\d.,])(\d[\d.,]*)\s*(GiB|MiB|GB|MB|TB)\b""")
private val episodeTag=Regex("""(?i)(?<![a-z0-9])S(\d{1,3})[ ._-]*E(\d{1,4})(?!\d)""")
private val videoCodec=Regex("""(?i)\b(HEVC|AVC|AV1|VP9|[hx][ .-]?26[45])\b""")
private val releaseType=Regex("""(?i)\b(WEB[ .-]?DL|WEBRip|Blu[ .-]?Ray|REMUX|HDTV|CAM|DVD(?:Rip)?)\b""")
private val fpsPattern=Regex("""(?i)\b\d{2,3}(?:\.\d+)?\s*fps\b""")
private val channelPattern=Regex("""\b(?:[257]\.[01](?:\.[24])?|[268]ch)\b""",RegexOption.IGNORE_CASE)
private val hdrPattern=Regex("""(?i)\b(?:HDR10\+|HDR10\b|HDR\b|HLG\b)""")
private val dvPattern=Regex("""(?i)\b(?:DV|DoVi|Dolby[ ._-]?Vision)\b""")
private val atmosPattern=Regex("""(?i)\b(?:Atmos|JOC)\b""")
private val codecPatterns=listOf("E[ .-]?AC[ .-]?3|DDP|DD\\+","AC[ .-]?3|DD","AAC","DTS","TrueHD","FLAC","Opus")
    .map { Regex("(?i)\\b($it)(?![a-z])") }.zip(audioFormats.drop(1))
internal fun consistentRelease(text:String,episode:EpisodeNumber?):Boolean =
    episodeTag.findAll(text).all { episode!=null && it.groupValues[1].toIntOrNull()==episode.season &&
        it.groupValues[2].toIntOrNull()==episode.episode }

internal class VodRow(val choice:StreamChoice) {
    val item=choice.item
    val family=if(item.type=="addon") "Add ons" else "IPTV"
    val info=item.releaseInfo ?: choice.info
    val text=listOf(choice.label,choice.advertised,info.file,info.description,info.rawTitle).distinct().joinToString("\n")
    val lines=MovieQuality.titleLines(text)
    val recording=MovieQuality.recording(text)
    val hdr=hdrPattern.find(text)?.value.orEmpty()
    val dv=dvPattern.containsMatchIn(text)
    val atmos=atmosPattern.containsMatchIn(text)
    val codec=codecPatterns.firstOrNull { it.first.containsMatchIn(text) }?.second.orEmpty()
    val video=videoCodec.find(text)?.value.orEmpty()
    val release=releaseType.find(text)?.value.orEmpty()
    val fps=fpsPattern.find(text)?.value.orEmpty()
    val channels=channelPattern.find(text)?.value.orEmpty()
    val subs=info.subtitles.ifBlank { subLine.find(text)?.groupValues?.get(1).orEmpty() }
    val audioEvidence=audioEvidence(info.audio,text,SourceQuality.readAudio(item),info.provider)
    val languages=audioEvidence.languages
    val language=if(languages.isEmpty()) "Unknown" else languages.joinToString(", ")+" · "+audioEvidence.level.label
    val episode=item.type=="episode" || item.streamId.startsWith("series:")
    val bytes=if(episode && seasonPack(text)) null else item.fileSize?.takeIf { it>0 } ?: releaseBytes(text)
    val size=bytes?.let { "%.2f GiB".format(Locale.ROOT,it/1073741824.0) }.orEmpty()
    val resolution=if(lines>0) "${lines}p" else ""
    val summary=listOf(resolution,video,hdr,if(dv)"Dolby Vision" else "",codec,channels,if(atmos)"Atmos" else "",size,release)
        .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Format unknown" }
}

private val groupedSize=Regex("""\d{1,3}(,\d{3})+(\.\d+)?""")
internal fun releaseBytes(text:String):Long? {
    val sizes=sizePattern.findAll(text).map { match ->
        val scale=when(match.groupValues[2].lowercase()) {
            "gib" -> 1073741824L
            "mib" -> 1048576L
            "gb" -> 1000000000L
            "tb" -> 1000000000000L
            else -> 1000000L
        }
        val raw=match.groupValues[1]
        val number=if(groupedSize.matches(raw)) raw.replace(",","") else raw.replace(',','.')
        number.toDoubleOrNull()?.times(scale)?.takeIf { it.isFinite() && it in 1.0..Long.MAX_VALUE.toDouble() }
            ?.let { kotlin.math.ceil(it).toLong() }
    }.toList()
    return if(sizes.any { it==null }) null else sizes.filterNotNull().maxOrNull()
}

private val packTag=Regex(
    """(?i)\b(?:season[ .-]*(?:\d+[ .-]*)?(?:complete|pack)|complete[ .-]*(?:season|series)|S\d+E\d+(?:[ .-]*E\d+|[ .]*-[ .]*(?:E|S\d+E)?\d+))\b"""
)
private val seasonTag=Regex("""(?i)\b(?:S\d{1,3}(?![ .-]*E\d)|season[ .-]+\d{1,3})\b""")
internal fun seasonPack(text:String):Boolean {
    val release=text.replace('_',' ')
    return packTag.containsMatchIn(release) ||
        seasonTag.containsMatchIn(release) && !episodeTag.containsMatchIn(release)
}

internal enum class AudioEvidenceLevel(val label:String) {
    Unknown("Unknown"), Inferred("Inferred audio"), Advertised("Advertised audio"), Verified("Playback verified")
}

internal data class AudioEvidence(val languages:Set<String>,val level:AudioEvidenceLevel)

private val flagAudio=mapOf("🇬🇧" to "English","🇺🇸" to "English","🇦🇺" to "English","🇮🇹" to "Italian",
    "🇫🇷" to "French","🇩🇪" to "German","🇪🇸" to "Spanish","🇵🇹" to "Portuguese","🇧🇷" to "Portuguese",
    "🇮🇳" to "Hindi","🇸🇦" to "Arabic")
private val nonAudioLine=Regex("""(?im)\b(?:subtitles?|subs?|region|country|provider|uploader|release[ ._-]*region)(?:\b|(?=\W))[^\n|;]*""")
private val audioSuffix=Regex("""(?im)\b(english|eng|en)[ ._-]+(?:dub(?:bed)?|audio|AAC|DDP|DTS|AC3)\b""")
private fun languageLabels(text:String):Set<String> {
    val normalized=text.replace('_',' ')
    return languageTags.filter { it.first.containsMatchIn(normalized) }.map { it.second }.toSet()
}
internal fun audioEvidence(structured:String,text:String,verified:Set<String>?,provider:String=""):AudioEvidence {
    if(verified!=null) return AudioEvidence(verified,AudioEvidenceLevel.Verified)
    val clean=nonAudioLine.replace(if(provider.isBlank()) text else text.replace(provider,"",ignoreCase=true),"")
    val explicit=languageLabels(structured.ifBlank { langLine.findAll(clean).joinToString(" ") { it.groupValues[1] } })
    if(explicit.isNotEmpty() || structured.isNotBlank()) return AudioEvidence(explicit,AudioEvidenceLevel.Advertised)
    if(audioSuffix.containsMatchIn(clean)) return AudioEvidence(setOf("English"),AudioEvidenceLevel.Advertised)
    val inferred=languageLabels(clean)+flagAudio.filterKeys { it in clean }.values
    return AudioEvidence(inferred,if(inferred.isEmpty()) AudioEvidenceLevel.Unknown else AudioEvidenceLevel.Inferred)
}

internal fun VodRow.languageRank(mode:String):Int {
    val wanted=mode.removePrefix("Prefer ").removeSuffix(" only")
    return if(wanted in languages) audioEvidence.level.ordinal+1
        else if(mode!="Any" && languages.isEmpty()) 1 else 0
}

internal fun VodFilters.maxGb(episode:Boolean)=if(episode) episodeMaxGb else movieMaxGb

internal fun ranked(rows:List<VodRow>,f:VodFilters,rules:QualityRules=MovieQuality.rules):List<VodRow> {
    val language=f.language.removePrefix("Prefer ").removeSuffix(" only")
    fun score(row:VodRow)=listOf(f.hdr to row.hdr.isNotBlank(),f.dv to row.dv,f.atmos to row.atmos).count { it.first=="Prefer" && it.second }
    val allowed=rows.filter {
        (f.family=="All" || it.family==f.family) &&
        rules.accepts(it.lines,it.recording) && (f.hdr!="Require" || it.hdr.isNotBlank()) &&
        (f.dv!="Require" || it.dv) && (f.atmos!="Require" || it.atmos) &&
        (f.format=="Any" || it.codec==f.format) &&
        (!f.language.endsWith(" only") || language in it.languages &&
            (it.audioEvidence.level>=AudioEvidenceLevel.Advertised || language=="English" && f.includeInferredEnglish)) &&
        f.maxGb(it.episode).let { max -> max==0.0 ||
            (it.bytes?.let { size -> size<=max*1_000_000_000 } ?: f.allowUnknownSize) }
    }
    val requested=f.resolution.removeSuffix("p").toIntOrNull()
    val effective=if(requested==null || f.strictResolution) emptyMap() else
        allowed.filter { it.lines in 1..requested }.groupBy { it.languageRank(f.language) }
            .mapValues { (_,group) -> group.maxOf { it.lines } }
    return allowed.filter { requested==null || it.lines==if(f.strictResolution) requested else effective[it.languageRank(f.language)] }.sortedWith(compareByDescending<VodRow> { it.languageRank(f.language) }.thenByDescending { score(it) }.thenBy {
        when(f.sort) { "Largest" -> -(it.bytes ?: -1L); "Smallest" -> it.bytes ?: Long.MAX_VALUE
            "Quality" -> -it.lines.toLong(); else -> 0L }
    })
}

internal data class VodTarget(val title:Channel,val number:EpisodeNumber?,val local:List<Channel>,
    val ids:List<String>,val aliases:List<String>,val previous:Channel?=null) {
    val kind=if(number!=null) "series" else "movie"
    val label=title.name+" "+number?.label().orEmpty()
    fun bind(c:Channel)=c.copy(catalogueAliases=aliases,catalogueEpisode=number?.label(),
        imdbId=c.imdbId ?: title.imdbId,tmdbId=c.tmdbId ?: title.tmdbId,releaseYear=c.releaseYear ?: title.releaseYear,catalogueTitle=title.name)
    suspend fun resolve(refresh:Boolean=false,discover:Boolean=true):Pair<List<VodRow>,Int> = withContext(Dispatchers.IO) {
        val found=if(discover && Addons.saved().isNotEmpty()) try {
            TitleStreams.find(title,kind,ids,number,refresh)
        } catch(e:CancellationException) { throw e } catch(_:Exception) { StreamResults(emptyList(),1) }
        else StreamResults(emptyList(),0)
        val localRows=local.filter { it.url.isNotBlank() }.map { StreamChoice(it,it.name,MovieQuality.summary(it,true)) }
        val last=previous?.takeIf { it.type=="addon" && reusableLink(it.url) && !SourceQuality.unavailable(it) }?.let { StreamChoice(it,"Resume last link") }
        (localRows+found.choices.filterNot { SourceQuality.unavailable(it.item) }+listOfNotNull(last)).distinctBy { it.item.url }.map { VodRow(it) } to found.failures
    }
}

internal fun TitleDetails.target(n:EpisodeNumber?,previous:Channel?=null):VodTarget {
    val local=if(series) episodes.values.flatten().filter { episodeNumber(it.name)==n } else iptv.map { it.channel }
    return VodTarget(card,n,local,streamTargets(group,metadata,n),listingKeys(group),previous)
}

internal fun fallbackTarget(current:Channel,group:TitleGroup?,episodes:List<Channel>):VodTarget? {
    val series=current.type=="episode" || current.streamId.startsWith("series:")
    val id=current.streamId.substringAfter(':')
    val n=if(series) episodeNumber(current.catalogueEpisode.orEmpty()) ?: episodeNumber(current.name)
        ?: Regex("""tt\d+:(\d+):(\d+)""").matchEntire(id)?.let {
            EpisodeNumber(it.groupValues[1].toInt(),it.groupValues[2].toInt())
        } ?: return null else null
    val title=group?.let { it.card(it.listings.first()) } ?: current.copy(type=if(series)"series" else "movie")
    val local=if(series) episodes.filter { current.seriesId.isNotBlank() && it.seriesId==current.seriesId && episodeNumber(it.name)==n }
        else group?.listings.orEmpty().filter { it.meta==null }.map { it.channel }
    return VodTarget(title,n,local,(listOfNotNull(id.takeIf { current.type=="addon" })+
        group?.let { streamTargets(it,emptyMap(),n) }.orEmpty()).distinct(),current.catalogueAliases.orEmpty(),current)
}

internal fun canAdvanceEpisode(same:Boolean,full:Boolean,ended:Boolean,cancelled:Boolean)=
    same && full && ended && !cancelled

internal fun replacementPosition(current:Long,saved:Long?,failed:Boolean)=
    (if(failed && current<=0) saved ?: current else current).coerceAtLeast(0L)

internal fun canPrepareReplacement(released:Boolean,required:Boolean,ready:Boolean)=released && (!required || ready)

private val datedRelease=Regex("""(?i)^(.+?)[ ._(-]+((?:19|20)\d{2})(?=[ ._)\-])""")
private val publicId=Regex("""\btt\d{7,}\b""")
internal fun matchesRelease(title:Channel,number:EpisodeNumber?,source:StSource):Boolean {
    val text=listOf(source.name,source.detail,source.info.file,source.info.description).joinToString("\n")
    if(!consistentRelease(text,number)) return false
    val expected=Identity(title)
    if(expected.imdb!=null && publicId.findAll(text).any { it.value!=expected.imdb }) return false
    if(number!=null) return true
    val dated=datedRelease.find(source.info.file.substringAfterLast('/')) ?: return true
    if(expected.year!=null && dated.groupValues[2]!=expected.year) return false
    val fileTitle=dated.groupValues[1].replace(Regex("""[._]+""")," ")
    val words=Regex("""[^a-z0-9]+""")
    val key=expected.title.lowercase().replace(words,"")
    val released=fileTitle.lowercase().replace(words,"")
    return key.isEmpty() || released.isEmpty() || released==key || released.endsWith(key)
}

internal fun restoreEpisodeIndex(numbers:List<EpisodeNumber>,selected:EpisodeNumber?,visible:List<Int>):Int?=
    numbers.indexOf(selected).takeIf { it>=0 && it !in visible }
