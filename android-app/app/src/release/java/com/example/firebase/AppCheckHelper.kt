package com.example.firebase

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

/**
 * Release App Check setup using RecaptchaAppCheckProviderFactory only.
 * Contains zero references to DebugAppCheckProviderFactory and returns quietly
 * when `google-services.json` is absent (offline Demo Mode).
 */
fun configureAppCheck(
    context: Context,
    @Suppress("UNUSED_PARAMETER") intent: Intent? = null
) {
    val appContext = context.applicationContext
    val app = runCatching {
        FirebaseApp.getApps(appContext).firstOrNull() ?: FirebaseApp.initializeApp(appContext)
    }.getOrNull() ?: return

    runCatching {
        val resId = appContext.resources.getIdentifier(
            RECAPTCHA_SITE_KEY_RES,
            "string",
            appContext.packageName
        )
        if (resId != 0) {
            val siteKey = appContext.getString(resId).trim()
            if (siteKey.isNotEmpty()) {
                FirebaseAppCheck.getInstance(app).installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
            }
        }
    }.onFailure { error ->
        Log.w(TAG, "Release App Check setup skipped: ${error.message}")
    }
}
