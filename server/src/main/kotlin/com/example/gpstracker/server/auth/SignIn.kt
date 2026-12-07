package com.example.gpstracker.server.auth

import com.auth0.jwk.JwkProvider
import com.auth0.jwk.JwkProviderBuilder
import com.example.gpstracker.model.api.AccountInfo
import com.example.gpstracker.model.api.ApiError
import com.example.gpstracker.server.ApiException
import com.example.gpstracker.server.accounts.Account
import com.example.gpstracker.server.accounts.AccountRepository
import com.example.gpstracker.tracing.Tracing
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.principal
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Where sign-in tokens come from. The sign-in service (Keycloak) signs every access token with
 * its private key; the server checks the signature with the service's public keys ([keys]),
 * that the token was issued by [issuer], is meant for this server ([audience]) and has not
 * expired. The server never sees a password.
 */
class TokenIssuer(
    val issuer: String,
    val audience: String,
    val keys: JwkProvider,
) {
    companion object {
        private const val CACHED_KEYS = 10L
        private const val CACHE_HOURS = 24L
        private const val FETCHES_PER_MINUTE = 10L

        /**
         * The sign-in service at [issuer], whose public keys are fetched from [keysUrl] (inside
         * Docker the server reaches the service by another address than the app does). Keys are
         * cached, and a key the server has not seen (after the service rotates its keys) is
         * fetched at most [FETCHES_PER_MINUTE] times a minute.
         */
        fun remote(issuer: String, keysUrl: String, audience: String) = TokenIssuer(
            issuer = issuer,
            audience = audience,
            keys = JwkProviderBuilder(URI(keysUrl).toURL())
                .cached(CACHED_KEYS, CACHE_HOURS, TimeUnit.HOURS)
                .rateLimited(FETCHES_PER_MINUTE, 1, TimeUnit.MINUTES)
                .build(),
        )
    }
}

/** Who a valid token says the driver is. */
data class SignedInUser(
    val subject: String,
    val email: String?,
    val emailVerified: Boolean,
    val name: String?,
)

/**
 * The driver of a request with a valid token: their account, or why it could not be used (for
 * example, its email belongs to another account). The reason is kept here and raised by the
 * route, because an error while checking the token would only ever answer "401 Sign in again".
 */
class Driver(private val account: Result<UUID>) {
    companion object {
        suspend fun of(find: suspend () -> UUID): Driver = Driver(
            try {
                Result.success(find())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            },
        )
    }

    val accountId: UUID get() = account.getOrThrow()

    val accountIdOrNull: UUID? get() = account.getOrNull()
}

/** The signed-in driver's account id. Only for routes that need a sign-in. */
fun ApplicationCall.driverId(): UUID = principal<Driver>()!!.accountId

/** The driver's account id, or null when the request has no usable sign-in. */
fun ApplicationCall.driverIdOrNull(): UUID? = principal<Driver>()?.accountIdOrNull

/**
 * The server's own account for each signed-in driver, where their trips, reports and chats
 * belong.
 *
 * The first request of a new driver creates their account, with the sign-in service's user id
 * as account id. An older account (from before the sign-in service, such as the demo account)
 * is linked on its first sign-in, but only when the service has confirmed that the email is
 * theirs, so nobody can take over an account by registering its email. A name changed in the
 * sign-in service is copied here.
 *
 * Logs never contain emails or names.
 */
class AccountService(
    private val accounts: AccountRepository,
    /** Told about every new or newly linked account, for example to give the demo account its demo trips. */
    private val onFirstSignIn: suspend (Account) -> Unit = {},
) {
    private val tracer = Tracing.tracer("server")

    suspend fun accountFor(user: SignedInUser): UUID {
        accounts.findBySubject(user.subject)?.let { known ->
            val name = user.name?.trim()?.take(MAX_NAME)
            if (!name.isNullOrEmpty() && name != known.name) accounts.rename(known.id, name)
            return known.id
        }
        return firstSignIn(user)
    }

    suspend fun account(id: UUID): AccountInfo =
        accounts.findById(id)?.let { AccountInfo(it.id.toString(), it.name, it.email) }
            ?: throw ApiException(HttpStatusCode.NotFound, ApiError(ApiError.NOT_FOUND, "Account not found."))

    private suspend fun firstSignIn(user: SignedInUser): UUID {
        val email = user.email?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: throw ApiException(HttpStatusCode.Forbidden, ApiError(ApiError.INVALID_INPUT, "Your sign-in has no email address."))
        val older = accounts.findByEmail(email)
        if (older != null) {
            if (older.subject != null || !user.emailVerified) {
                tracer.warn("first sign-in refused: the email belongs to another account")
                throw ApiException(
                    HttpStatusCode.Conflict,
                    ApiError(ApiError.EMAIL_TAKEN, "An account with this email already exists. Confirm your email to use it."),
                )
            }
            accounts.link(older.id, user.subject)
            tracer.info("older account linked to its sign-in", "account" to older.id)
            onFirstSignIn(older.copy(subject = user.subject))
            return older.id
        }

        val id = runCatching { UUID.fromString(user.subject) }.getOrElse { UUID.randomUUID() }
        val name = user.name?.trim()?.take(MAX_NAME)?.takeIf { it.isNotEmpty() } ?: email.substringBefore('@')
        val account = Account(id, user.subject, email, name)
        if (!accounts.insert(account)) {
            // two first requests at the same time: the other one created it
            return accounts.findBySubject(user.subject)?.id
                ?: throw ApiException(HttpStatusCode.Conflict, ApiError(ApiError.EMAIL_TAKEN, "An account with this email already exists."))
        }
        tracer.info("account created", "account" to id)
        onFirstSignIn(account)
        return id
    }

    private companion object {
        const val MAX_NAME = 80
    }
}

/** The account shown in the README for trying the app. It lives in the sign-in service; the server gives it demo trips. */
object DemoAccount {
    const val EMAIL = "demo@drivemetrics.app"
}
