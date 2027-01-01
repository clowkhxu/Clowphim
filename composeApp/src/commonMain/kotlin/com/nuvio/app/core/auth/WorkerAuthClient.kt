package com.nuvio.app.core.auth

import com.nuvio.app.core.network.createApiHttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.get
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

    suspend fun register(email: String, password: String): WorkerAuthResult =
        postCredentials("/register", email, password)

    suspend fun me(token: String): WorkerAuthResult {
        val response = client.get("$baseUrl/me") {
            accept(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
        }
        return decode(response.status, response.bodyAsText())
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
        val response = runCatching { json.decodeFromString<WorkerResponse>(body) }
            .getOrElse { throw WorkerAuthException(status.value, "Phản hồi đăng nhập không hợp lệ.") }
        if (status.value !in 200..299 || response.status != "success") {
            throw WorkerAuthException(status.value, response.message ?: "Đăng nhập thất bại.")
        }
        val token = response.token?.takeIf { it.isNotBlank() }
        val user = response.user ?: throw WorkerAuthException(status.value, "Worker không trả về thông tin tài khoản.")
        return WorkerAuthResult(token = token, user = user)
    }
}

@Serializable
private data class Credentials(
    val email: String,
    val password: String,
)

@Serializable
private data class WorkerResponse(
    val status: String? = null,
    val message: String? = null,
    val token: String? = null,
    val user: WorkerUser? = null,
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
