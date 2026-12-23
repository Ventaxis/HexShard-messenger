package com.example

import android.app.Application
import android.util.Log
import android.widget.Toast
import timber.log.Timber
import com.example.di.AppComponent
import com.example.di.DaggerAppComponent

class HexShardApplication : Application() {
    lateinit var appComponent: AppComponent
        private set

    val chatRepository: com.example.data.database.ChatRepository?
        get() = if (::appComponent.isInitialized) appComponent.chatRepository() else null

    companion object {
        var instance: HexShardApplication? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        } else {
            Timber.plant(ProductionTree())
        }

        try {
            appComponent = DaggerAppComponent.factory().create(this)
        } catch (e: Exception) {
            Toast.makeText(this, "Application startup error", Toast.LENGTH_LONG).show()
        }

        // SECURITY: Global exception handler (don't show stack traces to user)
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, exception ->
            Timber.e(exception, "FATAL UNCAUGHT EXCEPTION in ${thread.name}")
            logCrashLocally(exception)
            defaultHandler?.uncaughtException(thread, exception)
        }
    }

    private fun logCrashLocally(exception: Throwable) {
        // CODE-111: persist a minimal, non-sensitive crash marker for support.
        try {
            val file = java.io.File(filesDir, "crash_last.txt")
            file.writeText("${System.currentTimeMillis()} ${exception.javaClass.name}\n")
        } catch (_: Exception) {
            // best-effort only
        }
        Timber.e("Local crash logged: ${exception.javaClass.simpleName} - ${exception.message}")
    }
}

// Release build tree — warnings/errors only, with sensitive values redacted.
private class ProductionTree : Timber.Tree() {
    private val SENSITIVE_PATTERNS = listOf(
        Regex("phone['\"]?\\s*[:=]\\s*['\"]?([\\d+]+)") to "PHONE",
        Regex("user[Ii]d['\"]?\\s*[:=]\\s*['\"]?([a-zA-Z0-9]+)") to "USER_ID",
        Regex("token['\"]?\\s*[:=]\\s*['\"]?([a-zA-Z0-9_-]+)") to "TOKEN"
    )

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        if (priority < Log.WARN) return
        var cleanMessage = message
        for ((pattern, replacement) in SENSITIVE_PATTERNS) {
            cleanMessage = cleanMessage.replace(pattern, replacement)
        }
        // CODE-111: actually emit warning/error logs in production (previously the
        // block was empty, so release builds had no diagnostics at all).
        val suffix = t?.let { " (${it.javaClass.simpleName})" } ?: ""
        android.util.Log.println(priority, "HexShard/${tag ?: "app"}", cleanMessage + suffix)
    }
}

