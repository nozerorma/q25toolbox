package com.kgr.q25toolbox.modules.hotfix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FixModuleTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sh(script: String, vararg env: Pair<String, String>): Int =
        ProcessBuilder("sh", "-c", script).apply { environment().putAll(env) }.redirectErrorStream(true).start()
            .also { it.inputStream.readBytes() }.waitFor()

    @Test fun partitionsHangFromSystem() {
        assertEquals("system/bin/cameraserver", FixModule.modulePath("/system/bin/cameraserver"))
        assertEquals("system/vendor/lib64/a.so", FixModule.modulePath("/vendor/lib64/a.so"))
    }

    @Test fun installerScriptPlacesFilesWithTheirLabels() {
        val src = tmp.newFile("a.so").apply { writeText("patched") }
        val mod = tmp.newFolder("mod")
        val stubs = "set_perm() { echo \"\$*\" >> \"\$MODPATH/perms\"; }; abort() { exit 9; }\n"
        val files = listOf(FixFile("/vendor/lib64/a.so", src.path), FixFile("/system/bin/x", src.path, "u:object_r:cameraserver_exec:s0", "0755"))
        assertEquals(0, sh(stubs + FixModule.customizeScript(files), "MODPATH" to mod.path))
        assertEquals("patched", File(mod, "system/vendor/lib64/a.so").readText())
        val perms = File(mod, "perms").readLines()
        assertEquals("${mod.path}/system/vendor/lib64/a.so 0 0 0644 u:object_r:vendor_file:s0", perms[0])
        assertEquals("${mod.path}/system/bin/x 0 2000 0755 u:object_r:cameraserver_exec:s0", perms[1])
        // A missing file must stop the installation, not produce a module without it.
        assertEquals(9, sh(stubs + FixModule.customizeScript(listOf(FixFile("/vendor/b", "/nonexistent"))), "MODPATH" to mod.path))
    }

    @Test fun moduleSkipsItselfOnAnotherRomBuild() {
        val mod = tmp.newFolder("m")
        val bin = tmp.newFolder("bin")
        File(bin, "getprop").apply { writeText("#!/bin/sh\necho \"\$1\"\n"); setExecutable(true) }
        val script = File(mod, "post-fs-data.sh").apply { writeText(FixModule.POST_FS_DATA) }
        val run = { sh("sh ${script.path}", "PATH" to "${bin.path}:${System.getenv("PATH")}") }
        File(mod, "rom_build").writeText("another\n")
        run()
        assertTrue(File(mod, "skip_mount").exists())
        File(mod, "rom_build").writeText("ro.build.date.utc-ro.vendor.build.date.utc-ro.build.version.incremental\n")
        run()
        assertFalse(File(mod, "skip_mount").exists())
    }
}
