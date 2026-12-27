package com.kgr.q25toolbox.core

import android.os.IBinder

/**
 * Calls to hidden system interfaces that have no shell command. It is a small command line program: the shell (root or
 * Shizuku) starts it from the app's own APK with `app_process`, so it runs with that user's permissions and both work
 * modes share it. Takes about a third of a second, fine for settings that are applied once.
 */
object SystemCalls {

    private const val OK = "q25:"

    /** Runs one call and returns its output lines, or null if it failed. Blocking. */
    private fun call(vararg args: String): List<String>? {
        val r = RootShell.run("CLASSPATH='${WorkMode.apkPath}' app_process /system/bin ${SystemCalls::class.java.name} ${args.joinToString(" ")}")
        val out = r.out.filter { it.startsWith(OK) }.map { it.removePrefix(OK) }
        if (out.lastOrNull() != "done") {
            android.util.Log.w("Q25Toolbox", "SystemCalls ${args.firstOrNull()}: ${r.outString.takeLast(400)}")
            return null
        }
        return out.dropLast(1)
    }

    /** Android's own key remapping (Android 14+): key code pressed -> key code reported. Null if it cannot be read. */
    fun keyRemaps(): Map<Int, Int>? = call("remaps")?.let(::parseRemaps)

    /** Applies [changes] in order; a key mapped to itself goes back to normal. Returns the stored remapping afterwards. */
    fun remapKeys(changes: List<Pair<Int, Int>>): Map<Int, Int>? =
        call("remap", *changes.flatMap { listOf("${it.first}", "${it.second}") }.toTypedArray())?.let(::parseRemaps)

    /** Whether the system shows a navigation bar on the main display. Null if unknown. */
    fun hasNavigationBar(): Boolean? = call("navbar")?.firstOrNull()?.toBooleanStrictOrNull()

    internal fun parseRemaps(lines: List<String>): Map<Int, Int> = lines.mapNotNull { l ->
        val p = l.split('=')
        val from = p.getOrNull(0)?.toIntOrNull()
        val to = p.getOrNull(1)?.toIntOrNull()
        if (from == null || to == null) null else from to to
    }.toMap()

    // --- in the shell's process ---------------------------------------------------------------------------

    private fun service(name: String, stub: String): Any {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name)
        return Class.forName(stub).getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    private fun printRemaps(input: Any) {
        val map = input.javaClass.getMethod("getModifierKeyRemapping").invoke(input) as Map<*, *>
        map.forEach { (from, to) -> println("$OK$from=$to") }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            when (args[0]) {
                "remaps" -> printRemaps(service("input", "android.hardware.input.IInputManager\$Stub"))
                "remap" -> {
                    val input = service("input", "android.hardware.input.IInputManager\$Stub")
                    val m = input.javaClass.getMethod("remapModifierKey", Int::class.java, Int::class.java)
                    args.drop(1).map { it.toInt() }.chunked(2).forEach { (from, to) -> m.invoke(input, from, to) }
                    printRemaps(input)
                }
                "navbar" -> {
                    val wm = service("window", "android.view.IWindowManager\$Stub")
                    println(OK + wm.javaClass.getMethod("hasNavigationBar", Int::class.java).invoke(wm, 0))
                }
            }
            println("${OK}done")
        } catch (t: Throwable) {
            println((t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t)
        }
        System.out.flush()
        Runtime.getRuntime().halt(0)
    }
}
