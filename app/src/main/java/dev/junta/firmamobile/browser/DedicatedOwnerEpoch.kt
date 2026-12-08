package dev.junta.firmamobile.browser

import android.webkit.WebView
import java.util.concurrent.atomic.AtomicLong

/** A single observation of the exact view and its navigation generation. */
internal data class DedicatedOwnerBinding(
    val owner: WebView,
    val epoch: Long,
    val lease: Any = owner,
)

/**
 * The UI is the sole writer. The lock makes owner and epoch a linearizable pair
 * for Chromium IO readers; no Compose state or WebView method is read on IO.
 */
internal class DedicatedOwnerEpoch : () -> Long {
    private val epoch = AtomicLong(0L)
    private var owner: WebView? = null
    private var lease = Any()

    override fun invoke(): Long = epoch.get()

    @Synchronized
    fun bind(view: WebView?) {
        if (owner !== view) {
            owner = view
            lease = Any()
        }
    }

    @Synchronized
    fun advance(mirror: (Long) -> Unit = {}): Long {
        check(epoch.get() != Long.MAX_VALUE)
        return epoch.incrementAndGet().also(mirror)
    }

    @Synchronized
    fun current(view: WebView, isTop: () -> Boolean): DedicatedOwnerBinding? =
        if (owner === view && isTop()) DedicatedOwnerBinding(view, epoch.get(), lease) else null
}
