package com.thirks.iptv

import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import java.util.concurrent.atomic.AtomicInteger

/** Real stream metadata. FPS is measured from rendered frames, with the stream's reported value shown alongside. */
object StreamStats {
    private val frames = AtomicInteger()
    @Volatile private var dropped = 0
    private var measured = 0f
    private var lastTick = 0L

    private val analytics = object : AnalyticsListener {
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) { dropped += droppedFrames }
    }
    private val metadata = VideoFrameMetadataListener { _, _, _, _ -> frames.incrementAndGet() }
    fun attach(player: ExoPlayer) {
        player.setVideoFrameMetadataListener(metadata)
        player.addAnalyticsListener(analytics)
    }
    fun detach(player: ExoPlayer) {
        player.removeAnalyticsListener(analytics)
        player.clearVideoFrameMetadataListener(metadata)
    }
    fun reset() { dropped = 0; measured = 0f; frames.set(0); lastTick = 0L }

    private fun name(m: String?): String? = when (m) {
        "video/avc" -> "H.264"; "video/hevc" -> "H.265"; "video/mpeg2" -> "MPEG-2"; "video/av01" -> "AV1"
        "video/x-vnd.on2.vp9" -> "VP9"; "audio/mp4a-latm" -> "AAC"; "audio/ac3" -> "AC-3"; "audio/eac3" -> "E-AC-3"
        "audio/mpeg" -> "MP3"; "audio/mpeg-L2" -> "MP2"; "audio/opus" -> "Opus"
        else -> m?.substringAfter('/')
    }

    /** Call about once a second while playing. */
    fun describe(player: ExoPlayer): String {
        val now = System.currentTimeMillis()
        if (lastTick != 0L && now > lastTick) measured = frames.getAndSet(0) * 1000f / (now - lastTick) else frames.set(0)
        lastTick = now
        val v = player.videoFormat; val a = player.audioFormat
        val parts = mutableListOf<String>()
        if (v != null && v.width > 0 && v.height > 0) parts += "${v.width}×${v.height}"
        val reported = v?.frameRate?.takeIf { it > 0f }
        when {
            measured >= 1f && reported != null -> parts += "%.0f fps measured (%.0f reported)".format(measured, reported)
            measured >= 1f -> parts += "%.0f fps measured".format(measured)
            reported != null -> parts += "%.0f fps reported".format(reported)
        }
        v?.let {
            parts += listOfNotNull(name(it.sampleMimeType), when (it.colorInfo?.colorTransfer) {
                C.COLOR_TRANSFER_ST2084 -> "HDR10"; C.COLOR_TRANSFER_HLG -> "HLG"; else -> null }).joinToString(" ")
            if (it.bitrate > 0) parts += "%.1f Mbps".format(it.bitrate / 1e6)
        }
        a?.let { parts += listOfNotNull(name(it.sampleMimeType), when (it.channelCount) { 6 -> "5.1"; 2 -> "2.0"; 1 -> "mono"; in 3..Int.MAX_VALUE -> "${it.channelCount}ch"; else -> null }).joinToString(" ") }
        if (dropped > 0) parts += "$dropped dropped"
        parts += "buffer ${player.totalBufferedDuration / 1000}s"
        return parts.filter { it.isNotBlank() }.joinToString("  |  ")
    }
}
