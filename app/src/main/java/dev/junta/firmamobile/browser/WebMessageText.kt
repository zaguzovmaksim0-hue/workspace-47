package dev.junta.firmamobile.browser

import androidx.webkit.WebMessageCompat

internal fun WebMessageCompat.stringDataOrNull(): String? =
    if (type == WebMessageCompat.TYPE_STRING) data else null
