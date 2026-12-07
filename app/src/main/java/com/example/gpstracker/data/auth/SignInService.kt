package com.example.gpstracker.data.auth

import android.content.Intent

/**
 * What the sign-in service (Keycloak) gives after a sign-in. The [accessToken] goes with every
 * request to the server and works for a few minutes; the [refreshToken] gets a new one without
 * asking the driver again, for as long as the sign-in lasts.
 */
data class SignInTokens(
    val accessToken: String,
    val accessExpiresAtMs: Long,
    val refreshToken: String,
) {
    override fun toString() = "SignInTokens(accessToken=***, accessExpiresAtMs=$accessExpiresAtMs, refreshToken=***)"
}

/** The answer when asking for a new access token. */
sealed interface Renewal {
    data class Renewed(val tokens: SignInTokens) : Renewal

    /** The sign-in is over (signed out elsewhere, unused for too long, account removed): sign in again. */
    data object Ended : Renewal

    /** No answer from the sign-in service; the old token stays until the next try. */
    data object Unreachable : Renewal
}

/** Calls to the sign-in service in the background, without any page or screen of its own. */
interface TokenService {
    /**
     * Signs in with the email and password from the app's own form: they go straight to the
     * sign-in service's token endpoint (OAuth 2.0 password grant), which answers with tokens.
     */
    suspend fun signIn(email: String, password: String): SignInOutcome

    suspend fun renew(refreshToken: String): Renewal

    /** Tells the sign-in service the sign-in is over, so the tokens stop working. Best effort. */
    suspend fun end(refreshToken: String)
}

/** How a sign-in ended. */
sealed interface SignInOutcome {
    data class SignedIn(val tokens: SignInTokens) : SignInOutcome

    /** The driver closed Google's page. */
    data object Cancelled : SignInOutcome

    data class Failed(val failure: AuthFailure) : SignInOutcome
}

/**
 * Signing in through the sign-in service: in the background with the app's own form, or with
 * Google, whose page opens in a browser tab (the sign-in service's own page is skipped).
 */
interface SignInService : TokenService {
    /** Opens Google's sign-in page; the result comes back through [finish]. */
    fun googleSignInIntent(): Intent

    /** Reads what Google's page returned to the app ([data] is null when it returned nothing). */
    suspend fun finish(data: Intent?): SignInOutcome
}
