package com.lastwave.app.data.autoeq

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.lastwave.app.playback.InternalDirectOutput
import java.lang.ref.WeakReference
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaybackRoute(
    val output: OutputDevice? = null,
    val ambiguous: Boolean = false,
    val anticipated: Boolean = false,
    val legacyKey: String? = null,
    val ports: Set<Int> = emptySet(),
    val rate: Int? = null,
    val encoding: Int? = null,
    val isCarMode: Boolean = false,
) {
    val identity get() = Triple(output?.key, ambiguous, ports)
    val dspRate get() = rate?.takeIf { it >= 8000 }?.toDouble() ?: PeqMath.DEFAULT_SAMPLE_RATE
}

internal data class Endpoint(val port: Int, val device: OutputDevice, val legacy: String = device.key)

internal fun resolveRoute(
    routed: List<Endpoint>,
    anticipated: List<Endpoint>,
    connected: List<Endpoint>,
    idleRoute: PlaybackRoute? = null,
): PlaybackRoute {
    // Pausing on older Android versions hides the route. Keep the last confirmed port
    // only while the very same device is still present.
    val outputs = routed.ifEmpty { anticipated }.ifEmpty {
        connected.filter { idleRoute != null && it.port in idleRoute.ports && it.device.key == idleRoute.output?.key }
    }
    val ports = outputs.map { it.port }.toSet()
    val only = outputs.singleOrNull()
    if (only == null || connected.count { it.device.key == only.device.key } > 1) {
        return PlaybackRoute(ambiguous = outputs.isNotEmpty(), ports = ports)
    }
    val legacy = only.legacy.takeIf { connected.count { other -> other.legacy == it } == 1 }
    return PlaybackRoute(only.device, anticipated = routed.isEmpty(), legacyKey = legacy, ports = ports)
}

/** A callback signals a change, never an authoritative route. Re-query after the burst settles. */
internal class RouteRefresh<T>(scope: CoroutineScope, read: () -> T, publish: (T) -> Unit) {
    private val revision = MutableStateFlow(0L)

    init {
        scope.launch {
            revision.collectLatest { generation ->
                delay(180)
                val next = read()
                if (generation == revision.value) publish(next)
            }
        }
    }

    fun request() = revision.update { it + 1 }
}

class PlaybackRoutes(
    context: Context,
    scope: CoroutineScope,
    private val internalOutput: InternalDirectOutput,
    publish: (PlaybackRoute) -> Unit,
) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val uiModeManager = context.getSystemService(UiModeManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    @Volatile private var live: Deck? = null
    private var last = PlaybackRoute()
    private val refresh = RouteRefresh(scope, ::read) { route ->
        last = route
        publish(route)
    }

    init {
        scope.launch { internalOutput.session.collect { refresh.request() } }
        scope.launch(Dispatchers.IO) {
            runCatching {
                manager?.registerAudioDeviceCallback(object : AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh.request()
                    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh.request()
                }, main)
            }
        }
    }

    /** A standby AudioTrack may be created several seconds before its deck is audible. */
    inner class Deck {
        @Volatile private var reference = WeakReference<AudioTrack>(null)
        val track get() = reference.get()
        private val listener = AudioRouting.OnRoutingChangedListener { source ->
            if (live === this && source === track) refresh.request()
        }

        fun attach(next: AudioTrack) {
            runCatching { track?.removeOnRoutingChangedListener(listener) }
            reference = WeakReference(next)
            runCatching { next.addOnRoutingChangedListener(listener, main) }
            if (live === this) refresh.request()
        }
    }

    fun follow(deck: Deck?) {
        live = deck
        refresh.request()
    }

    fun refresh() = refresh.request()

    private fun read(): PlaybackRoute = runCatching {
        val carMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        val connected = manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val direct = internalOutput.session.value
        if (direct != null) {
            val ids = internalOutput.routedIds(direct)
            val routed = connected.filter { it.id in ids }
            return@runCatching resolveRoute(routed.map(::endpoint), emptyList(), connected.map(::endpoint))
                .copy(rate = direct.deviceRateHz, isCarMode = carMode)
        }
        val track = live?.track?.takeIf {
            it.state == AudioTrack.STATE_INITIALIZED && it.playState == AudioTrack.PLAYSTATE_PLAYING
        }
        val actual = when {
            track == null -> emptyList()
            Build.VERSION.SDK_INT >= 36 -> track.routedDevices
            else -> listOfNotNull(track.routedDevice)
        }
        val expected = if (track == null && Build.VERSION.SDK_INT >= 33) {
            manager?.getAudioDevicesForAttributes(media).orEmpty()
        } else emptyList()
        resolveRoute(actual.map(::endpoint), expected.map(::endpoint), connected.map(::endpoint),
            idleRoute = last.takeIf { track == null })
            .copy(rate = track?.sampleRate, encoding = track?.audioFormat, isCarMode = carMode)
    }.getOrDefault(PlaybackRoute())

    private fun endpoint(info: AudioDeviceInfo): Endpoint {
        val name = info.productName?.toString()?.trim().orEmpty()
        val kind = when (info.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID -> "bt"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "usb"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_AUX_LINE -> "wired"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "speaker"
            else -> "other"
        }
        val label = when (kind) {
            "wired" -> "Wired audio"
            "speaker" -> "Phone speaker"
            else -> name.ifBlank { "Unknown output" }
        }
        val legacy = if (kind == "wired" || kind == "speaker") kind else "$kind:${name.lowercase()}"
        // USB card numbers and AudioDeviceInfo.id change on reconnect. Never persist either.
        val address = if (kind == "bt" && Build.VERSION.SDK_INT >= 28) runCatching { info.address }.getOrNull() else null
        val key = if (address.isNullOrBlank() || address == "02:00:00:00:00:00" || address == "00:00:00:00:00:00") legacy else {
            val token = MessageDigest.getInstance("SHA-256").digest(address.toByteArray())
            "bt:#" + token.take(12).joinToString("") { "%02x".format(it) }
        }
        return Endpoint(info.id, OutputDevice(key, label), legacy)
    }
}
