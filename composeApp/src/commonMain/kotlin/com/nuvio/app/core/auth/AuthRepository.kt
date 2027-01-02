package com.nuvio.app.core.auth

import co.touchlab.kermit.Logger
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.storage.LocalAccountDataCleaner
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.functions.functions
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

private const val KEY_HAD_ACCOUNT_SESSION = "had_account_session"
private const val KEY_SIGNED_OUT_NOTICE = "signed_out_notice"
private val AllowedRegistrationEmailDomains = setOf(
    "gmail.com",
    "googlemail.com",
    "outlook.com",
    "hotmail.com",
    "live.com",
    "yahoo.com",
    "icloud.com",
    "me.com",
    "mac.com",
    "proton.me",
    "protonmail.com",
    "aol.com",
    "gmx.com",
    "zoho.com",
    "yandex.com",
)

internal fun isAllowedRegistrationEmail(email: String): Boolean {
    val normalized = email.trim().lowercase()
    if (normalized.count { it == '@' } != 1) return false
    val localPart = normalized.substringBefore('@')
    val domain = normalized.substringAfter('@')
    return localPart.isNotBlank() && domain in AllowedRegistrationEmailDomains
}

object AuthRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = Logger.withTag("AuthRepository")

    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var initialized = false
    private var sessionStatusJob: Job? = null
    private var validatedRemoteUserId: String? = null
    private var workerSession: StoredWorkerAuthSession? = null
    private val refreshMutex = Mutex()
    private val workerSessionJson = Json { ignoreUnknownKeys = true }

    fun initialize() {
        if (initialized) return
        initialized = true

        val savedWorkerSession = AuthStorage.loadWorkerSession()
        workerSession = savedWorkerSession?.let { payload ->
            try {
                workerSessionJson.decodeFromString<StoredWorkerAuthSession>(payload)
                    .takeIf { it.token.isNotBlank() }
            } catch (error: Exception) {
                log.w(error) { "Stored Worker session is invalid; clearing it" }
                null
            }
        }
        if (savedWorkerSession != null && workerSession == null) {
            AuthStorage.clearWorkerSession()
        }

        val savedAnonId = AuthStorage.loadAnonymousUserId()
        if (workerSession != null) {
            publishWorkerSession(requireNotNull(workerSession))
        } else if (savedAnonId != null) {
            _state.value = AuthState.Authenticated(
                userId = savedAnonId,
                email = null,
                isAnonymous = true,
            )
        }

        sessionStatusJob = scope.launch {
            workerSession?.let { restoreWorkerSession(it) }
            if (AuthStorage.loadFlag(KEY_SIGNED_OUT_NOTICE)) {
                _error.value = getString(Res.string.auth_notice_signed_out)
            }
            SupabaseProvider.client.auth.sessionStatus.collect { status ->
                if (workerSession != null) {
                    if (status is SessionStatus.Authenticated) {
                        AuthStorage.clearWorkerSession()
                        workerSession = null
                    } else {
                        return@collect
                    }
                }
                if (AuthStorage.loadAnonymousUserId() != null) return@collect
                when (status) {
                    is SessionStatus.Authenticated -> {
                        val user = status.session.user
                        val userId = user?.id.orEmpty()
                        if (!validateRemoteSession(userId)) return@collect
                        AuthStorage.saveFlag(KEY_HAD_ACCOUNT_SESSION, true)
                        AuthStorage.saveFlag(KEY_SIGNED_OUT_NOTICE, false)
                        _state.value = AuthState.Authenticated(
                            userId = userId,
                            email = user?.email,
                            isAnonymous = false,
                        )
                    }
                    is SessionStatus.NotAuthenticated -> {
                        if (AuthStorage.loadFlag(KEY_HAD_ACCOUNT_SESSION)) {
                            resetAfterLostSession()
                        } else {
                            _state.value = AuthState.Unauthenticated
                        }
                    }
                    is SessionStatus.Initializing -> {
                        if (AuthStorage.loadAnonymousUserId() == null) {
                            _state.value = AuthState.Loading
                        }
                    }
                    is SessionStatus.RefreshFailure -> Unit
                }
            }
        }
    }

    private suspend fun validateRemoteSession(userId: String): Boolean {
        if (userId.isBlank() || validatedRemoteUserId == userId) return true

        return runCatching {
            SupabaseProvider.client.auth.retrieveUserForCurrentSession(false)
            validatedRemoteUserId = userId
            true
        }.getOrElse { e ->
            val invalid = if (e.isJwtExpiredError()) refreshRejected() else e.isInvalidSessionError()
            if (invalid) {
                log.w(e) { "Stored Supabase session no longer belongs to an active account; clearing local auth" }
                clearLocalSessionAfterRemoteInvalidation()
                false
            } else {
                log.w(e) { "Unable to validate stored Supabase session; keeping cached auth state" }
                true
            }
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    fun signInAnonymously() {
        _error.value = null
        workerSession = null
        AuthStorage.clearWorkerSession()
        val userId = Uuid.random().toString()
        AuthStorage.saveAnonymousUserId(userId)
        _state.value = AuthState.Authenticated(
            userId = userId,
            email = null,
            isAnonymous = true,
        )
    }

    suspend fun signUpWithEmail(
        email: String,
        password: String,
        fullName: String,
        otp: String,
    ): Result<List<WorkerProfile>?> {
        if (!isAllowedRegistrationEmail(email)) {
            val error = WorkerAuthException(400, getString(Res.string.compose_auth_email_provider_not_allowed))
            _error.value = error.message
            return Result.failure(error)
        }
        return authenticateWithWorker("Email sign-up", getString(Res.string.auth_sign_up_failed)) {
            WorkerAuthClient.register(email, password, fullName, otp)
        }.map { it.profiles }
    }

    suspend fun sendRegistrationOtp(email: String): Result<WorkerOtpResult> {
        if (!isAllowedRegistrationEmail(email)) {
            val error = WorkerAuthException(400, getString(Res.string.compose_auth_email_provider_not_allowed))
            _error.value = error.message
            return Result.failure(error)
        }
        _error.value = null
        return try {
            Result.success(WorkerAuthClient.sendRegistrationOtp(email))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _error.value = error.message?.takeIf { it.isNotBlank() }
            Result.failure(error)
        }
    }

    suspend fun signInWithEmail(email: String, password: String): Result<Unit> =
        authenticateWithWorker("Email sign-in", getString(Res.string.auth_sign_in_failed)) {
            WorkerAuthClient.login(email, password)
        }.map { Unit }

    internal suspend fun redeemWorkerCode(code: String): WorkerRedeemResult {
        val authState = state.value as? AuthState.Authenticated
        val session = workerSession?.takeIf { authState?.isWorkerAccount == true }
            ?: throw WorkerAuthException(401, "Đăng nhập tài khoản Worker để đổi mã.")
        if (code.isBlank()) throw WorkerAuthException(400, "Vui lòng nhập mã redeem.")

        _error.value = null
        val result = WorkerAuthClient.redeemCode(session.token, code)
        if (workerSession != session) {
            throw WorkerAuthException(409, "Phiên đăng nhập đã thay đổi. Vui lòng thử lại.")
        }

        val refreshed = session.copy(token = result.token, user = result.user)
        AuthStorage.saveWorkerSession(workerSessionJson.encodeToString(refreshed))
        workerSession = refreshed
        publishWorkerSession(refreshed)
        return result
    }

    private suspend fun authenticateWithWorker(
        operation: String,
        fallbackError: String,
        authenticate: suspend () -> WorkerAuthResult,
    ): Result<WorkerAuthResult> {
        _error.value = null
        return try {
            val result = authenticate()
            val token = result.token?.takeIf { it.isNotBlank() }
                ?: throw WorkerAuthException(200, "Worker không trả về token đăng nhập.")
            AuthStorage.saveFlag(KEY_HAD_ACCOUNT_SESSION, false)
            AuthStorage.saveFlag(KEY_SIGNED_OUT_NOTICE, false)
            SupabaseProvider.client.auth.clearSession()
            AuthStorage.clearAnonymousUserId()
            validatedRemoteUserId = null
            val session = StoredWorkerAuthSession(token = token, user = result.user)
            AuthStorage.saveWorkerSession(workerSessionJson.encodeToString(session))
            workerSession = session
            publishWorkerSession(session)
            Result.success(result)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log.e(error) { "$operation failed" }
            _error.value = error.message?.takeIf { it.isNotBlank() } ?: fallbackError
            Result.failure(error)
        }
    }

    private suspend fun restoreWorkerSession(session: StoredWorkerAuthSession) {
        try {
            val result = WorkerAuthClient.me(session.token)
            val newToken = result.token?.takeIf { it.isNotBlank() } ?: session.token
            val refreshed = session.copy(token = newToken, user = result.user)
            if (workerSession != session) return
            AuthStorage.saveWorkerSession(workerSessionJson.encodeToString(refreshed))
            workerSession = refreshed
            publishWorkerSession(refreshed)
        } catch (error: CancellationException) {
            throw error
        } catch (error: WorkerAuthException) {
            if (error.statusCode == 401 || error.statusCode == 404) {
                log.w(error) { "Stored Worker session is no longer valid; signing out locally" }
                AuthStorage.clearWorkerSession()
                workerSession = null
                _state.value = AuthState.Unauthenticated
                return
            }
            log.w(error) { "Unable to refresh stored Worker session; keeping cached account" }
        } catch (error: Exception) {
            log.w(error) { "Unable to refresh stored Worker session; keeping cached account" }
        }
    }

    private fun publishWorkerSession(session: StoredWorkerAuthSession) {
        _state.value = AuthState.Authenticated(
            userId = session.user.id.toString(),
            email = session.user.email,
            isAnonymous = false,
            isWorkerAccount = true,
        )
    }

    internal fun currentWorkerToken(): String? =
        workerSession?.token?.takeIf { (state.value as? AuthState.Authenticated)?.isWorkerAccount == true }

    internal fun currentWorkerUser(): WorkerUser? =
        workerSession?.user?.takeIf { (state.value as? AuthState.Authenticated)?.isWorkerAccount == true }

    internal suspend fun refreshCurrentWorkerUser(): WorkerUser? {
        val session = workerSession?.takeIf {
            (state.value as? AuthState.Authenticated)?.isWorkerAccount == true
        } ?: return null
        val result = try {
            WorkerAuthClient.me(session.token)
        } catch (error: WorkerAuthException) {
            if (error.statusCode != 401 && error.statusCode != 404) throw error
            if (workerSession == session) {
                AuthStorage.clearWorkerSession()
                workerSession = null
                _state.value = AuthState.Unauthenticated
            }
            return null
        }
        val newToken = result.token?.takeIf { it.isNotBlank() } ?: session.token
        val refreshed = session.copy(token = newToken, user = result.user)
        if (workerSession == session) {
            AuthStorage.saveWorkerSession(workerSessionJson.encodeToString(refreshed))
            workerSession = refreshed
            publishWorkerSession(refreshed)
            return refreshed.user
        }
        return currentWorkerUser()
    }

    suspend fun signOut(): Result<Unit> {
        _error.value = null
        val anonymousRead = runCatching { AuthStorage.loadAnonymousUserId() }
        val wasAnonymous = anonymousRead.getOrNull() != null
        val anonymousClear = runCatching { AuthStorage.clearAnonymousUserId() }
        val workerSessionClear = runCatching { AuthStorage.clearWorkerSession() }
        workerSession = null
        AuthStorage.saveFlag(KEY_HAD_ACCOUNT_SESSION, false)
        AuthStorage.saveFlag(KEY_SIGNED_OUT_NOTICE, false)
        validatedRemoteUserId = null
        val remoteSignOut = if (wasAnonymous) {
            Result.success(Unit)
        } else {
            runCatching { SupabaseProvider.client.auth.signOut() }
        }

        val fallbackSessionClear = if (remoteSignOut.isFailure) {
            runCatching { SupabaseProvider.client.auth.clearSession() }
                .onFailure { error -> log.w(error) { "Failed to clear Supabase session after sign-out failure" } }
        } else {
            Result.success(Unit)
        }
        val localCleanup = runCatching { LocalAccountDataCleaner.wipe() }
        _state.value = AuthState.Unauthenticated

        val failure = anonymousRead.exceptionOrNull()
            ?: anonymousClear.exceptionOrNull()
            ?: workerSessionClear.exceptionOrNull()
            ?: remoteSignOut.exceptionOrNull()
            ?: fallbackSessionClear.exceptionOrNull()
            ?: localCleanup.exceptionOrNull()
        val cancellation = remoteSignOut.exceptionOrNull() as? CancellationException
            ?: fallbackSessionClear.exceptionOrNull() as? CancellationException
        if (cancellation != null) throw cancellation
        return if (failure == null) {
            Result.success(Unit)
        } else {
            log.e(failure) { "Sign-out did not complete cleanly; all local cleanup steps were attempted" }
            _error.value = failure.message ?: runCatching {
                getString(Res.string.auth_sign_out_failed)
            }.getOrDefault("Sign out failed")
            Result.failure(failure)
        }
    }

    suspend fun prepareForServerSwitch(): Result<Unit> {
        _error.value = null
        val anonymousClear = runCatching { AuthStorage.clearAnonymousUserId() }
        AuthStorage.saveFlag(KEY_HAD_ACCOUNT_SESSION, false)
        validatedRemoteUserId = null
        workerSession = null
        val sessionClear = runCatching { SupabaseProvider.client.auth.clearSession() }
        _state.value = AuthState.Unauthenticated
        val failure = anonymousClear.exceptionOrNull() ?: sessionClear.exceptionOrNull()
        val cancellation = sessionClear.exceptionOrNull() as? CancellationException
        if (cancellation != null) throw cancellation
        return if (failure == null) Result.success(Unit) else Result.failure(failure)
    }

    fun reinitialize() {
        sessionStatusJob?.cancel()
        sessionStatusJob = null
        initialized = false
        validatedRemoteUserId = null
        workerSession = null
        _state.value = AuthState.Loading
        initialize()
    }

    suspend fun signOutIfSessionInvalid(error: Throwable, source: String): Boolean {
        val invalid = if (error.isJwtExpiredError()) refreshRejected() else error.isDeletedAccountError()
        if (!invalid) return false

        log.w(error) { "$source failed because the current Supabase account/session is no longer valid; clearing local auth" }
        clearLocalSessionAfterRemoteInvalidation()
        return true
    }

    private suspend fun refreshRejected(): Boolean = refreshMutex.withLock {
        try {
            SupabaseProvider.client.auth.refreshCurrentSession()
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log.w(e) { "Supabase session refresh failed" }
            e.isInvalidRefreshError()
        }
    }

    private suspend fun clearLocalSessionAfterRemoteInvalidation() {
        AuthStorage.saveFlag(KEY_HAD_ACCOUNT_SESSION, false)
        runCatching {
            SupabaseProvider.client.auth.clearSession()
        }.onFailure { e ->
            log.w(e) { "Failed to clear Supabase session after remote invalidation; continuing local reset" }
        }
        resetAfterLostSession()
    }

    private suspend fun resetAfterLostSession() {
        val notice = runCatching { getString(Res.string.auth_notice_signed_out) }.getOrNull()
        AuthStorage.clearAnonymousUserId()
        validatedRemoteUserId = null
        val localCleanup = runCatching { LocalAccountDataCleaner.wipe() }
        AuthStorage.saveFlag(KEY_HAD_ACCOUNT_SESSION, false)
        AuthStorage.saveFlag(KEY_SIGNED_OUT_NOTICE, true)
        _error.value = notice
        _state.value = AuthState.Unauthenticated
        localCleanup.onFailure { error ->
            log.e(error) { "Local account cleanup failed after losing the session" }
        }
    }

    suspend fun deleteAccount(): Result<Unit> = runCatching {
        _error.value = null
        if (workerSession != null) {
            throw WorkerAuthException(501, "Xóa tài khoản chưa được hỗ trợ bởi Worker.")
        }
        SupabaseProvider.client.functions.invoke("delete-account")
        AuthStorage.saveFlag(KEY_HAD_ACCOUNT_SESSION, false)
        SupabaseProvider.client.auth.signOut()
        validatedRemoteUserId = null
        try {
            LocalAccountDataCleaner.wipe()
        } finally {
            _state.value = AuthState.Unauthenticated
        }
    }.onFailure { e ->
        log.e(e) { "Account deletion failed" }
        _error.value = e.message ?: getString(Res.string.auth_account_deletion_failed)
    }

    fun clearError() {
        _error.value = null
    }

    fun setError(message: String) {
        _error.value = message
    }
}
