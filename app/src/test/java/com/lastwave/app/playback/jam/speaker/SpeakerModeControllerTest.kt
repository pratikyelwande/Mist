package com.lastwave.app.playback.jam.speaker

import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerModeControllerTest {
    @Test fun openingAndDismissingSetupDoesNotCreateARoom() {
        val controller = SpeakerModeController { error("Setup must wait for Host or Join") }
        controller.open()
        assertEquals(SpeakerModeController.State(expanded = true), controller.state.value)
        controller.minimize()
        assertEquals(SpeakerModeController.State(), controller.state.value)
    }

    @Test fun reopeningAMinimizedRoomKeepsItsSessionUntilLeave() {
        val session = mockk<SpeakerSession>(relaxUnitFun = true)
        val controller = SpeakerModeController { session }
        controller.open()
        controller.start(host = true, nearby = false, online = false, name = "Host")
        controller.minimize()
        assertEquals(SpeakerModeController.State(session, expanded = false), controller.state.value)
        controller.open()
        assertEquals(SpeakerModeController.State(session, expanded = true), controller.state.value)
        verify(exactly = 1) { session.start(true, false, false, "Host") }
        verify(exactly = 0) { session.close() }
        controller.leave()
        assertEquals(SpeakerModeController.State(), controller.state.value)
        verify(exactly = 1) { session.close() }
    }

    @Test fun backToSetupClosesTheOldSessionAndKeepsSetupVisible() {
        val session = mockk<SpeakerSession>(relaxUnitFun = true)
        val controller = SpeakerModeController { session }
        controller.open()
        controller.start(host = false, nearby = true, online = true, name = "Guest")
        controller.leave(backToSetup = true)
        verify(exactly = 1) { session.close() }
        assertEquals(SpeakerModeController.State(expanded = true), controller.state.value)
    }
}
