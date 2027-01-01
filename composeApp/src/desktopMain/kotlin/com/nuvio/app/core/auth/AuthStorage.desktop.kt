package com.nuvio.app.core.auth

import com.nuvio.app.core.storage.DesktopStorage

internal actual object AuthStorage {
    private val store = DesktopStorage.store("nuvio_auth")

    actual fun loadAnonymousUserId(): String? =
        store.getString("anonymous_user_id")

    actual fun saveAnonymousUserId(userId: String) {
        store.putString("anonymous_user_id", userId)
    }

    actual fun clearAnonymousUserId() {
        store.remove("anonymous_user_id")
    }

    actual fun loadWorkerSession(): String? =
        store.getString("worker_session")

    actual fun saveWorkerSession(session: String) {
        store.putString("worker_session", session)
    }

    actual fun clearWorkerSession() {
        store.remove("worker_session")
    }

    actual fun loadFlag(key: String): Boolean =
        store.getBoolean(key) == true

    actual fun saveFlag(key: String, value: Boolean) {
        store.putBoolean(key, value)
    }
}
