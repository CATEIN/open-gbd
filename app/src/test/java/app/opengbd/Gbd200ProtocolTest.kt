package app.opengbd

import app.opengbd.data.WatchCategory
import app.opengbd.watch.Gbd200Protocol
import app.opengbd.watch.Gbd200Protocol.BasicSettings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class Gbd200ProtocolTest {

    private val time = LocalDateTime.of(2026, 10, 30, 18, 5, 9)

    private fun decoded(alert: Boolean = true, delete: Boolean = false, message: String = "Hello") =
        Gbd200Protocol.xor(
            Gbd200Protocol.encodeNotification(
                id = 0x04030201, alert = alert, category = WatchCategory.Email, time = time,
                sender = "Gmail", title = "Alice", subtitle = "", message = message, delete = delete,
            ),
        )

    @Test
    fun notificationHeader() {
        val p = decoded()
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), p.copyOfRange(0, 4))
        assertEquals(0x00, p[4].toInt())
        assertEquals(0x01, p[5].toInt())
        assertEquals(6, p[6].toInt())
        assertEquals("20261030T180509", p.copyOfRange(7, 22).decodeToString())
    }

    @Test
    fun silentAndDeleteFlags() {
        assertEquals(0x00, decoded(alert = false)[5].toInt())
        assertEquals(0x02, decoded(delete = true)[4].toInt())
    }

    @Test
    fun fieldsAreLengthPrefixedLittleEndian() {
        val p = decoded()
        var pos = 22
        val fields = (0 until 4).map {
            val len = (p[pos].toInt() and 0xFF) or ((p[pos + 1].toInt() and 0xFF) shl 8)
            p.copyOfRange(pos + 2, pos + 2 + len).decodeToString().also { pos += 2 + len }
        }
        assertEquals(listOf("Gmail", "Alice", "", "Hello"), fields)
        assertEquals(p.size, pos)
    }

    @Test
    fun longMessageFitsInOnePacket() {
        assertTrue(decoded(message = "x".repeat(1000)).size <= 250)
    }

    @Test
    fun truncationDoesNotSplitCharacters() {
        // "é" is 2 bytes; cutting at 3 bytes must back off to 2.
        assertEquals("é", Gbd200Protocol.truncateUtf8("éé", 3).decodeToString())
        assertEquals("👍", Gbd200Protocol.truncateUtf8("👍👍", 7).decodeToString())
    }

    @Test
    fun settingsRoundTripPreservesUnknownBytes() {
        val raw = byteArrayOf(0x13, 0x05, 0x00, 0x7A, 0x01, 0x00, 0x55, 0x00, 0x00, 0x00, 0x01, 0x33)
        val s = BasicSettings.decode(raw)!!
        assertTrue(s.is24h)
        assertTrue(s.autoLight == false) // bit 2 set = auto light off
        assertTrue(s.operatingSound)
        assertTrue(s.keyVibration)

        val off = s.copy(keyVibration = false).applyTo(raw)
        assertEquals(0, off[10].toInt())
        // Everything else unchanged.
        assertArrayEquals(raw.copyOfRange(0, 10), off.copyOfRange(0, 10))
        assertEquals(raw[11], off[11])

        val again = BasicSettings.decode(off)!!
        assertFalse(again.keyVibration)
        assertArrayEquals(raw, again.copy(keyVibration = true).applyTo(off))
    }

    @Test
    fun settingsRejectsOtherPackets() {
        assertNull(BasicSettings.decode(byteArrayOf(0x11, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)))
    }

    // Read from a real GBD-200: alarm 1 on at 05:55, alarm 2 off at 20:40.
    private val raw15 = Gbd200Protocol.parseHex("15 40 00 05 37")!!
    private val raw16 = Gbd200Protocol.parseHex("16 00 00 14 28 00 00 00 00 00 00 00 00 00 00 00 00")!!

    @Test
    fun decodesRealAlarms() {
        val alarms = Gbd200Protocol.decodeAlarms(raw15, raw16)!!
        assertEquals(4, alarms.size)
        assertEquals(Gbd200Protocol.Alarm(5, 55, Gbd200Protocol.AlarmMode.On), alarms[0])
        assertEquals(Gbd200Protocol.Alarm(20, 40, Gbd200Protocol.AlarmMode.Off), alarms[1])
    }

    @Test
    fun alarmRoundTripChangesOnlyItsBytes() {
        val alarms = Gbd200Protocol.decodeAlarms(raw15, raw16)!!
        val (same15, same16) = Gbd200Protocol.encodeAlarms(alarms, raw15, raw16)
        assertArrayEquals(raw15, same15)
        assertArrayEquals(raw16, same16)

        val edited = alarms.toMutableList()
        edited[1] = Gbd200Protocol.Alarm(7, 30, Gbd200Protocol.AlarmMode.Snooze)
        val (new15, new16) = Gbd200Protocol.encodeAlarms(edited, raw15, raw16)
        assertArrayEquals(raw15, new15)
        assertArrayEquals(Gbd200Protocol.parseHex("16 50 00 07 1E 00 00 00 00 00 00 00 00 00 00 00 00"), new16)
        assertEquals(edited, Gbd200Protocol.decodeAlarms(new15, new16))
    }

    @Test
    fun alarmOffClearsOnlyAlarmFlags() {
        val raw = Gbd200Protocol.parseHex("15 D3 07 05 37")!! // other flag bits set
        val alarms = Gbd200Protocol.decodeAlarms(raw, raw16)!!
        assertEquals(Gbd200Protocol.AlarmMode.Snooze, alarms[0].mode)
        val off = Gbd200Protocol.encodeAlarms(alarms.toMutableList().also { it[0] = it[0].copy(mode = Gbd200Protocol.AlarmMode.Off) }, raw, raw16).first
        assertEquals(0x83, off[1].toInt() and 0xFF)
        assertEquals(0x07, off[2].toInt())
    }

    @Test
    fun currentTimeUsesSundayZero() {
        // 2026-11-01 was a Sunday.
        val sunday = Gbd200Protocol.encodeCurrentTime(LocalDateTime.of(2026, 11, 1, 17, 5, 9))
        assertArrayEquals(Gbd200Protocol.parseHex("09 EA 07 0B 01 11 05 09 00 00 01"), sunday)
        val monday = Gbd200Protocol.encodeCurrentTime(LocalDateTime.of(2026, 11, 2, 0, 0, 0))
        assertEquals(1, monday[8].toInt())
    }

    @Test
    fun currentTimeCarriesTheFractionIn256ths() {
        val half = LocalDateTime.of(2026, 11, 2, 0, 0, 0, 500_000_000)
        assertEquals(128, Gbd200Protocol.encodeCurrentTime(half)[9].toInt() and 0xFF)
        val almost = LocalDateTime.of(2026, 11, 2, 0, 0, 0, 999_999_999)
        assertEquals(255, Gbd200Protocol.encodeCurrentTime(almost)[9].toInt() and 0xFF)
    }

    @Test
    fun tickError() {
        assertEquals("on target", 0L, Gbd200Protocol.tickError(10_020, 0))
        assertEquals("late", 50L, Gbd200Protocol.tickError(10_070, 0))
        assertEquals("early, across the second", -30L, Gbd200Protocol.tickError(9_990, 0))
        assertEquals("a +300 ms offset ticks at .700", 0L, Gbd200Protocol.tickError(9_720, 300))
        assertEquals("a negative offset", 0L, Gbd200Protocol.tickError(10_320, -300))
    }

    @Test
    fun alertConfig() {
        assertArrayEquals(Gbd200Protocol.parseHex("4205FF1F0000"), Gbd200Protocol.encodeAlertConfig(beep = true, vibrate = false))
        assertArrayEquals(Gbd200Protocol.parseHex("42050000FF1F"), Gbd200Protocol.encodeAlertConfig(beep = false, vibrate = true))
        assertArrayEquals(Gbd200Protocol.parseHex("4205FF1FFF1F"), Gbd200Protocol.encodeAlertConfig(beep = true, vibrate = true))
    }

    @Test
    fun parseHex() {
        assertArrayEquals(byteArrayOf(0x13, 0x0A), Gbd200Protocol.parseHex("0x13 0a"))
        assertArrayEquals(byteArrayOf(0x13, 0x0A), Gbd200Protocol.parseHex("130A"))
        assertNull(Gbd200Protocol.parseHex("13 0"))
        assertNull(Gbd200Protocol.parseHex("zz"))
    }

    @Test
    fun fitLineKeepsWholeWords() {
        assertEquals("Hey are you", Gbd200Protocol.fitLine("Hey are you coming to dinner tonight?"))
        assertEquals("Short", Gbd200Protocol.fitLine("  Short  "))
        assertEquals("exactly sixteen!", Gbd200Protocol.fitLine("exactly sixteen! and more"))
        assertEquals("", Gbd200Protocol.fitLine("   "))
    }

    @Test
    fun fitLineCutsALongFirstWord() =
        assertEquals("abcdefghijklmnop", Gbd200Protocol.fitLine("abcdefghijklmnopqrstuvwxyz rest"))

    @Test
    fun namePreviewPutsTheNameOnTop() {
        val f = Gbd200Protocol.notificationFields("Messages", "Alex", "", "Hey are you coming to dinner?", namePreview = true)
        assertEquals(Gbd200Protocol.Fields("Alex", "Hey are you", "Messages", "Hey are you coming to dinner?"), f)
    }

    @Test
    fun oldLayoutWhenOffOrMissingText() {
        assertEquals(
            Gbd200Protocol.Fields("Messages", "Alex", "", "Hi"),
            Gbd200Protocol.notificationFields("Messages", "Alex", "", "Hi", namePreview = false),
        )
        assertEquals(
            Gbd200Protocol.Fields("Clock", "", "", "Timer done"),
            Gbd200Protocol.notificationFields("Clock", "", "", "Timer done", namePreview = true),
        )
    }
}
