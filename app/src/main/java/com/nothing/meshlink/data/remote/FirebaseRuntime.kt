package com.nothing.meshlink.data.remote

import android.content.Context
import com.google.firebase.FirebaseApp

/**
 * Firebase is optional at development time until the project owner supplies
 * google-services.json. Never fabricate project identifiers or credentials.
 */
object FirebaseRuntime {
    fun isConfigured(context: Context): Boolean =
        runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)

    fun requireConfigured(context: Context) {
        check(isConfigured(context)) {
            "Firebase is not configured. Add the project owner's google-services.json."
        }
    }
}
