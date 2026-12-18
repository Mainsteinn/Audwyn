package dev.mainstein.tunelace

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Keeps the stack trace of the last crash in app-private storage so it can be shown and copied on the next launch.
 * Nothing leaves the device unless the user copies it.
 */
object CrashLog {
    private const val NAME = "last_crash.txt"
    private const val MAX_CHARS = 16_000

    fun install(context: Context) {
        val file = File(context.filesDir, NAME)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file.writeText(format(context, thread, error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(context: Context): String? = runCatching {
        File(context.filesDir, NAME).takeIf { it.isFile }?.readText()?.take(MAX_CHARS)
    }.getOrNull()

    fun clear(context: Context) { runCatching { File(context.filesDir, NAME).delete() } }

    private fun format(context: Context, thread: Thread, error: Throwable): String {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        return buildString {
            append("Tunelace ").append(version).append(" · Android ").append(Build.VERSION.RELEASE)
            append(" (API ").append(Build.VERSION.SDK_INT).append(") · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("Thread: ").append(thread.name).append("\n\n")
            append(error.stackTraceToString())
        }.take(MAX_CHARS)
    }
}
