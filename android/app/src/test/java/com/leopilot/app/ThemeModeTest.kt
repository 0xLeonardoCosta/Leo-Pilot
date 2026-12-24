package com.leopilot.app

import com.leopilot.app.ui.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeModeTest {
    @Test fun barrasDeSinal() = assertEquals(listOf(0, 0, 1, 2, 3, 4, 4), listOf(-1, 0, 10, 40, 60, 75, 100).map { com.leopilot.app.ui.signalBars(it) })

    @Test fun automaticoEscureceDas18As6() {
        assertEquals(listOf(true, true, false, false, true, true), listOf(0, 5, 6, 17, 18, 23).map { ThemeMode.AUTO.isDark(it) })
        assertEquals(true, ThemeMode.DARK.isDark(12)); assertEquals(false, ThemeMode.LIGHT.isDark(22))
        assertEquals(ThemeMode.AUTO, ThemeMode.of(null)); assertEquals(ThemeMode.DARK, ThemeMode.of("DARK"))
    }
}
