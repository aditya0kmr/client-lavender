package com.lavender.client

import com.lavender.client.media.SpectraPlaybackPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpectraPlaybackPolicyTest {
    @Test
    fun pauses3dViewportOnlyWhenMediaActiveAndVideoPlaying() {
        assertTrue(SpectraPlaybackPolicy.shouldPause3dViewport(isMediaPanelActive = true, isVideoPlaying = true))
        assertFalse(SpectraPlaybackPolicy.shouldPause3dViewport(isMediaPanelActive = true, isVideoPlaying = false))
        assertFalse(SpectraPlaybackPolicy.shouldPause3dViewport(isMediaPanelActive = false, isVideoPlaying = true))
        assertFalse(SpectraPlaybackPolicy.shouldPause3dViewport(isMediaPanelActive = false, isVideoPlaying = false))
    }
}
