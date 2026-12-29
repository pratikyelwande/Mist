package com.lastwave.app.data.travel

import java.util.concurrent.atomic.AtomicReference

/**
 * Tracks the currently active Travel Mode asset so expiry cleanup never deletes
 * a file out from under ExoPlayer mid-song. Decoupled from MusicPlayer's
 * constructor so existing player unit tests remain unchanged.
 */
object TravelPlaybackLease {
    private val activeAssetId = AtomicReference<String?>(null)

    @Volatile
    private var onReleasedListener: ((String) -> Unit)? = null

    fun setReleaseListener(listener: ((String) -> Unit)?) {
        onReleasedListener = listener
    }

    fun setActiveAsset(assetId: String?) {
        val previous = activeAssetId.getAndSet(assetId)
        if (previous != null && previous != assetId) {
            onReleasedListener?.invoke(previous)
        }
    }

    fun isInUse(assetId: String): Boolean = activeAssetId.get() == assetId

    fun clearForTest() {
        activeAssetId.set(null)
        onReleasedListener = null
    }
}
