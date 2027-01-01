package com.nuvio.app.core.auth

import android.content.Context
import android.content.SharedPreferences

actual object AuthStorage {
    private const val PREFS_NAME = "nuvio_auth"
    private const val KEY_ANONYMOUS_USER_ID = "anonymous_user_id"
    private const val KEY_WORKER_SESSION = "worker_session"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    actual fun loadAnonymousUserId(): String? =
        preferences?.getString(KEY_ANONYMOUS_USER_ID, null)

    actual fun saveAnonymousUserId(userId: String) {
        preferences?.edit()?.putString(KEY_ANONYMOUS_USER_ID, userId)?.apply()
    }

    actual fun clearAnonymousUserId() {
        preferences?.edit()?.remove(KEY_ANONYMOUS_USER_ID)?.apply()
    }

    actual fun loadWorkerSession(): String? =
        preferences?.getString(KEY_WORKER_SESSION, null)

    actual fun saveWorkerSession(session: String) {
        preferences?.edit()?.putString(KEY_WORKER_SESSION, session)?.apply()
    }

    actual fun clearWorkerSession() {
        preferences?.edit()?.remove(KEY_WORKER_SESSION)?.apply()
    }

    actual fun loadFlag(key: String): Boolean =
        preferences?.getBoolean(key, false) == true

    actual fun saveFlag(key: String, value: Boolean) {
        preferences?.edit()?.putBoolean(key, value)?.apply()
    }
}
