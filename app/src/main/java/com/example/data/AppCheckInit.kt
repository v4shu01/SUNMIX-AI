package com.example.data

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.util.UUID

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

@Volatile
private var appCheckProviderInstalled = false

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        val firebaseApp = FirebaseApp.getInstance()
        val appCheck = FirebaseAppCheck.getInstance()

        if (BuildConfig.DEBUG) {
            val persistenceKey = firebaseApp.persistenceKey
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )

            // Prefer the token delivered via launch Intent extra (AI Studio / automated test runs).
            val intentDebugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            val existingToken = prefs.getString(DEBUG_SECRET_KEY, null)

            if (!intentDebugToken.isNullOrEmpty()) {
                // Synchronous commit ensures the secret is written before DebugAppCheckProvider reads it.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, intentDebugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret updated from Intent extra.")
            } else if (existingToken.isNullOrEmpty()) {
                // Manual APK install: generate a unique per-device secret once and commit synchronously
                // so the token stays stable across launches and can be allow-listed in Firebase Console.
                val generatedSecret = UUID.randomUUID().toString()
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, generatedSecret)
                    .commit()
                Log.d(TAG, "Debug App Check secret initialized for local development.")
            } else {
                Log.d(TAG, "Debug App Check provider ready.")
            }

            if (!appCheckProviderInstalled) {
                appCheck.installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                appCheck.setTokenAutoRefreshEnabled(true)
                appCheckProviderInstalled = true
                Log.d(TAG, "DebugAppCheckProviderFactory installed.")
            }
        } else {
            if (!appCheckProviderInstalled) {
                val resId = context.resources.getIdentifier(
                    RECAPTCHA_SITE_KEY_RES,
                    "string",
                    context.packageName
                )
                if (resId != 0) {
                    val siteKey = context.getString(resId)
                    if (siteKey.isNotBlank()) {
                        appCheck.installAppCheckProviderFactory(
                            RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                        )
                        appCheck.setTokenAutoRefreshEnabled(true)
                        appCheckProviderInstalled = true
                        Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                    } else {
                        Log.e(TAG, "Production attestation configuration missing.")
                    }
                } else {
                    Log.e(TAG, "Production attestation configuration unavailable.")
                }
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

/**
 * Clears any previously persisted local debug token when switching away from local dev testing.
 */
fun clearLocalDebugAppCheckToken(context: Context) {
    runCatching {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        prefs.edit().remove(DEBUG_SECRET_KEY).commit()
    }
}
