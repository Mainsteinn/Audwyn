package dev.mainstein.audwyn

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.StringRes
import java.lang.ref.WeakReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Translated text for code that has no Context at hand. The open activity is preferred because it carries the
 * language chosen for Audwyn (Android 13+ app languages); the application covers the widget, tiles and service.
 */
object Strings {
    @Volatile private var app: Context? = null
    @Volatile private var screen: WeakReference<Activity>? = null
    private val _language = MutableStateFlow("")
    /** The language texts come in now. Whatever stays on show outside the app is written again when it changes. */
    val language: StateFlow<String> = _language.asStateFlow()

    fun init(context: Context) { app = context.applicationContext ?: context; note() }
    fun attach(activity: Activity) { screen = WeakReference(activity); note() }

    /** The phone's settings changed. A screen in the background keeps the old language until it is opened again; the app itself is up to date. */
    fun changed(now: Configuration) {
        if (!ownLanguage() && screen?.get()?.resources?.configuration?.locales?.let { it != now.locales } == true) screen = null
        note()
    }

    /** Whether a language was chosen for Audwyn alone. */
    private fun ownLanguage() = Build.VERSION.SDK_INT >= 33 &&
        runCatching { app?.getSystemService(LocaleManager::class.java)?.applicationLocales?.isEmpty == false }.getOrDefault(false)

    private fun note() { _language.value = context().resources.configuration.locales.toLanguageTags() }

    internal fun context(): Context = screen?.get()?.takeUnless { it.isDestroyed } ?: app
        ?: error("Strings.init was not called")
}

fun S(@StringRes id: Int): String = Strings.context().getString(id)

fun S(@StringRes id: Int, vararg args: Any?): String = Strings.context().getString(id, *args)
