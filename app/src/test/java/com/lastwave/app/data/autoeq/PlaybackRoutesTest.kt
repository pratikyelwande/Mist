package com.lastwave.app.data.autoeq

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackRoutesTest {
    private val buds = Endpoint(5, OutputDevice("bt:#1", "Earbuds"), "bt:earbuds")
    private val speaker = Endpoint(2, OutputDevice("speaker", "Phone speaker"))
    private val all = listOf(buds, speaker)

    @Test fun activeTrackWinsOverAnticipatedBluetoothAndConnectionOrder() {
        val route = resolveRoute(listOf(speaker), listOf(buds), all)
        assertThat(route.output).isEqualTo(speaker.device)
        assertThat(route.anticipated).isFalse()
        assertThat(resolveRoute(emptyList(), listOf(buds), all).anticipated).isTrue()
        assertThat(resolveRoute(emptyList(), emptyList(), all).output).isNull()
    }

    @Test fun duplicateOutputsAndUnavailableIdentitiesRequireManualSelection() {
        assertThat(resolveRoute(all, listOf(speaker), all).ambiguous).isTrue()
        assertThat(resolveRoute(listOf(buds), emptyList(), all + buds.copy(port = 8)).ambiguous).isTrue()
        val other = buds.copy(port = 6, device = buds.device.copy(key = "bt:#2"))
        val route = resolveRoute(listOf(buds), emptyList(), all + other)
        assertThat(route.output).isEqualTo(buds.device)
        assertThat(route.legacyKey).isNull()
    }

    @Test fun changingRateOrConnectingAnotherDeviceKeepsManualOverride() {
        val a = resolveRoute(listOf(buds), emptyList(), all)
        val override = Session(route = a, manual = "Gym")
        assertThat(override.routed(a.copy(rate = 96000)).manual).isEqualTo("Gym")
        assertThat(override.routed(resolveRoute(listOf(speaker), emptyList(), all)).manual).isNull()
    }

    @Test fun idleFallbackKeepsOverrideOnlyWhileTheSamePortIsConnected() {
        val playing = resolveRoute(listOf(buds), emptyList(), all)
        val paused = resolveRoute(emptyList(), emptyList(), all, playing)
        assertThat(paused.anticipated).isTrue()
        assertThat(Session(route = playing, manual = "Night").routed(paused).manual).isEqualTo("Night")
        assertThat(resolveRoute(emptyList(), emptyList(), listOf(speaker), paused).output).isNull()
        assertThat(resolveRoute(emptyList(), emptyList(), listOf(buds.copy(port = 7)), paused).output).isNull()
    }

    @Test fun rapidEventsDebounceAndDiscardReadsInvalidatedWhileResolving() = runTest {
        val seen = mutableListOf<Int>()
        var reads = 0
        lateinit var refresh: RouteRefresh<Int>
        refresh = RouteRefresh(backgroundScope, {
            reads++
            if (reads == 1) refresh.request()
            reads
        }, { seen.add(it) })
        repeat(4) {
            refresh.request()
            advanceTimeBy(50)
        }
        assertThat(reads).isEqualTo(0)
        advanceTimeBy(200)
        assertThat(seen).isEmpty()
        advanceTimeBy(200)
        runCurrent()
        assertThat(seen).containsExactly(2)
    }
}
