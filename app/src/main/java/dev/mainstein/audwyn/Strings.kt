package dev.mainstein.audwyn

import android.app.Activity
import android.content.Context
import androidx.annotation.StringRes
import java.lang.ref.WeakReference

/**
 * Translated text for code that has no Context at hand. The open activity is preferred because it carries the
 * language chosen for Audwyn (Android 13+ app languages); the application covers the widget, tiles and service.
 */
object Strings {
    @Volatile private var app: Context? = null
    @Volatile private var screen: WeakReference<Activity>? = null

    fun init(context: Context) { app = context.applicationContext ?: context }
    fun attach(activity: Activity) { screen = WeakReference(activity) }

    internal fun context(): Context = screen?.get()?.takeUnless { it.isDestroyed } ?: app
        ?: error("Strings.init was not called")
}

fun S(@StringRes id: Int): String = Strings.context().getString(id)

fun S(@StringRes id: Int, vararg args: Any?): String = Strings.context().getString(id, *args)
