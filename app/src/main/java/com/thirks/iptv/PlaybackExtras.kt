package com.thirks.iptv

import android.content.Context
import android.media.AudioFormat
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

internal enum class AudioStrength { Off, Low, Medium, High }
internal enum class NightMode { Off, On, Scheduled }

internal data class AudioEnhancement(
    val voice: AudioStrength = AudioStrength.Off,
    val night: NightMode = NightMode.Off,
    val strength: AudioStrength = AudioStrength.Medium,
    val start: Int = 21 * 60,
    val end: Int = 7 * 60
) {
    fun save(ctx: Context) {
        ctx.getSharedPreferences("device_audio_effects", 0).edit()
            .putString("voice", voice.name).putString("night", night.name).putString("strength", strength.name)
            .putInt("start", start).putInt("end", end).apply()
    }
    companion object {
        fun load(ctx: Context): AudioEnhancement {
            val prefs = ctx.getSharedPreferences("device_audio_effects", 0)
            val start = prefs.getInt("start", 1260).coerceIn(0, 1439)
            val end = prefs.getInt("end", 420).coerceIn(0, 1439)
            return AudioEnhancement(
                AudioStrength.entries.firstOrNull { it.name == prefs.getString("voice", null) } ?: AudioStrength.Off,
                NightMode.entries.firstOrNull { it.name == prefs.getString("night", null) } ?: NightMode.Off,
                AudioStrength.entries.drop(1).firstOrNull { it.name == prefs.getString("strength", null) } ?: AudioStrength.Medium,
                if (start == end) 1260 else start, if (start == end) 420 else end
            )
        }
    }
}

internal data class NightWindow(val active: Boolean, val transition: Instant)
internal fun nightWindow(now: Instant, zone: ZoneId, start: Int, end: Int): NightWindow {
    val date = now.atZone(zone).toLocalDate()
    fun boundary(day: LocalDate, minute: Int): Instant {
        val local = day.atTime(LocalTime.of(minute / 60, minute % 60))
        val gap = zone.rules.getTransition(local)?.takeIf { it.isGap }
        return gap?.instant ?: local.atZone(zone).toInstant()
    }
    val changes = (-2L..2L).flatMap { day ->
        val on = date.plusDays(day)
        listOf(boundary(on, start) to true, boundary(on, end) to false)
    }.sortedBy { it.first }
    val active = changes.last { it.first <= now }.second
    return NightWindow(active, changes.first { it.first > now && it.second != active }.first)
}

internal data class NightOverride(val active: Boolean, val until: Instant)

internal fun stereoEffectRoute(encoding: Int, channelMask: Int, offload: Boolean, tunneling: Boolean) =
    encoding == AudioFormat.ENCODING_PCM_16BIT &&
        channelMask == AudioFormat.CHANNEL_OUT_STEREO && !offload && !tunneling

private class EffectControlLost : IllegalStateException()

/** Configures only the current stereo PCM session. Neither player nor AudioTrack is recreated. */
internal class SessionEnhancements {
    private var session = 0
    private var dynamics: StereoDynamics? = null
    private var equalizer: Equalizer? = null

    fun update(id: Int, voice: AudioStrength, night: AudioStrength): String {
        if (id != session || voice == AudioStrength.Off && night == AudioStrength.Off) release()
        if (voice == AudioStrength.Off && night == AudioStrength.Off) return "Off"
        if (id <= 0) return "Unavailable on this audio output"
        session = id
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val effect = dynamics ?: StereoDynamics(id).also { dynamics = it }
                effect.configure(voice, night)
                runCatching { equalizer?.release() }
                equalizer = null
                return "Active · stereo PCM"
            } catch (_: RuntimeException) {
                runCatching { dynamics?.close() }
                dynamics = null
            }
        }
        if (voice != AudioStrength.Off) {
            try {
                val effect = equalizer ?: Equalizer(0, id).also { equalizer = it }
                if (!effect.hasControl()) throw EffectControlLost()
                val level = voice.ordinal * 140
                for (index in 0 until effect.numberOfBands.toInt()) {
                    val band = index.toShort()
                    val speech = effect.getCenterFreq(band) in 700_000..4_000_000
                    val gain = if (speech) level else -voice.ordinal * 80
                    effect.setBandLevel(band, gain.coerceIn(effect.bandLevelRange[0].toInt(), effect.bandLevelRange[1].toInt()).toShort())
                }
                if (effect.setEnabled(true) == 0 && effect.enabled) {
                    return if (night == AudioStrength.Off) "Voice active · Equalizer" else "Voice active · Night unavailable"
                }
            } catch (_: RuntimeException) { /* A vendor may omit the effect. */ }
        }
        release()
        return "Audio effect unavailable on this device"
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= 28) runCatching { dynamics?.close() }
        runCatching { equalizer?.release() }
        dynamics = null
        equalizer = null
        session = 0
    }
}

@RequiresApi(28)
private class StereoDynamics(session: Int) {
    private val effect = DynamicsProcessing(0, session,
        DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            2, true, 4, true, 3, false, 0, true).setPreferredFrameDuration(10f).build())

    fun configure(voice: AudioStrength, night: AudioStrength) {
        if (!effect.hasControl() || effect.channelCount != 2) throw EffectControlLost()
        val gain = voice.ordinal.toFloat()
        val strength = night.ordinal.toFloat()
        effect.setInputGainAllChannelsTo(-gain)
        for (channel in 0..1) {
            listOf(180f, 700f, 3800f, 20_000f).forEachIndexed { band, cutoff ->
                effect.setPreEqBandByChannelIndex(channel, band,
                    DynamicsProcessing.EqBand(voice != AudioStrength.Off, cutoff, if (band == 2) 1.4f * gain else -0.5f * gain))
            }
            listOf(220f, 4200f, 20_000f).forEachIndexed { band, cutoff ->
                effect.setMbcBandByChannelIndex(channel, band,
                    DynamicsProcessing.MbcBand(night != AudioStrength.Off, cutoff,
                        8f, 125f, 1.3f + strength * .8f, -13f - 4f * strength, 6f,
                        -85f, 1f, 0f, strength * 1.3f))
            }
            effect.setLimiterByChannelIndex(channel,
                DynamicsProcessing.Limiter(true, night != AudioStrength.Off || voice != AudioStrength.Off,
                    0, 1f, 70f, 20f, -2f, 0f))
        }
        if (effect.setEnabled(true) != 0 || !effect.enabled) throw EffectControlLost()
    }

    fun close() = effect.release()
}

internal val sleepMinutes = listOf(15, 30, 45, 60, 90, 120)

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SleepTimerDialog(label: String, vod: Boolean, close: () -> Unit, select: (Int?) -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("Sleep timer") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(label)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DetailCommand({ select(0) }) { Text("Off") }
                sleepMinutes.forEach { minutes -> DetailCommand({ select(minutes) }) { Text("$minutes min") } }
                if (vod) DetailCommand({ select(null) }) { Text("End of current movie or episode") }
            }
        }
    }, confirmButton = { DetailCommand(close) { Text("Close") } })
}

private fun timeLabel(minutes: Int) = "%02d:%02d".format(Locale.ROOT, minutes / 60, minutes % 60)

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun AudioEnhancementDialog(
    settings: AudioEnhancement, status: String, active: Boolean, close: () -> Unit,
    change: (AudioEnhancement) -> Unit, overrideNight: (Boolean) -> Unit,
    sonos: SonosLink?, sonosStatus: String, openSonos: () -> Unit
) {
    AlertDialog(onDismissRequest = close, title = { Text("Audio enhancement") }, text = {
        Column(Modifier.heightIn(max = 370.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(status)
            Text("Voice enhancement")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AudioStrength.entries.forEach { value ->
                    DetailCommand({ change(settings.copy(voice = value)) }, selected = value == settings.voice) { Text(value.name) }
                }
            }
            Text("Night mode")
            DetailCommand(openSonos) { Text(sonos?.let { "Sonos · ${it.name}" } ?: "Link Sonos soundbar") }
            if (sonos != null) {
                Text("Night mode uses the linked soundbar.")
                if (sonosStatus.isNotBlank()) Text(sonosStatus)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                NightMode.entries.forEach { value ->
                    DetailCommand({ change(settings.copy(night = value)) }, selected = value == settings.night) { Text(value.name) }
                }
            }
            if (settings.night != NightMode.Off && sonos == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AudioStrength.entries.drop(1).forEach { value ->
                    DetailCommand({ change(settings.copy(strength = value)) }, selected = value == settings.strength) { Text(value.name) }
                }
            }
            if (settings.night == NightMode.Scheduled) {
                listOf(true, false).forEach { start ->
                    val time = if (start) settings.start else settings.end
                    fun adjust(amount: Int) {
                        val updated = (time + amount + 1440) % 1440
                        val next = if (start) settings.copy(start = updated) else settings.copy(end = updated)
                        if (next.start != next.end) change(next)
                    }
                    Text((if (start) "Starts " else "Ends ") + timeLabel(time))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        DetailCommand({ adjust(-60) }) { Text("−1 hour") }
                        DetailCommand({ adjust(60) }) { Text("+1 hour") }
                        DetailCommand({ adjust(-15) }) { Text("−15 min") }
                        DetailCommand({ adjust(15) }) { Text("+15 min") }
                    }
                }
                DetailCommand({ overrideNight(!active) }) { Text(if (active) "Turn off until next transition" else "Turn on until next transition") }
            }
        }
    }, confirmButton = { DetailCommand(close) { Text("Done") } })
}

internal val safeStereoEffectSources = setOf(
    "audio/raw", "audio/mp4a-latm", "audio/mpeg", "audio/opus", "audio/vorbis", "audio/flac", "audio/alac"
)

/** Recompute on clock changes and at scheduled boundaries, without background wakeups. */
@Composable internal fun rememberNightTime(settings: AudioEnhancement, observing: Boolean): Pair<Instant, NightWindow> {
    val context = androidx.compose.ui.platform.LocalContext.current
    val revision = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.DisposableEffect(context, observing, settings.night) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: android.content.Intent) { revision.intValue++ }
        }
        val active = observing && settings.night == NightMode.Scheduled
        if (active) {
            val filter = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_TIME_CHANGED)
                addAction(android.content.Intent.ACTION_TIMEZONE_CHANGED)
                addAction(android.content.Intent.ACTION_DATE_CHANGED)
                addAction(android.content.Intent.ACTION_SCREEN_ON)
            }
            androidx.core.content.ContextCompat.registerReceiver(context, receiver, filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        onDispose { if (active) context.unregisterReceiver(receiver) }
    }
    fun sample(): Pair<Instant, NightWindow> {
        val now = Instant.now()
        return now to nightWindow(now, ZoneId.systemDefault(), settings.start, settings.end)
    }
    return androidx.compose.runtime.key(settings, observing, revision.intValue) {
        androidx.compose.runtime.produceState(androidx.compose.runtime.remember { sample() }) {
            if (observing && settings.night == NightMode.Scheduled) while (true) {
                val current = sample()
                value = current
                val wait = java.time.Duration.between(current.first, current.second.transition).toMillis()
                kotlinx.coroutines.delay(wait.coerceAtLeast(1L))
            }
        }.value
    }
}
