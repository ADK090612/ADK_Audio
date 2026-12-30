package com.adk.audio.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource as str
import com.adk.audio.R

@Composable
internal fun formatFrequency(value: Double): String {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    return androidx.compose.runtime.remember(value, locale) {
        java.text.DecimalFormat("0.##", java.text.DecimalFormatSymbols.getInstance(locale)).format(value)
    }
}

@Composable
fun frequency(milliHz: Int): String {
    val khz = milliHz >= 1000000
    val value = milliHz / (if (khz) 1e6 else 1e3)
    val number = formatFrequency(value)
    return str(if (khz) R.string.khz else R.string.hz, number)
}
