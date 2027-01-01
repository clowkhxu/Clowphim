package com.nuvio.app.core.auth

internal expect object AuthStorage {
    fun loadAnonymousUserId(): String?
    fun saveAnonymousUserId(userId: String)
    fun clearAnonymousUserId()
    fun loadWorkerSession(): String?
    fun saveWorkerSession(session: String)
    fun clearWorkerSession()
    fun loadFlag(key: String): Boolean
    fun saveFlag(key: String, value: Boolean)
}
