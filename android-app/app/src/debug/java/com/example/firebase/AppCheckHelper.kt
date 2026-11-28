package com.example.firebase

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

private const val TAG = "AppCheckInit"

/**
 * Debug-only App Check setup.
 * Never reads debug tokens from exported Activity launch Intents, and returns quietly
 * when `google-services.json` is absent (offline Demo Mode).
 */
fun configureAppCheck(
    context: Context,
    @Suppress("UNUSED_PARAMETER") intent: Intent? = null
) {
    val appContext = context.applicationContext
    val app = runCatching {
        FirebaseApp.getApps(appContext).firstOrNull() ?: FirebaseApp.initializeApp(appContext)
    }.getOrNull() ?: run {
        Log.i(TAG, "Firebase configuration absent (Demo Mode); skipping Debug App Check.")
        return
    }

    runCatching {
        FirebaseAppCheck.getInstance(app).installAppCheckProviderFactory(
            DebugAppCheckProviderFactory.getInstance()
        )
        Log.d(TAG, "DebugAppCheckProviderFactory installed.")
    }.onFailure { error ->
        Log.w(TAG, "Skipped Debug App Check initialization: ${error.message}")
    }
}
