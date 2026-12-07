package com.example.gpstracker.data.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import com.example.gpstracker.tracing.Tracing
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.openid.appauth.AppAuthConfiguration
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.GrantTypeValues
import net.openid.appauth.ResponseTypeValues
import net.openid.appauth.TokenRequest
import net.openid.appauth.TokenResponse
import net.openid.appauth.connectivity.ConnectionBuilder
import net.openid.appauth.connectivity.DefaultConnectionBuilder

/**
 * Sign-in with OAuth 2.0 and OpenID Connect against the realm at [issuer] (Keycloak), using the
 * AppAuth library. Everything happens in the background, so the driver only sees the app:
 *
 * - the app's own form: email and password go straight to the token endpoint (password grant)
 * - Google: Google's page opens in a browser tab (Custom Tab); the sign-in service passes the
 *   driver on to Google at once and returns a code, which is exchanged for tokens with PKCE, so a
 *   stolen code is useless without this app's secret one-time value
 *
 * The app is a "public" client: it holds no client secret.
 *
 * A plain http address is accepted only so the sign-in service can run on this computer during
 * development; a live one is always https.
 *
 * Logs never contain tokens.
 */
class AppAuthSignInService(
    context: Context,
    private val issuer: String,
    private val clientId: String = CLIENT_ID,
    private val redirectUri: Uri = REDIRECT_URI.toUri(),
) : SignInService {
    private val tracer = Tracing.tracer("auth")
    private val local = issuer.startsWith("http://")
    private val connections: ConnectionBuilder = if (local) PlainConnectionBuilder else DefaultConnectionBuilder.INSTANCE

    private val endpoints = AuthorizationServiceConfiguration(
        "$issuer/protocol/openid-connect/auth".toUri(),
        "$issuer/protocol/openid-connect/token".toUri(),
        null,
        "$issuer/protocol/openid-connect/logout".toUri(),
    )

    private val service = AuthorizationService(
        context.applicationContext,
        AppAuthConfiguration.Builder()
            .setConnectionBuilder(connections)
            .setSkipIssuerHttpsCheck(local)
            .build(),
    )

    override suspend fun signIn(email: String, password: String): SignInOutcome {
        val request = TokenRequest.Builder(endpoints, clientId)
            .setGrantType(PASSWORD_GRANT)
            // offline_access: the sign-in lasts until signed out or unused for weeks
            .setScope(SCOPES)
            .setAdditionalParameters(mapOf("username" to email, "password" to password))
            .build()
        return when (val result = tokenRequest(request)) {
            is TokenResult.Ok -> result.tokens(fallbackRefresh = null)?.let { SignInOutcome.SignedIn(it) }
                ?: SignInOutcome.Failed(AuthFailure.ServerError)

            is TokenResult.Error -> {
                tracer.warn("password sign-in refused", "type" to result.error.type, "code" to result.error.code)
                SignInOutcome.Failed(passwordFailureOf(result.error))
            }
        }
    }

    override fun googleSignInIntent(): Intent {
        val request = AuthorizationRequest.Builder(endpoints, clientId, ResponseTypeValues.CODE, redirectUri)
            .setScope(SCOPES)
            // "login": never reuse an earlier sign-in silently, so another account can be chosen
            .setPrompt(PROMPT_LOGIN)
            // straight on to Google: the sign-in service's own page is skipped
            .setAdditionalParameters(mapOf("kc_idp_hint" to GOOGLE))
            .build()
        return service.getAuthorizationRequestIntent(request)
    }

    override suspend fun finish(data: Intent?): SignInOutcome {
        val response = data?.let { AuthorizationResponse.fromIntent(it) }
        if (response == null) {
            val error = data?.let { AuthorizationException.fromIntent(it) }
            return when {
                error == null || error == AuthorizationException.GeneralErrors.USER_CANCELED_AUTH_FLOW -> SignInOutcome.Cancelled

                else -> {
                    tracer.warn("sign-in page failed", "type" to error.type, "code" to error.code)
                    SignInOutcome.Failed(failureOf(error))
                }
            }
        }
        return when (val result = tokenRequest(response.createTokenExchangeRequest())) {
            is TokenResult.Ok -> result.tokens(fallbackRefresh = null)?.let { SignInOutcome.SignedIn(it) }
                ?: SignInOutcome.Failed(AuthFailure.ServerError)

            is TokenResult.Error -> {
                tracer.warn("sign-in code not exchanged", "type" to result.error.type, "code" to result.error.code)
                SignInOutcome.Failed(failureOf(result.error))
            }
        }
    }

    override suspend fun renew(refreshToken: String): Renewal {
        val request = TokenRequest.Builder(endpoints, clientId)
            .setGrantType(GrantTypeValues.REFRESH_TOKEN)
            .setRefreshToken(refreshToken)
            .build()
        return when (val result = tokenRequest(request)) {
            // the service may or may not hand out a new refresh token; without one the old one stays
            is TokenResult.Ok -> result.tokens(fallbackRefresh = refreshToken)?.let { Renewal.Renewed(it) } ?: Renewal.Ended

            is TokenResult.Error -> if (result.error.type == AuthorizationException.TYPE_OAUTH_TOKEN_ERROR) {
                tracer.info("sign-in ended by the sign-in service", "code" to result.error.code)
                Renewal.Ended
            } else {
                Renewal.Unreachable
            }
        }
    }

    override suspend fun end(refreshToken: String) {
        withContext(Dispatchers.IO) {
            try {
                val body = "client_id=${encode(clientId)}&token=${encode(refreshToken)}&token_type_hint=refresh_token"
                val connection = connections.openConnection("$issuer/protocol/openid-connect/revoke".toUri())
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.outputStream.use { it.write(body.toByteArray()) }
                val status = connection.responseCode
                connection.disconnect()
                tracer.info("sign-in ended", "status" to status)
            } catch (e: IOException) {
                // offline: the sign-in runs out by itself after weeks unused
                tracer.warn("sign-in not ended at the sign-in service", "reason" to e.javaClass.simpleName)
            }
        }
    }

    private sealed interface TokenResult {
        class Ok(private val response: TokenResponse) : TokenResult {
            fun tokens(fallbackRefresh: String?): SignInTokens? {
                val access = response.accessToken ?: return null
                val refresh = response.refreshToken ?: fallbackRefresh ?: return null
                return SignInTokens(access, response.accessTokenExpirationTime ?: 0L, refresh)
            }
        }

        class Error(val error: AuthorizationException) : TokenResult
    }

    private suspend fun tokenRequest(request: TokenRequest): TokenResult = suspendCancellableCoroutine { done ->
        service.performTokenRequest(request) { response, error ->
            done.resume(
                when {
                    response != null -> TokenResult.Ok(response)
                    else -> TokenResult.Error(error ?: AuthorizationException.GeneralErrors.SERVER_ERROR)
                },
            )
        }
    }

    /**
     * "invalid_grant" is a wrong email or password, or an account that cannot sign in yet; the
     * service says which in its description.
     */
    private fun passwordFailureOf(error: AuthorizationException): AuthFailure = when {
        error.type != AuthorizationException.TYPE_OAUTH_TOKEN_ERROR -> failureOf(error)

        error.error == INVALID_GRANT && error.errorDescription?.contains(
            "credentials",
            ignoreCase = true,
        ) == true -> AuthFailure.InvalidCredentials

        else -> AuthFailure.SignInFailed
    }

    private fun failureOf(error: AuthorizationException): AuthFailure {
        val offline = error.type == AuthorizationException.TYPE_GENERAL_ERROR &&
            error.code == AuthorizationException.GeneralErrors.NETWORK_ERROR.code
        return if (offline) AuthFailure.ServerUnreachable else AuthFailure.SignInFailed
    }

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())

    /** Opens http and https connections alike; only for a sign-in service on this computer. */
    private object PlainConnectionBuilder : ConnectionBuilder {
        override fun openConnection(uri: Uri): HttpURLConnection = (URL(uri.toString()).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = false
        }
    }

    companion object {
        /** The app's client in the realm (see keycloak/drivemetrics-realm.json). */
        const val CLIENT_ID = "drivemetrics-app"
        const val REDIRECT_URI = "com.example.gpstracker:/oauth2redirect"
        private const val SCOPES = "openid profile email offline_access"
        private const val PROMPT_LOGIN = "login"
        private const val GOOGLE = "google"

        // the OAuth 2.0 password grant; AppAuth has no constant for it
        private const val PASSWORD_GRANT = "password"
        private const val INVALID_GRANT = "invalid_grant"
        private const val TIMEOUT_MS = 15_000
    }
}
