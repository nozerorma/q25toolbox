package com.kgr.q25toolbox.modules

import android.view.KeyEvent.KEYCODE_APP_SWITCH
import android.view.KeyEvent.KEYCODE_CAPS_LOCK
import android.view.KeyEvent.KEYCODE_CTRL_RIGHT
import android.view.KeyEvent.KEYCODE_ESCAPE
import android.view.KeyEvent.KEYCODE_GRAVE
import android.view.KeyEvent.KEYCODE_PROG_RED
import android.view.KeyEvent.KEYCODE_SHIFT_RIGHT
import com.kgr.q25toolbox.core.ShellService
import com.kgr.q25toolbox.core.SystemCalls
import com.kgr.q25toolbox.core.WorkMode
import com.kgr.q25toolbox.modules.KeyRemapController.SourceKey
import com.kgr.q25toolbox.ui.Screen
import com.kgr.q25toolbox.ui.availableIn
import com.kgr.q25toolbox.ui.needsRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeRemapTest {
    private val both = KeyRemapController.wantedRemaps(SourceKey.GRAVE, recentsRemap = true)

    @Test fun ctrlAndRecentsTriggerTogether() =
        assertEquals(mapOf(KEYCODE_GRAVE to KEYCODE_CTRL_RIGHT, KEYCODE_APP_SWITCH to KEYCODE_PROG_RED), both)

    @Test fun nothingToDoWhenAlreadyInForce() = assertTrue(KeyRemapController.remapChanges(both, both).isEmpty())

    @Test fun changingTheSourceKeyFreesTheOldOne() {
        val changes = KeyRemapController.remapChanges(
            mapOf(KEYCODE_GRAVE to KEYCODE_CTRL_RIGHT), KeyRemapController.wantedRemaps(SourceKey.RSHIFT, false)
        )
        assertEquals(mapOf(KEYCODE_GRAVE to KEYCODE_GRAVE, KEYCODE_SHIFT_RIGHT to KEYCODE_CTRL_RIGHT), changes)
    }

    @Test fun remapsOfTheUserAreLeftAlone() {
        val theirs = mapOf(KEYCODE_CAPS_LOCK to KEYCODE_CTRL_RIGHT, KEYCODE_SHIFT_RIGHT to KEYCODE_ESCAPE)
        assertTrue(KeyRemapController.remapChanges(theirs, emptyMap()).isEmpty())
    }

    @Test fun parsesWhatTheHelperPrints() =
        assertEquals(mapOf(68 to 114, 187 to 183), SystemCalls.parseRemaps(listOf("68=114", "187=183", "noise")))

    @Test fun shellOutputKeepsLinesAndExitCode() {
        val end = ShellService.END
        assertEquals(listOf("a", "", "b"), ShellService.parse("a\n\nb\n\n${end}0\n").out)
        assertTrue(ShellService.parse("\n${end}0\n").let { it.success && it.out.isEmpty() })
        assertFalse(ShellService.parse("x\n\n${end}1\n").success)
        assertFalse("cut short", ShellService.parse("x\n").success)
    }

    @Test fun rootOnlyScreensAreMarkedAndNotUsableWithoutRoot() {
        assertTrue(Screen.AdBlock.needsRoot)
        assertFalse(Screen.KeyRemap.needsRoot)
        assertFalse(Screen.AdBlock.availableIn(WorkMode.ROOTLESS))
        assertTrue(Screen.AdBlock.availableIn(WorkMode.ROOT))
        assertTrue(Screen.KeyRemap.availableIn(WorkMode.ROOTLESS))
    }
}
