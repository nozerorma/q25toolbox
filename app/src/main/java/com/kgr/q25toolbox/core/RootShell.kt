package com.kgr.q25toolbox.core

import com.topjohnwu.superuser.Shell

/**
 * Runs shell commands with the privileges of the current [WorkMode]: as root through libsu, or as the shell user
 * through Shizuku. The notes below are about libsu.
 *
 * Notes specific to FolkPatch/APatch's `su`:
 *  - It does not support `su -s`. Don't rely on flags being forwarded.
 *  - Treat each [run] call as one self-contained command. If you need a
 *    sequence of steps, chain them with `&&` / `;` inside a single string
 *    rather than issuing multiple separate [run] calls that depend on each
 *    other's shell state (cwd, exported vars, etc.) - each exec() may run in
 *    a fresh shell invocation depending on libsu's pooling.
 */
object RootShell {

    init {
        Shell.enableVerboseLogging = false
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_REDIRECT_STDERR)
                .setTimeout(20)
        )
    }

    fun run(cmd: String): ShellResult {
        if (WorkMode.current == WorkMode.ROOTLESS) return ShizukuShell.run(cmd)
        val result = Shell.cmd(cmd).exec()
        return ShellResult(result.isSuccess, result.out)
    }

    /** Whether [run] can work right now, in the current mode. Blocking, like [canGetRoot]. */
    fun isUsable(context: android.content.Context): Boolean =
        if (WorkMode.current == WorkMode.ROOTLESS) ShizukuShell.state(context) == ShizukuShell.State.READY else canGetRoot()

    /**
     * Blocks until the root shell has actually finished initializing
     * (including any grant prompt), then reports whether it's a root
     * shell. Unlike Shell.isAppGrantedRoot() alone, this doesn't race
     * with shell startup - it's safe to call from a cold launch.
     */
    fun isRootAvailable(): Boolean = WorkMode.current == WorkMode.ROOT && canGetRoot()

    /** Same, whatever the mode; may show the root manager's prompt. */
    fun canGetRoot(): Boolean = try {
        Shell.getShell().isRoot
    } catch (e: Exception) {
        false
    }
}

data class ShellResult(
    val success: Boolean,
    val out: List<String>
) {
    val outString: String get() = out.joinToString("\n")
}
