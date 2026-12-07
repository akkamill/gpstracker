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

/** Keeping a sign-in going and ending it, without any screen. */
interface TokenRenewal {
    suspend fun renew(refreshToken: String): Renewal

    /** Tells the sign-in service the sign-in is over, so the tokens stop working. Best effort. */
    suspend fun end(refreshToken: String)
}

/** How a visit to the sign-in page ended. */
sealed interface SignInOutcome {
    data class SignedIn(val tokens: SignInTokens) : SignInOutcome

    /** The driver closed the page. */
    data object Cancelled : SignInOutcome

    data class Failed(val failure: AuthFailure) : SignInOutcome
}

/**
 * Signing in on the sign-in service's own page, opened in a browser tab: the app never sees the
 * password, and "Sign in with Google" works there too.
 */
interface SignInService : TokenRenewal {
    /** Opens the sign-in page, or the page for a new account when [createAccount]. */
    fun signInIntent(createAccount: Boolean): Intent

    /** Reads what the page returned to the app ([data] is null when it returned nothing). */
    suspend fun finish(data: Intent?): SignInOutcome
}
