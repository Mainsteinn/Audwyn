package dev.mainstein.audwyn

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import java.io.File
import kotlin.system.exitProcess

/**
 * Keeps the stack trace of the last crash in app-private storage and shows it on a plain screen that runs in its
 * own process, so the report can be read and copied even when the app fails while starting. Nothing leaves the
 * device unless the user copies it.
 */
object CrashLog {
    private const val NAME = "last_crash.txt"
    private const val MAX_CHARS = 16_000
    const val PROCESS_SUFFIX = ":crash"

    fun isCrashProcess(): Boolean = Application.getProcessName().endsWith(PROCESS_SUFFIX)

    fun install(context: Context) {
        val app = context.applicationContext ?: context
        val file = File(app.filesDir, NAME)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val written = runCatching { file.writeText(format(app, thread, error)) }.isSuccess
            // Android silently drops screens started from the background: only take over while the app is in front.
            val front = runCatching {
                android.app.ActivityManager.RunningAppProcessInfo().also(android.app.ActivityManager::getMyMemoryState).importance ==
                    android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            }.getOrDefault(false)
            val shown = written && front && runCatching {
                app.startActivity(Intent(app, CrashActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            }.isSuccess
            if (shown) {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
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
            append("Audwyn ").append(version).append(" · Android ").append(Build.VERSION.RELEASE)
            append(" (API ").append(Build.VERSION.SDK_INT).append(") · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("Thread: ").append(thread.name).append("\n\n")
            append(error.stackTraceToString())
        }.take(MAX_CHARS)
    }
}
