package com.shilapi.xcertplay

import com.shilapi.xcertplay.glance.CarPlayGlance
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class HudFrameTest {
    @Test fun routeAndMusicClearIndependently() {
        val turn = CarPlayGlance.Snapshot(connected = true, maneuverType = 1, distanceMeters = 125,
            road = "Lake Road", song = "Track", playing = true)
        val guidance = HudFrame.from(turn)!!
        assertNotNull(guidance.arrow)
        assertEquals(125, guidance.distance)
        assertEquals("Lake Road", guidance.road)
        assertEquals("", HudFrame.from(turn.copy(playing = false))!!.song)
        val music = HudFrame.from(turn.copy(maneuverType = null))!!
        assertEquals(HudFrame(null, 0, "", "Track"), music)
        assertNull(HudFrame.from(turn.copy(connected = false)))
        assertNull(HudFrame.from(turn.copy(maneuverType = null, playing = false)))
    }
}
