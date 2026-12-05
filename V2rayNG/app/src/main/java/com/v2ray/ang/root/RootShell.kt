package com.v2ray.ang.root

import android.content.Context
import android.os.SystemClock
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.io.File

/**
 * Minimal root command runner backed by the `su` binary.
 *
 * Scripts are written to the app's private root runtime dir and executed with
 * `su -c sh <file>` so shell quoting stays simple. stderr is merged into stdout to
 * avoid pipe-buffer deadlocks.
 */
object RootShell {

    data class Result(val code: Int, val output: String) {
        val success: Boolean get() = code == 0
    }

    /** Write [script] to `<filesDir>/root/<name>` and run it as root. */
    fun runScript(context: Context, name: String, script: String, timeoutSeconds: Long = 25): Result {
        val dir = File(context.filesDir, AppConfig.ROOT_RUNTIME_DIR).apply { mkdirs() }
        val file = File(dir, name).apply {
            writeText(script)
            setReadable(false, false)
            setReadable(true, true)
            setWritable(false, false)
            setWritable(true, true)
        }
        val safePath = file.absolutePath.replace("'", "'\\''")
        // Android toybox timeout owns the root shell, so killing the su client cannot leave
        // a timed-out setup shell installing rules after rollback has already started.
        val started = SystemClock.elapsedRealtime()
        val result = exec("timeout -s TERM -k 2 $timeoutSeconds sh '$safePath'", timeoutSeconds + 5)
        val elapsed = SystemClock.elapsedRealtime() - started
        completedRootPhases(result.output).forEach { (phase, duration) ->
            recordTiming(context, "$name:$phase", duration, 0)
        }
        recordTiming(context, name, elapsed, result.code)
        if (!result.success) {
            val stage = result.output.lineSequence().lastOrNull { it.startsWith("ROOT_STAGE: ") }
                ?.removePrefix("ROOT_STAGE: ")?.takeIf { it.matches(Regex("[A-Za-z0-9 _-]{1,80}")) }
            if (stage != null) recordTiming(context, "$name:${stage.replace(' ', '_')}", elapsed, result.code)
        }
        return result
    }

    @Synchronized
    fun recordTiming(context: Context, stage: String, elapsedMs: Long, result: Int) {
        runCatching {
            val dir = File(context.filesDir, AppConfig.ROOT_RUNTIME_DIR).apply { mkdirs() }
            val file = File(dir, "root-timing.txt")
            if (file.length() > 32768) file.writeText("")
            file.appendText("${System.currentTimeMillis()} $stage ${elapsedMs}ms rc=$result\n")
        }
    }

    private fun exec(command: String, timeoutSeconds: Long = 30): Result {
        return try {
            val outcome = RootProcessRunner.run(listOf("su", "-c", command), timeoutSeconds * 1000)
            val result = Result(outcome.code, outcome.output)
            if (!result.success) {
                LogUtil.w(AppConfig.TAG, "RootShell: root command exited ${result.code}: ${result.output.trim()}")
            }
            result
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            LogUtil.e(AppConfig.TAG, "RootShell: root command failed", e)
            Result(-1, e.javaClass.simpleName)
        }
    }
}

/** Report only phase intervals bounded by two monotonic kernel uptime markers. */
internal fun completedRootPhases(output: String): List<Pair<String, Long>> {
    val marker = Regex("^ROOT_PHASE: ([a-z_]{1,24}) ([0-9]+[.][0-9]+)$")
    val phases = output.lineSequence().mapNotNull { line ->
        val match = marker.matchEntire(line.trim()) ?: return@mapNotNull null
        val millis = match.groupValues[2].toDoubleOrNull()?.let { (it * 1000.0 + 0.5).toLong() }
            ?: return@mapNotNull null
        match.groupValues[1] to millis
    }.toList()
    return phases.zipWithNext().mapNotNull { (from, to) ->
        val duration = to.second - from.second
        if (from.first == "done" || duration < 0) null else from.first to duration
    }
}
