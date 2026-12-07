package com.example.gpstracker.testing

import com.example.gpstracker.data.auth.Renewal
import com.example.gpstracker.data.auth.SignInTokens
import com.example.gpstracker.data.auth.TokenRenewal
import com.example.gpstracker.data.support.TokenProvider

/**
 * Tokens as a stand-in for the sign-in service would give them to [email]. [FakeServer] knows the
 * driver from the access token, "token-<email>".
 */
fun tokensFor(email: String, expiresAtMs: Long = Long.MAX_VALUE, generation: Int = 0) = SignInTokens(
    accessToken = "token-$email",
    accessExpiresAtMs = expiresAtMs,
    refreshToken = "refresh-$generation-$email",
)

/** A stand-in for the sign-in service's token renewal. */
class FakeTokenRenewal(private val clock: () -> Long = { 0L }) : TokenRenewal {
    /** What the next renewals answer; null renews normally for another [lifetimeMs]. */
    var answer: Renewal? = null
    var lifetimeMs = 5 * 60_000L

    /** Refresh tokens sent for renewal, and those ended (signed out). */
    val renewed = mutableListOf<String>()
    val ended = mutableListOf<String>()

    override suspend fun renew(refreshToken: String): Renewal {
        renewed += refreshToken
        answer?.let { return it }
        val generation = refreshToken.substringAfter("refresh-").substringBefore('-').toInt()
        val email = refreshToken.substringAfter("refresh-$generation-")
        return Renewal.Renewed(tokensFor(email, clock() + lifetimeMs, generation + 1))
    }

    override suspend fun end(refreshToken: String) {
        ended += refreshToken
    }
}

/** A token source for tests: [token] stands for the account too, so another token is another driver. */
fun tokensOf(token: () -> String?): TokenProvider = object : TokenProvider {
    override fun currentAccount(): String? = token()

    override suspend fun currentToken(): String? = token()
}
