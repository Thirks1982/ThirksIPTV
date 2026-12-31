package com.thirks.iptv

import android.media.AudioFormat
import androidx.media3.common.MimeTypes
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PlaybackExtrasTest {
    @Test fun sonosTriesTheNextCandidateAfterFailedReadOnlyVerification() {
        val tried = mutableListOf<String>()
        val selected = firstVerifiedSonosRoute(listOf("unreachable", "verified", "unused")) { route ->
            tried += route
            check(route == "verified")
            route
        }
        assertEquals("verified", selected)
        assertEquals(listOf("unreachable", "verified"), tried)
    }

    @Test fun directSonosRouteRequiresTheSoundbarOnTheLocalSubnet() {
        fun address(last: Int) = byteArrayOf(192.toByte(), 168.toByte(), 0, last.toByte())
        assertTrue(sameIpv4Subnet(address(2), address(250), 24))
        assertFalse(sameIpv4Subnet(address(2), address(250), 25))
        assertFalse(sameIpv4Subnet(address(2), address(250), 0))
        assertTrue(sameIpv4Subnet(address(250), address(250), 32))
    }

    @Test fun sonosAllowlistOnlyAcceptsPrivateLiteralAddresses() {
        assertEquals("192.168.0.12", sonosLanAddress(" 192.168.0.12 "))
        assertEquals("172.31.2.4", sonosLanAddress("172.31.2.4"))
        assertEquals("10.1.2.3", sonosLanAddress("10.1.2.3"))
        listOf("172.32.0.1", "127.0.0.1", "169.254.169.254", "8.8.8.8", "192.168.1.300",
            "192.168.01.2", "speaker.local", "192.168.1.4:1400").forEach { assertNull(sonosLanAddress(it)) }
    }

    @Test fun overnightNightModeUsesLocalBoundaries() {
        val london = ZoneId.of("Europe/London")
        fun window(value: String) = nightWindow(Instant.parse(value), london, 21 * 60, 7 * 60)
        assertFalse(window("2026-07-01T19:59:59Z").active)
        assertEquals(Instant.parse("2026-07-01T20:00:00Z"), window("2026-07-01T19:59:59Z").transition)
        assertTrue(window("2026-07-01T20:00:00Z").active)
        assertTrue(window("2026-07-02T05:59:59Z").active)
        assertFalse(window("2026-07-02T06:00:00Z").active)
        val sameInstant = Instant.parse("2026-07-02T05:00:00Z")
        assertFalse(nightWindow(sameInstant, ZoneId.of("Asia/Tokyo"), 1260, 420).active)
    }

    @Test fun nightModeUsesFirstValidInstantAcrossDstGapAndOverlap() {
        val london = ZoneId.of("Europe/London")
        assertEquals(Instant.parse("2026-03-29T01:00:00Z"),
            nightWindow(Instant.parse("2026-03-29T00:45:00Z"), london, 90, 420).transition)
        val repeat = nightWindow(Instant.parse("2026-10-25T01:15:00Z"), london, 90, 420)
        assertTrue(repeat.active)
        assertEquals(Instant.parse("2026-10-25T07:00:00Z"), repeat.transition)
    }

    @Test fun effectsRejectEncodedOffloadedAndMultichannelOutput() {
        assertTrue(stereoEffectRoute(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_STEREO, false, false))
        assertFalse(stereoEffectRoute(AudioFormat.ENCODING_E_AC3, AudioFormat.CHANNEL_OUT_STEREO, false, false))
        assertFalse(stereoEffectRoute(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_5POINT1, false, false))
        assertFalse(stereoEffectRoute(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_STEREO, true, false))
        assertFalse(stereoEffectRoute(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_STEREO, false, true))
    }

    @Test fun acceptsOnlySupportedCaptionFormatsAndHttpsLinks() {
        assertEquals(MimeTypes.TEXT_VTT, captionMime("\uFEFFWEBVTT\n\n"))
        assertEquals(MimeTypes.APPLICATION_SUBRIP, captionMime("1\r\n00:00:01,000 --> 00:00:02,000\r\nDialogue"))
        assertNull(captionMime("<html>login</html>"))
        assertFalse(safeCaptionUrl("http://example.invalid/captions.vtt"))
        assertFalse(safeCaptionUrl("file:///local.vtt"))
        assertFalse(safeCaptionUrl("https://user:secret@example.invalid/captions.vtt"))
        assertTrue(safeCaptionUrl("https://example.invalid/captions.vtt"))
    }

    @Test fun reminderAllowsDelayButSuppressesExpiredProgrammes() {
        val reminder = GuideReminder("id", "Channel", "Programme", 3_600_000L, 4_200_000L, 15)
        assertFalse(GuideReminders.deliveryDue(reminder, 2_699_999L))
        assertTrue(GuideReminders.deliveryDue(reminder, 3_550_000L))
        assertTrue(GuideReminders.deliveryDue(reminder, 3_660_000L))
        assertFalse(GuideReminders.deliveryDue(reminder, 4_000_000L))
    }

    @Test fun sideBarsRequireBothDarkEdgesAndAnIlluminatedInterior() {
        val width = 64
        val height = 36
        val pixels = IntArray(width * height) { i -> if (i % width in 8..55) 0xffffff else 0 }
        assertTrue(hasEmbeddedSideBars(pixels, width, height))
        assertFalse(hasEmbeddedSideBars(IntArray(width * height), width, height))
        assertFalse(hasEmbeddedSideBars(IntArray(width * height) { 0xffffff }, width, height))
        assertFalse(hasEmbeddedSideBars(IntArray(width * height) { if (it % width >= 8) 0xffffff else 0 }, width, height))
    }
}
