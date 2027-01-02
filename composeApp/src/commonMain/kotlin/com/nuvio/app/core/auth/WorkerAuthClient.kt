package com.nuvio.app.core.auth

import com.nuvio.app.core.network.createApiHttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal object WorkerAuthClient {
    private const val baseUrl = "https://clowphim-api.clowkhuux2707.workers.dev"
    private val client = createApiHttpClient()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun login(email: String, password: String): WorkerAuthResult =
        postCredentials("/login", email, password)

    suspend fun register(
        email: String,
        password: String,
        fullName: String,
        otp: String,
    ): WorkerAuthResult {
        val response = client.post("$baseUrl/register") {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    WorkerRegisterRequest(
                        email = email.trim(),
                        password = password,
                        fullName = fullName.trim(),
                        otp = otp,
                    ),
                ),
            )
        }
        return decode(response.status, response.bodyAsText())
    }

    suspend fun sendRegistrationOtp(email: String): WorkerOtpResult {
        val response = client.post("$baseUrl/auth/send-otp") {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            setBody(json.encodeToString(WorkerOtpRequest(email.trim())))
        }
        val payload = decodeResponse(response.status, response.bodyAsText())
        return WorkerOtpResult(
            message = payload.message.orEmpty(),
            expiresInSeconds = payload.expiresInSeconds ?: 300,
        )
    }

    suspend fun me(token: String): WorkerAuthResult {
        val response = client.get("$baseUrl/me") {
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
        }
        return decode(response.status, response.bodyAsText())
    }

    suspend fun redeemCode(token: String, code: String): WorkerRedeemResult {
        val response = client.post("$baseUrl/redeem") {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(json.encodeToString(WorkerRedeemRequest(code.trim())))
        }
        val payload = decodeResponse(response.status, response.bodyAsText())
        val newToken = payload.token?.takeIf { it.isNotBlank() }
            ?: throw WorkerAuthException(response.status.value, "Worker không trả về token mới.")
        val user = payload.user
            ?: throw WorkerAuthException(response.status.value, "Worker không trả về thông tin tài khoản.")
        val profiles = payload.profiles
            ?: throw WorkerAuthException(response.status.value, "Worker không trả về danh sách hồ sơ.")
        return WorkerRedeemResult(
            token = newToken,
            user = user,
            profiles = profiles,
            message = payload.message.orEmpty(),
        )
    }

    suspend fun profiles(token: String): List<WorkerProfile> {
        val response = client.get("$baseUrl/profiles") {
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
        }
        return decodeResponse(response.status, response.bodyAsText()).profiles
            ?: throw WorkerAuthException(response.status.value, "Worker không trả về danh sách hồ sơ.")
    }

    suspend fun createProfile(
        token: String,
        name: String,
        avatarUrl: String?,
        usesPrimaryAddons: Boolean,
    ): WorkerProfile {
        val response = client.post("$baseUrl/profiles") {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(json.encodeToString(WorkerProfileRequest(name, avatarUrl.orEmpty(), usesPrimaryAddons)))
        }
        return decodeResponse(response.status, response.bodyAsText()).profile
            ?: throw WorkerAuthException(response.status.value, "Worker không trả về hồ sơ vừa tạo.")
    }

    suspend fun updateProfile(
        token: String,
        profileId: String,
        name: String,
        avatarUrl: String?,
        usesPrimaryAddons: Boolean,
    ): WorkerProfile {
        val response = client.patch(profileUrl(profileId)) {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(json.encodeToString(WorkerProfileRequest(name, avatarUrl.orEmpty(), usesPrimaryAddons)))
        }
        return decodeResponse(response.status, response.bodyAsText()).profile
            ?: throw WorkerAuthException(response.status.value, "Worker không trả về hồ sơ đã cập nhật.")
    }

    suspend fun deleteProfile(token: String, profileId: String) {
        val response = client.delete(profileUrl(profileId)) {
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
        }
        decodeResponse(response.status, response.bodyAsText())
    }

    suspend fun avatarCatalog(): List<WorkerAvatar> {
        val response = client.get("$baseUrl/avatars") {
            accept(ContentType.Application.Json)
        }
        return decodeResponse(response.status, response.bodyAsText()).avatars
            ?: throw WorkerAuthException(response.status.value, "Worker không trả về danh sách avatar.")
    }

    internal suspend fun pullHistory(token: String, profileId: String): List<WorkerMediaItem> {
        val safeProfileId = requireSafeProfileId(profileId)
        val response = client.post("$baseUrl/history") {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(json.encodeToString(WorkerHistoryRequest(action = "list_home", profileId = safeProfileId)))
        }
        return decodeResponse(response.status, response.bodyAsText()).items
            ?: throw WorkerAuthException(response.status.value, "Worker không trả về lịch sử xem.")
    }

    internal suspend fun pushHistory(
        token: String,
        profileId: String,
        items: List<WorkerHistoryWrite>,
    ) {
        val safeProfileId = requireSafeProfileId(profileId)
        items.chunked(30).forEach { batch ->
            val response = client.post("$baseUrl/history") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                header("Authorization", "Bearer $token")
                setBody(
                    json.encodeToString(
                        WorkerHistoryRequest(
                            action = "sync_batch",
                            profileId = safeProfileId,
                            items = batch,
                        ),
                    ),
                )
            }
            decodeResponse(response.status, response.bodyAsText())
        }
    }

    internal suspend fun deleteHistory(token: String, profileId: String, movieSlug: String) {
        val safeProfileId = requireSafeProfileId(profileId)
        val response = client.post("$baseUrl/history") {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(
                json.encodeToString(
                    WorkerHistoryRequest(
                        action = "delete",
                        profileId = safeProfileId,
                        movieSlug = movieSlug,
                    ),
                ),
            )
        }
        decodeResponse(response.status, response.bodyAsText())
    }

    internal suspend fun pullBookmarks(token: String, profileId: String): List<WorkerMediaItem> {
        val safeProfileId = requireSafeProfileId(profileId)
        val response = client.get("$baseUrl/bookmarks?profile_id=$safeProfileId") {
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
        }
        return decodeResponse(response.status, response.bodyAsText()).items
            ?: throw WorkerAuthException(response.status.value, "Worker không trả về thư viện đã lưu.")
    }

    internal suspend fun addBookmark(
        token: String,
        profileId: String,
        movieSlug: String,
        movieName: String,
        type: String,
    ) {
        mutateBookmark(token, profileId, movieSlug, movieName, type, "add")
    }

    internal suspend fun removeBookmark(
        token: String,
        profileId: String,
        movieSlug: String,
        type: String,
    ) {
        mutateBookmark(token, profileId, movieSlug, "", type, "remove")
    }

    private suspend fun mutateBookmark(
        token: String,
        profileId: String,
        movieSlug: String,
        movieName: String,
        type: String,
        action: String,
    ) {
        val safeProfileId = requireSafeProfileId(profileId)
        val response = client.post("$baseUrl/bookmark") {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(
                json.encodeToString(
                    WorkerBookmarkRequest(
                        action = action,
                        profileId = safeProfileId,
                        movieSlug = movieSlug,
                        movieName = movieName,
                        type = type,
                    ),
                ),
            )
        }
        decodeResponse(response.status, response.bodyAsText())
    }

    private suspend fun postCredentials(path: String, email: String, password: String): WorkerAuthResult {
        val body = json.encodeToString(Credentials(email = email.trim(), password = password))
        val response = client.post("$baseUrl$path") {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            setBody(body)
        }
        return decode(response.status, response.bodyAsText())
    }

    private fun decode(status: HttpStatusCode, body: String): WorkerAuthResult {
        val response = decodeResponse(status, body)
        val token = response.token?.takeIf { it.isNotBlank() }
        val user = response.user ?: throw WorkerAuthException(status.value, "Worker không trả về thông tin tài khoản.")
        return WorkerAuthResult(token = token, user = user, profiles = response.profiles)
    }

    private fun decodeResponse(status: HttpStatusCode, body: String): WorkerResponse {
        val response = runCatching { json.decodeFromString<WorkerResponse>(body) }
            .getOrElse { throw WorkerAuthException(status.value, "Phản hồi Worker không hợp lệ.") }
        if (status.value !in 200..299 || response.status != "success") {
            throw WorkerAuthException(
                status.value,
                response.message ?: response.error ?: "Yêu cầu Worker thất bại.",
            )
        }
        return response
    }

    private fun profileUrl(profileId: String): String {
        return "$baseUrl/profiles/${requireSafeProfileId(profileId)}"
    }

    private fun requireSafeProfileId(profileId: String): String {
        val isSafeId = profileId.isNotBlank() && profileId.all {
            it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-'
        }
        if (!isSafeId) throw WorkerAuthException(400, "Mã hồ sơ Worker không hợp lệ.")
        return profileId
    }
}

@Serializable
private data class Credentials(
    val email: String,
    val password: String,
)

@Serializable
private data class WorkerRegisterRequest(
    val email: String,
    val password: String,
    @SerialName("full_name") val fullName: String,
    val otp: String,
)

@Serializable
private data class WorkerOtpRequest(
    val email: String,
)

@Serializable
private data class WorkerRedeemRequest(
    val code: String,
)

@Serializable
private data class WorkerResponse(
    val status: String? = null,
    val message: String? = null,
    val error: String? = null,
    @SerialName("expires_in_seconds") val expiresInSeconds: Int? = null,
    val token: String? = null,
    val user: WorkerUser? = null,
    val profiles: List<WorkerProfile>? = null,
    val profile: WorkerProfile? = null,
    val avatars: List<WorkerAvatar>? = null,
    val items: List<WorkerMediaItem>? = null,
)

@Serializable
internal data class WorkerMediaItem(
    val id: Long? = null,
    @SerialName("_id") val legacyId: String? = null,
    val slug: String? = null,
    val name: String? = null,
    @SerialName("movie_slug") val movieSlug: String? = null,
    @SerialName("movie_name") val movieName: String? = null,
    val type: String? = null,
    @SerialName("origin_name") val originName: String? = null,
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    @SerialName("progress_seconds") val progressSeconds: Long? = null,
    @SerialName("duration_seconds") val durationSeconds: Long? = null,
    @SerialName("updated_at") val updatedAt: Long? = null,
)

@Serializable
internal data class WorkerHistoryWrite(
    @SerialName("movie_slug") val movieSlug: String,
    @SerialName("movie_name") val movieName: String,
    @SerialName("origin_name") val originName: String,
    @SerialName("poster_url") val posterUrl: String,
    @SerialName("season_number") val seasonNumber: Int?,
    @SerialName("episode_number") val episodeNumber: Int?,
    @SerialName("progress_seconds") val progressSeconds: Long,
    @SerialName("duration_seconds") val durationSeconds: Long,
    @SerialName("updated_at") val updatedAt: Long,
    @SerialName("profile_id") val profileId: String,
)

@Serializable
private data class WorkerHistoryRequest(
    val action: String,
    @SerialName("profile_id") val profileId: String,
    val items: List<WorkerHistoryWrite>? = null,
    @SerialName("movie_slug") val movieSlug: String? = null,
)

@Serializable
private data class WorkerBookmarkRequest(
    val action: String,
    @SerialName("profile_id") val profileId: String,
    @SerialName("movie_slug") val movieSlug: String,
    @SerialName("movie_name") val movieName: String,
    val type: String,
)

@Serializable
internal data class WorkerProfile(
    val id: String,
    val name: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("use_primary_addons") val usesPrimaryAddons: Boolean = false,
    @SerialName("is_default") val isDefault: Boolean = false,
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("updated_at") val updatedAt: Long = 0,
)

@Serializable
internal data class WorkerAvatar(
    val id: String,
    val name: String,
    val url: String,
)

@Serializable
private data class WorkerProfileRequest(
    val name: String,
    @SerialName("avatar_url") val avatarUrl: String,
    @SerialName("use_primary_addons") val usesPrimaryAddons: Boolean,
)

@Serializable
internal data class WorkerUser(
    val id: Long,
    @SerialName("name") val fullName: String? = null,
    val email: String,
    val avatar: String? = null,
    val plan: String? = null,
    @SerialName("is_vip") val isVip: Boolean = false,
    @SerialName("vip_expires_at") val vipExpiresAt: Long? = null,
)

internal data class WorkerAuthResult(
    val token: String?,
    val user: WorkerUser,
    val profiles: List<WorkerProfile>?,
)

internal data class WorkerRedeemResult(
    val token: String,
    val user: WorkerUser,
    val profiles: List<WorkerProfile>,
    val message: String,
)

internal data class WorkerOtpResult(
    val message: String,
    val expiresInSeconds: Int,
)

@Serializable
internal data class StoredWorkerAuthSession(
    val token: String,
    val user: WorkerUser,
)

internal class WorkerAuthException(
    val statusCode: Int,
    override val message: String,
) : Exception(message)
