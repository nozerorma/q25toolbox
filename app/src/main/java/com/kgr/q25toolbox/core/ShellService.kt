package com.kgr.q25toolbox.core

import android.os.Bundle
import android.os.ParcelFileDescriptor
import kotlin.system.exitProcess

/** The privileged end of [IShellService]: in a process of Shizuku (as the shell user, uid 2000) or of libsu (as root). */
class ShellService : IShellService.Stub() {

    override fun destroy() = exitProcess(0)

    override fun run(cmd: String): ParcelFileDescriptor {
        // A pipe rather than a returned string: some dumps are larger than a binder transaction allows.
        val (read, write) = ParcelFileDescriptor.createPipe()
        Thread {
            ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                val code = try {
                    val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
                    p.outputStream.close()
                    p.inputStream.copyTo(out)
                    p.waitFor()
                } catch (t: Throwable) {
                    runCatching { out.write("$t\n".toByteArray()) }
                    -1
                }
                runCatching { out.write("\n$END$code\n".toByteArray()) }
            }
        }.start()
        return read
    }

    // Only a few exception types cross a binder call; anything else would kill this process.
    private inline fun <T> safely(fallback: T, block: () -> T): T = try { block() } catch (t: Throwable) {
        android.util.Log.w("Q25Toolbox", "ShellService", t)
        fallback
    }

    override fun tasks(userId: Int): List<Bundle> = safely(emptyList()) { TaskCalls.list(userId) }
    override fun snapshot(taskId: Int, knownId: Long): Bundle? = safely(null) { TaskCalls.snapshot(taskId, knownId) }
    override fun openTask(taskId: Int): Boolean = safely(false) { TaskCalls.open(taskId) }
    override fun closeTasks(taskIds: IntArray, stopPackages: Array<String>, userId: Int) = safely(Unit) { TaskCalls.close(taskIds, stopPackages, userId) }

    companion object {
        const val END = "__q25_exit__"

        /** Splits what the pipe carried into the command's output and its exit code. Pure, for tests. */
        internal fun parse(text: String): ShellResult {
            val i = text.lastIndexOf("\n$END")
            if (i < 0) return ShellResult(false, text.lines())
            val code = text.substring(i + 1 + END.length).trim().toIntOrNull() ?: -1
            val body = text.substring(0, i).removeSuffix("\n")
            return ShellResult(code == 0, if (body.isEmpty()) emptyList() else body.split("\n"))
        }
    }
}
