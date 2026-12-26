package com.thirks.iptv

import android.content.Context
import android.os.Build
import android.media.MediaCodecList
import android.media.AudioManager
import android.media.AudioDeviceInfo
import android.view.WindowManager
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import java.util.concurrent.atomic.AtomicInteger

/** Stream metadata and video frames scheduled by Media3, with the reported frame rate alongside. */
object StreamStats {
    private val frames = AtomicInteger()
    @Volatile private var dropped = 0
    private var measured = 0f
    private var lastTick = 0L
    @Volatile private var videoDecoder = ""
    @Volatile private var audioDecoder = ""

    private val analytics = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) { videoDecoder = decoderName }
        override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) { audioDecoder = decoderName }
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) { dropped += droppedFrames }
    }
    private val metadata = VideoFrameMetadataListener { _, _, _, _ -> frames.incrementAndGet() }
    fun measure(player: ExoPlayer) {
        frames.set(0)
        lastTick = 0
        measured = 0f
        player.setVideoFrameMetadataListener(metadata)
    }
    fun stopMeasuring(player: ExoPlayer) = player.clearVideoFrameMetadataListener(metadata)
    fun attach(player: ExoPlayer) {
        player.addAnalyticsListener(analytics)
    }
    fun detach(player: ExoPlayer) {
        player.removeAnalyticsListener(analytics)
    }
    fun droppedFrames(): Int = dropped
    fun reset() { dropped = 0; measured = 0f; frames.set(0); lastTick = 0L; videoDecoder = ""; audioDecoder = "" }

    private fun name(m: String?): String? = when (m) {
        "video/avc" -> "H.264"; "video/hevc" -> "H.265"; "video/mpeg2" -> "MPEG-2"; "video/av01" -> "AV1"
        "video/x-vnd.on2.vp9" -> "VP9"; "audio/mp4a-latm" -> "AAC"; "audio/ac3" -> "AC-3"; "audio/eac3" -> "E-AC-3"
        "video/dolby-vision" -> "Dolby Vision"; "audio/eac3-joc" -> "E-AC-3 JOC (Atmos metadata)"; "audio/true-hd" -> "TrueHD"; "audio/mpeg" -> "MP3"; "audio/mpeg-L2" -> "MP2"; "audio/opus" -> "Opus"
        else -> m?.substringAfter('/')
    }

    /** Call about once a second while playing. */
    internal fun qualityDescription(player: ExoPlayer, badges: List<String>): String {
        val video = player.videoFormat ?: return ""
        if (video.height <= 0 || video.width <= 0) return ""
        val audio = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            .flatMap { group -> (0 until group.length).mapNotNull { group.getTrackFormat(it).sampleMimeType } }.distinct()
        return (badges + listOfNotNull("${video.width}×${video.height}",
            video.frameRate.takeIf { it > 0 }?.let { "$it fps" },
            video.bitrate.takeIf { it > 0 }?.let { "%.1f Mbps".format(it / 1e6) }) + audio).joinToString(" · ")
    }

    fun describe(player: ExoPlayer): String {
        val now = System.currentTimeMillis()
        if (lastTick != 0L && now > lastTick) measured = frames.getAndSet(0) * 1000f / (now - lastTick) else frames.set(0)
        lastTick = now
        val v = player.videoFormat; val a = player.audioFormat
        val parts = mutableListOf<String>()
        if (v != null && v.width > 0 && v.height > 0) parts += "${v.width}×${v.height}"
        val reported = v?.frameRate?.takeIf { it > 0f }
        when {
            measured >= 1f && reported != null -> parts += "%.3f fps scheduled (%.0f reported)".format(measured, reported)
            measured >= 1f -> parts += "%.3f fps scheduled".format(measured)
            reported != null -> parts += "%.3f fps reported".format(reported)
        }
        v?.let {
            parts += listOfNotNull(name(it.sampleMimeType), when (it.colorInfo?.colorTransfer) {
                C.COLOR_TRANSFER_ST2084 -> if (it.sampleMimeType == "video/dolby-vision") null else if (it.colorInfo?.hdrStaticInfo != null) "PQ (HDR static metadata)" else "PQ HDR"; C.COLOR_TRANSFER_HLG -> "HLG"; else -> null }).joinToString(" ")
            if (it.bitrate > 0) parts += "%.1f Mbps".format(it.bitrate / 1e6)
        }
        a?.let { parts += listOfNotNull(name(it.sampleMimeType), when (it.channelCount) { 6 -> "5.1"; 2 -> "2.0"; 1 -> "mono"; in 3..Int.MAX_VALUE -> "${it.channelCount}ch"; else -> null }).joinToString(" ") }
        parts += "$dropped dropped"
        if (measured < 1f) parts += "%.1f scheduled fps".format(measured)
        parts += when(player.playbackState) { androidx.media3.common.Player.STATE_BUFFERING -> "BUFFERING"; androidx.media3.common.Player.STATE_READY -> "READY"; androidx.media3.common.Player.STATE_ENDED -> "ENDED"; else -> "IDLE" }
        if (videoDecoder.isNotBlank()) parts += "Video: $videoDecoder"
        if (audioDecoder.isNotBlank()) parts += "Audio: $audioDecoder"
        parts += "buffer ${player.totalBufferedDuration / 1000}s"
        return parts.filter { it.isNotBlank() }.joinToString("  |  ")
    }
    /** Selected decoder input, not proof of HDMI output or receiver passthrough. */
    fun badges(player: ExoPlayer): List<String> {
        return formatBadges(player.videoFormat,player.audioFormat)
    }
    fun formatBadges(v:androidx.media3.common.Format?, a:androidx.media3.common.Format?): List<String> {
        val out=mutableListOf<String>()
        if(v!=null && v.width>0 && v.height>0) {
            val longEdge=maxOf(v.width,v.height)
            val shortEdge=minOf(v.width,v.height)
            out += when {
                longEdge>=7680 && shortEdge>=4320 -> "8K"
                longEdge>=3840 && shortEdge>=1600 -> "4K"
                longEdge>=1920 && shortEdge>=800 -> "1080p"
                longEdge>=1280 && shortEdge>=540 -> "720p"
                else -> "${v.width}×${v.height}"
            }
            if(v.sampleMimeType=="video/hevc") out+="HEVC" else name(v.sampleMimeType)?.let { out+=it }
            when {
                v.sampleMimeType=="video/dolby-vision" -> out+="Dolby Vision source"
                v.colorInfo?.colorTransfer==C.COLOR_TRANSFER_ST2084 -> out+="HDR · PQ source"
                v.colorInfo?.colorTransfer==C.COLOR_TRANSFER_HLG -> out+="HLG source"
            }
        }
        if(a!=null) {
            if(atmosSource(a.sampleMimeType,a.codecs)) out+="Dolby Atmos source"
            else name(a.sampleMimeType)?.let { codec -> out+=codec }
            when(a.channelCount) { 2 -> out+="2.0"; 6 -> out+="5.1"; 8 -> out+="7.1" }
        }
        return out
    }
    private fun decoderKind(name: String): String {
        if (name.isBlank()) return "Unknown"
        if (Build.VERSION.SDK_INT < 29) return "Not reported on this OS"
        return try {
            val codec = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.name == name }
            when { codec == null -> "Unknown"; codec.isHardwareAccelerated -> "Hardware"; codec.isSoftwareOnly -> "Software"; else -> "Unknown" }
        } catch (_: Exception) { "Unknown" }
    }

    fun report(ctx: Context, player: ExoPlayer, snapshot: String): String = buildString {
        appendLine("ThirksIPTV AV diagnostics")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}; Android API ${Build.VERSION.SDK_INT}")
        appendLine("Selected stream: $snapshot")
        appendLine("Selected format indicators: "+badges(player).joinToString(" | "))
        player.videoFormat?.colorInfo?.let { colour ->
            val space=when(colour.colorSpace) { C.COLOR_SPACE_BT709->"BT.709"; C.COLOR_SPACE_BT2020->"BT.2020"; C.COLOR_SPACE_BT601->"BT.601"; else->"unknown" }
            val range=when(colour.colorRange) { C.COLOR_RANGE_FULL->"full"; C.COLOR_RANGE_LIMITED->"limited"; else->"unknown" }
            val transfer=when(colour.colorTransfer) { C.COLOR_TRANSFER_ST2084->"PQ"; C.COLOR_TRANSFER_HLG->"HLG"; C.COLOR_TRANSFER_SDR->"SDR"; else->"unknown" }
            appendLine("Source colour: $space / $range / $transfer")
        }
        appendLine("HDR and Atmos indicators refer to source metadata, not active display or receiver output.")
        appendLine("Video decoder: ${videoDecoder.ifBlank { "Unknown" }} (${decoderKind(videoDecoder)})")
        appendLine("Audio decoder: ${audioDecoder.ifBlank { "Unknown" }} (${decoderKind(audioDecoder)})")
        appendLine("Video codec string: ${player.videoFormat?.codecs ?: "Unknown"}")
        appendLine("Audio codec string: ${player.audioFormat?.codecs ?: "Unknown"}")
        appendLine("Display HDR capabilities (reported, not active output):")
        if (Build.VERSION.SDK_INT >= 24) {
            val display = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
            val types = display.hdrCapabilities.supportedHdrTypes.map { when(it) { 1 -> "Dolby Vision"; 2 -> "HDR10"; 3 -> "HLG"; 4 -> "HDR10+"; else -> "Type $it" } }
            appendLine(types.joinToString().ifBlank { "None reported" })
        } else appendLine("Unavailable on this OS")
        appendLine("Audio output capabilities (reported, not active route):")
        val manager = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { device ->
            val encodings = device.encodings.map { when(it) { 5 -> "AC-3"; 6 -> "E-AC-3"; 14 -> "TrueHD"; 18 -> "E-AC-3 JOC"; else -> "Encoding $it" } }
            appendLine("Output type ${device.type}: ${encodings.joinToString().ifBlank { "Unknown" }}")
        }
        appendLine("Passthrough and actual TV/receiver output: unconfirmed")
        appendLine("Frame rate measured from scheduled video frames, not display refresh.")
    }
}
