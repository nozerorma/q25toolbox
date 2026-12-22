package com.kgr.q25toolbox.modules

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeBottomGestureTest {
    @Test fun proofOnlyCountsFromTheRunningLauncher() {
        assertTrue(NativeBottomGesture.writtenByPid("ok=1\nlauncher=37\npid=3700\n", "3700"))
        assertFalse(NativeBottomGesture.writtenByPid("ok=1\nlauncher=37\npid=370\n", "3700"))
        assertFalse("file of an older version", NativeBottomGesture.writtenByPid("ok=1\nlauncher=37\n", "3700"))
        assertFalse("launcher not running", NativeBottomGesture.writtenByPid("ok=1\npid=3700", ""))
    }

    private fun modules(state: String) = "PACKAGE                       UID    STATUS  \n--------\n" +
        "com.drdisagree.iconify        10348  enabled \ncom.kgr.q25toolbox            10390  $state\n"

    @Test fun vectorStateNeedsModuleAndScope() {
        val scope = "\nAPP_PACKAGE           USER_ID\n-----\ncom.android.launcher3  0      \n"
        assertTrue(NativeBottomGesture.parseVectorState(modules("enabled "), scope))
        assertFalse(NativeBottomGesture.parseVectorState(modules("disabled"), scope))
        assertFalse(NativeBottomGesture.parseVectorState(modules("enabled "), "\nNo records found.\n"))
    }
}
