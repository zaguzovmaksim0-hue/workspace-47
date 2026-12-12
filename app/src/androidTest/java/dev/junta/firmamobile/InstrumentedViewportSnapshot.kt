package dev.junta.firmamobile

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.view.WindowManager
import androidx.annotation.RequiresApi

/** A wm readback can succeed before the next test actually sees the restored display. */
@RequiresApi(30)
internal class InstrumentedViewportSnapshot(private val context: Context) {
    private val windows = checkNotNull(context.getSystemService(WindowManager::class.java))
    private val original = Configuration(context.resources.configuration)
    private val bounds = Rect(windows.maximumWindowMetrics.bounds)

    fun isRestored(): Boolean {
        val current = context.resources.configuration
        return current.fontScale == original.fontScale &&
            current.orientation == original.orientation &&
            current.screenWidthDp == original.screenWidthDp &&
            current.screenHeightDp == original.screenHeightDp &&
            current.densityDpi == original.densityDpi &&
            windows.maximumWindowMetrics.bounds == bounds
    }
}
