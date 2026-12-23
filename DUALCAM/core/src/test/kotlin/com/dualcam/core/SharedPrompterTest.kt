package com.dualcam.core

import com.dualcam.core.prompter.AutoScroller
import com.dualcam.core.prompter.CursorSource
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.PromptCursor
import com.dualcam.core.prompter.SharedPrompter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SharedPrompterTest {
    private var now = 1_000L
    private val text = "One two three four five. Six seven eight nine ten. Eleven twelve thirteen fourteen fifteen."
    private val primary = SharedPrompter(DeviceRole.PRIMARY, { now })
    private val secondary = SharedPrompter(DeviceRole.SECONDARY, { now })
    private fun load() { assertTrue(primary.receive(secondary.activate("s1", "Demo", "en", text))) }
    private val p get() = primary.state.value.cursor
    private val s get() = secondary.state.value.cursor

    @Test fun `voice updates travel to the primary`() {
        load()
        assertTrue(primary.receive(secondary.move(7, CursorSource.VOICE)!!))
        assertEquals(7, p.tokenIndex)
        assertEquals(1, p.sentenceIndex)
    }

    @Test fun `old and repeated positions are ignored`() {
        load()
        val a = secondary.move(3, CursorSource.VOICE)!!
        val b = secondary.move(5, CursorSource.VOICE)!!
        assertTrue(primary.receive(b))
        assertFalse(primary.receive(a))
        assertFalse(primary.receive(b))
        assertEquals(5, p.tokenIndex)
    }

    @Test fun `a manual correction holds voice back and voice then continues from there`() {
        load()
        primary.receive(secondary.move(3, CursorSource.VOICE)!!)
        assertTrue(secondary.receive(primary.move(10, CursorSource.MANUAL)!!))
        assertNull("voice must wait", secondary.move(4, CursorSource.VOICE))
        now += 2_000
        assertTrue(primary.receive(secondary.move(11, CursorSource.VOICE)!!))
        assertEquals(p, s)
        assertEquals(11, p.tokenIndex)
    }

    @Test fun `simultaneous takeovers converge on the same position`() {
        load()
        val fromPrimary = primary.move(12, CursorSource.MANUAL)!!
        val fromSecondary = secondary.move(2, CursorSource.MANUAL)!!
        primary.receive(fromSecondary); secondary.receive(fromPrimary)
        assertEquals(p, s)
        assertEquals("the primary wins a tie", 12, p.tokenIndex)
    }

    @Test fun `random interleavings with delays always converge`() {
        repeat(300) { seed ->
            val r = Random(seed)
            var t = 0L
            val a = SharedPrompter(DeviceRole.PRIMARY, { t }); val b = SharedPrompter(DeviceRole.SECONDARY, { t })
            a.receive(b.activate("s", "t", "en", text))
            val toA = ArrayDeque<PromptCursor>(); val toB = ArrayDeque<PromptCursor>()
            repeat(80) {
                t += r.nextLong(0, 900)
                when (r.nextInt(6)) {
                    0 -> a.move(r.nextInt(15), CursorSource.MANUAL)?.let(toB::addLast)
                    1 -> b.move(r.nextInt(15), CursorSource.MANUAL)?.let(toA::addLast)
                    2 -> b.move(r.nextInt(15), CursorSource.VOICE)?.let(toA::addLast)
                    3 -> a.move(r.nextInt(15), CursorSource.AUTO)?.let(toB::addLast)
                    4 -> toA.removeFirstOrNull()?.let(a::receive)
                    else -> toB.removeFirstOrNull()?.let(b::receive)
                }
            }
            toA.forEach(a::receive); toB.forEach(b::receive)
            assertEquals("seed $seed", a.state.value.cursor, b.state.value.cursor)
        }
    }

    @Test fun `cursor for another script version is rejected`() {
        load()
        val old = secondary.move(4, CursorSource.VOICE)!!
        primary.activate("s1", "Demo", "en", "$text Sixteen.")
        assertFalse(primary.receive(old))
    }

    @Test fun `editing the active script keeps the position and a new script starts at the top`() {
        load()
        secondary.move(8, CursorSource.MANUAL)
        secondary.activate("s1", "Demo", "en", text.replace("fifteen", "end"))
        assertEquals(8, s.tokenIndex)
        secondary.activate("s2", "Other", "en", text)
        assertEquals(0, s.tokenIndex)
    }

    @Test fun `script versions resolve in both directions`() {
        load()
        val fromPrimary = primary.activate("p", "P", "en", "Primary text.")
        assertFalse("older version refused", primary.receive(secondary.state.value.script!!))
        assertTrue(secondary.receive(fromPrimary))
        assertEquals(primary.state.value.script, secondary.state.value.script)
    }

    @Test fun `out of range positions are rejected`() {
        load()
        val c = secondary.move(2, CursorSource.VOICE)!!
        assertFalse(primary.receive(c.copy(tokenIndex = 999, epoch = 99)))
        assertNotNull(secondary.move(999, CursorSource.MANUAL)) // clamped locally
        assertEquals(15, s.tokenIndex)
    }

    @Test fun `auto scroll keeps the requested speed`() {
        val a = AutoScroller()
        var words = 0
        for (t in 0L..60_000L step 100) words += a.advance(t, 150)
        assertTrue("$words", words in 149..150)
        assertTrue("no leap after a suspension", a.advance(600_000, 150) <= 3)
    }
}
