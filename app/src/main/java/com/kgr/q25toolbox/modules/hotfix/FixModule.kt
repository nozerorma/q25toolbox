package com.kgr.q25toolbox.modules.hotfix

import android.content.Context
import com.kgr.q25toolbox.core.RootShell
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One file the fixes place over the system: [source] (already patched, on the phone) appears at [target]. */
data class FixFile(
    val target: String,
    val source: String,
    val label: String = "u:object_r:vendor_file:s0",
    val mode: String = "0644",
)

/**
 * The one root module that carries every file the fixes replace.
 *
 * The app mounts nothing itself. It installs an ordinary module with a `system/` tree through the root manager's own
 * installer, and whatever metamodule is installed there (or the manager's built-in mounting, on Magisk) mounts it in
 * its own way: OverlayFS, magic mount or VFS redirection. Going through the installer matters: some metamodules, such
 * as meta-overlayfs, keep module contents in an image of their own and only pick them up at install time.
 *
 * Mounting happens at boot, so a change takes effect after a reboot.
 */
object FixModule {

    const val ID = "q25_toolbox_fixes"
    private const val DIR = "/data/adb/modules/$ID"
    private const val UPDATE_DIR = "/data/adb/modules_update/$ID"
    private const val META = "/data/adb/metamodule"
    private const val BOOT_ID = "/proc/sys/kernel/random/boot_id"
    private const val BOOT_MARK = "${HotfixController.HOTFIXES_DIR}/module_boot_id"

    /**
     * Identifies the installed ROM build. The patched files are derived from this build's own libraries, so they must
     * never be mounted over another one: the module's post-fs-data.sh compares it before anything is mounted.
     */
    private const val BUILD_CMD =
        "echo \"\$(getprop ro.build.date.utc)-\$(getprop ro.vendor.build.date.utc)-\$(getprop ro.build.version.incremental)\""

    /** Who mounts the module. [name] is what the user knows it as; null [name] = nobody. */
    data class Mounter(val name: String?, val isMetamodule: Boolean)

    data class State(
        val mounter: Mounter,
        /** Targets whose live content is the module's file. */
        val live: Set<String>,
        /** Targets of the newest installed version of the module, mounted or not. */
        val wanted: Set<String>,
        /** The module changed since this boot. */
        val pendingReboot: Boolean,
    )

    fun romBuild(): String = RootShell.run(BUILD_CMD).outString.trim()

    fun mounter(): Mounter {
        val meta = RootShell.run("[ -f $META/module.prop ] && [ ! -f $META/disable ] && sed -n 's/^name=//p' $META/module.prop")
            .outString.trim()
        if (meta.isNotEmpty()) return Mounter(meta, true)
        // KernelSU mounts nothing by itself. Magisk does, and so do older APatch releases (checked after the reboot).
        return when (managerCli()) {
            "magisk" -> Mounter("Magisk", false)
            APD -> Mounter("APatch", false)
            else -> Mounter(null, false)
        }
    }

    private const val KSUD = "/data/adb/ksud"
    private const val APD = "/data/adb/apd"

    private fun managerCli(): String = RootShell.run(
        "if [ -x $KSUD ]; then echo $KSUD; elif [ -x $APD ]; then echo $APD; elif command -v magisk >/dev/null 2>&1; then echo magisk; fi"
    ).outString.trim()

    /** Blocking (root). */
    fun state(): State {
        val out = RootShell.run(
            """
            [ -f '$BOOT_MARK' ] && [ "${'$'}(cat '$BOOT_MARK')" = "${'$'}(cat $BOOT_ID)" ] && echo "pending"
            M='$DIR/manifest'; [ -f '$UPDATE_DIR/manifest' ] && M='$UPDATE_DIR/manifest'
            [ -f '$DIR/remove' ] || sed 's/^[^ ]* /wanted /' "${'$'}M" 2>/dev/null
            if [ -f '$DIR/manifest' ]; then
                while read -r sum target; do
                    [ "${'$'}(sha256sum "${'$'}target" 2>/dev/null | cut -d' ' -f1)" = "${'$'}sum" ] && echo "live ${'$'}target"
                done < '$DIR/manifest'
            fi
            true
            """.trimIndent()
        ).out
        fun paths(tag: String) = out.filter { it.startsWith("$tag ") }.map { it.substringAfter(' ') }.toSet()
        return State(mounter(), paths("live"), paths("wanted"), "pending" in out)
    }

    /**
     * Makes the module carry exactly [files]: installs a new version if anything differs from the installed one, and
     * removes the module when there is nothing left to mount. Blocking (root). False if the installer refused.
     */
    fun install(context: Context, files: List<FixFile>): Boolean {
        if (files.isEmpty()) return remove()
        val build = romBuild()
        val sums = files.map { f ->
            RootShell.run("sha256sum '${f.source}' 2>/dev/null | cut -d' ' -f1").outString.trim()
                .ifEmpty { return false } + " " + f.target
        }
        val manifest = sums.sorted().joinToString("\n", postfix = "\n")
        val current = RootShell.run(
            "[ -f '$DIR/remove' ] || { D='$DIR'; [ -f '$UPDATE_DIR/manifest' ] && D='$UPDATE_DIR'; cat \"\$D/rom_build\" \"\$D/manifest\" 2>/dev/null; }"
        ).outString.trim()
        if (current == "$build\n$manifest".trim()) return true

        val cli = managerCli().ifEmpty { return false }
        val zip = File(context.cacheDir, "$ID.zip")
        try {
            ZipOutputStream(zip.outputStream()).use { z ->
                fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
                put("module.prop", moduleProp())
                put("customize.sh", customizeScript(files))
                put("post-fs-data.sh", POST_FS_DATA)
                put("rom_build", "$build\n")
                put("manifest", manifest)
                // Magisk's installer needs these two; KernelSU and APatch ignore them.
                put("META-INF/com/google/android/update-binary", UPDATE_BINARY)
                put("META-INF/com/google/android/updater-script", "#MAGISK\n")
            }
            val tmp = "/data/local/tmp/$ID.zip"
            val verb = if (cli == "magisk") "--install-module" else "module install"
            val res = RootShell.run(
                "rm -f '$DIR/remove'; cp '${zip.absolutePath}' $tmp && $cli $verb $tmp; r=\$?; rm -f $tmp; [ \$r = 0 ] && cat $BOOT_ID > '$BOOT_MARK'"
            )
            if (!res.success) android.util.Log.w("Q25Toolbox", "FixModule: install failed: ${res.outString.takeLast(800)}")
            return res.success
        } finally {
            zip.delete()
        }
    }

    /** The manager deletes the module at the next boot; until then what is mounted stays mounted. */
    private fun remove(): Boolean = RootShell.run(
        "if [ -d '$DIR' ] && [ ! -f '$DIR/remove' ]; then rm -rf '$UPDATE_DIR'; rm -f '$DIR/update'; touch '$DIR/remove' && cat $BOOT_ID > '$BOOT_MARK'; fi"
    ).success

    private fun moduleProp() = """
        id=$ID
        name=Q25 Toolbox fixes
        version=1
        versionCode=1
        author=Q25 Toolbox
        description=System files replaced by the fixes enabled in Q25 Toolbox. Managed by the app.
    """.trimIndent() + "\n"

    /** Path of [target] inside a module: everything hangs from `system/`, the installers move the partitions themselves. */
    internal fun modulePath(target: String): String =
        if (target.startsWith("/system/")) target.removePrefix("/") else "system$target"

    /** Runs inside the installer. Copies the prepared files from the phone, so the zip holds no vendor code. */
    internal fun customizeScript(files: List<FixFile>): String = buildString {
        appendLine("# Generated by Q25 Toolbox")
        appendLine("rm -f \"\$MODPATH/skip_mount\"")
        for (f in files) {
            val dst = "\$MODPATH/${modulePath(f.target)}"
            appendLine("mkdir -p \"${dst.substringBeforeLast('/')}\"")
            appendLine("cp -f '${f.source}' \"$dst\" || abort \"! ${f.target}\"")
            appendLine("set_perm \"$dst\" 0 ${if (f.mode == "0755") 2000 else 0} ${f.mode} ${f.label}")
        }
    }

    /** Runs before the metamodule mounts. After a ROM update the module is skipped until the app has rebuilt it. */
    internal val POST_FS_DATA = """
        #!/system/bin/sh
        MODDIR=${'$'}{0%/*}
        if [ "${'$'}($BUILD_CMD)" = "${'$'}(cat "${'$'}MODDIR/rom_build")" ]; then
            rm -f "${'$'}MODDIR/skip_mount"
        else
            touch "${'$'}MODDIR/skip_mount"
        fi
    """.trimIndent() + "\n"

    private val UPDATE_BINARY = """
        #!/sbin/sh
        umask 022
        OUTFD=${'$'}2
        ZIPFILE=${'$'}3
        . /data/adb/magisk/util_functions.sh
        install_module
        exit 0
    """.trimIndent() + "\n"
}
