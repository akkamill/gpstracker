package com.example.gpstracker.server.auth

import com.example.gpstracker.model.api.ApiError
import com.example.gpstracker.model.api.RegisterRequest
import com.example.gpstracker.model.api.RegisterResponse
import com.example.gpstracker.server.ApiException
import com.example.gpstracker.tracing.Tracing
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What happened to a new account in the sign-in service. */
sealed interface Registration {
    data object Created : Registration

    data object EmailTaken : Registration

    /** The service's password rules refused the password; [reason] says which one. */
    data class PasswordRefused(val reason: String) : Registration

    /** The service did not answer, or the server may not create users there. */
    data object Unavailable : Registration
}

/** Where new accounts are created: the sign-in service (Keycloak), or a stand-in in tests. */
fun interface UserDirectory {
    suspend fun create(firstName: String, lastName: String, email: String, password: String): Registration
}

/**
 * Creates users in the Keycloak realm at [realmUrl] through its admin API, signed in as the
 * server's own client ([clientId] with [clientSecret], allowed to manage users and nothing else).
 * The user can sign in at once; the email is not confirmed, so it cannot take over an older
 * account with the same email (see [AccountService]).
 *
 * Logs never contain names, emails or passwords.
 */
class KeycloakUserDirectory(
    private val realmUrl: String,
    private val clientId: String,
    private val clientSecret: String,
    private val http: HttpClient = defaultClient(),
    private val clock: () -> Long = System::currentTimeMillis,
) : UserDirectory {
    private val tracer = Tracing.tracer("server")
    private val usersUrl = realmUrl.replace("/realms/", "/admin/realms/") + "/users"
    private val tokenLock = Mutex()
    private var token: String? = null
    private var tokenValidUntilMs = 0L

    override suspend fun create(firstName: String, lastName: String, email: String, password: String): Registration = try {
        val response = http.post(usersUrl) {
            bearerAuth(serviceToken())
            contentType(ContentType.Application.Json)
            setBody(NewUser(email, email, firstName, lastName, credentials = listOf(Credential(value = password))))
        }
        when {
            response.status == HttpStatusCode.Created -> Registration.Created

            response.status == HttpStatusCode.Conflict -> Registration.EmailTaken

            response.status == HttpStatusCode.BadRequest -> Registration.PasswordRefused(reasonOf(response))

            else -> {
                tracer.warn("sign-in service refused a new user", "status" to response.status.value)
                Registration.Unavailable
            }
        }
    } catch (e: IOException) {
        tracer.warn("sign-in service unreachable", "reason" to e.javaClass.simpleName)
        Registration.Unavailable
    } catch (e: ServiceSignInException) {
        tracer.warn("server could not sign in to the sign-in service", "status" to e.status)
        Registration.Unavailable
    }

    /** The server's own access token (client credentials), kept until shortly before it runs out. */
    private suspend fun serviceToken(): String = tokenLock.withLock {
        token?.takeIf { clock() < tokenValidUntilMs }?.let { return@withLock it }
        val response = http.submitForm(
            "$realmUrl/protocol/openid-connect/token",
            parameters {
                append("grant_type", "client_credentials")
                append("client_id", clientId)
                append("client_secret", clientSecret)
            },
        )
        if (!response.status.isSuccess()) throw ServiceSignInException(response.status.value)
        val answer = response.body<ServiceToken>()
        token = answer.accessToken
        tokenValidUntilMs = clock() + (answer.expiresInS - EARLY_S).coerceAtLeast(0) * MS_PER_S
        answer.accessToken
    }

    /** Keycloak explains a refused password in "error_description" (or "errorMessage" in older versions). */
    private suspend fun reasonOf(response: HttpResponse): String {
        val body = runCatching { json.decodeFromString<JsonObject>(response.bodyAsText()) }.getOrNull()
        return listOf("error_description", "errorMessage")
            .firstNotNullOfOrNull { body?.get(it)?.jsonPrimitive?.content }
            ?: "The password does not meet the rules."
    }

    private class ServiceSignInException(val status: Int) : Exception("status $status")

    @Serializable
    private data class NewUser(
        val username: String,
        val email: String,
        val firstName: String,
        val lastName: String,
        val enabled: Boolean = true,
        val emailVerified: Boolean = false,
        val credentials: List<Credential>,
    )

    @Serializable
    private data class Credential(val type: String = "password", val value: String, val temporary: Boolean = false)

    @Serializable
    private data class ServiceToken(
        @SerialName("access_token") val accessToken: String,
        @SerialName("expires_in") val expiresInS: Long,
    )

    companion object {
        private const val EARLY_S = 30L
        private const val MS_PER_S = 1000L
        private const val TIMEOUT_MS = 10_000L

        // every field is sent, also those with default values: Keycloak would read a missing
        // "enabled" as false, and the new user could not sign in
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** The client for calls to Keycloak; tests pass a mock [engine]. */
        fun defaultClient(engine: HttpClientEngine = CIO.create()) = HttpClient(engine) {
            install(ContentNegotiation) { json(json) }
            install(HttpTimeout) { requestTimeoutMillis = TIMEOUT_MS }
            expectSuccess = false
        }
    }
}

/**
 * The app's Create account form: checks the input, then creates the user in the sign-in
 * service. The driver's account on this server is created on their first sign-in, as for
 * everyone else.
 */
class Registrations(private val users: UserDirectory?) {
    private val tracer = Tracing.tracer("server")

    suspend fun register(request: RegisterRequest): RegisterResponse {
        val first = request.firstName.trim()
        val last = request.lastName.trim()
        val email = request.email.trim().lowercase()
        when {
            first.isEmpty() || last.isEmpty() || first.length > MAX_NAME || last.length > MAX_NAME -> invalid(
                "Enter your first and last name.",
            )

            !EMAIL.matches(email) -> invalid("Enter a valid email address.")

            request.password.isEmpty() -> invalid("Enter a password.")
        }
        val directory = users ?: throw unavailable()
        return when (val result = directory.create(first, last, email, request.password)) {
            Registration.Created -> {
                tracer.info("user created in the sign-in service")
                RegisterResponse(email)
            }

            Registration.EmailTaken ->
                throw ApiException(HttpStatusCode.Conflict, ApiError(ApiError.EMAIL_TAKEN, "An account with this email already exists."))

            is Registration.PasswordRefused ->
                throw ApiException(HttpStatusCode.BadRequest, ApiError(ApiError.WEAK_PASSWORD, result.reason))

            Registration.Unavailable -> throw unavailable()
        }
    }

    private fun invalid(message: String): Nothing = throw ApiException(HttpStatusCode.BadRequest, ApiError(ApiError.INVALID_INPUT, message))

    private fun unavailable() =
        ApiException(HttpStatusCode.ServiceUnavailable, ApiError(ApiError.UNAVAILABLE, "Creating accounts is not possible right now."))

    private companion object {
        const val MAX_NAME = 80
        val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$")
    }
}
