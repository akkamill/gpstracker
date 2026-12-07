package com.example.gpstracker.server.auth

import com.auth0.jwk.Jwk
import com.auth0.jwk.JwkProvider
import com.auth0.jwk.SigningKeyNotFoundException
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.Date
import java.util.UUID

/**
 * A stand-in for the sign-in service in tests: it signs tokens with a key made for the test run,
 * the way Keycloak does, and the server checks them with the matching public key.
 */
object TestSignIn {
    const val ISSUER = "http://sign-in.test/realms/drivemetrics"
    const val AUDIENCE = "drivemetrics-server"
    private const val KEY_ID = "test-key"
    private const val RSA_BITS = 2048
    private const val LIFETIME_MS = 5 * 60_000L

    private val keys: KeyPair = newKeys()

    /** What the server under test trusts. */
    val issuer = TokenIssuer(ISSUER, AUDIENCE, publishedKeys(keys.public as RSAPublicKey))

    fun newKeys(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(RSA_BITS) }.genKeyPair()

    /** An access token as the sign-in service would give it to the driver [subject]. */
    fun token(
        subject: String,
        email: String? = "$subject@example.com",
        name: String? = "Driver",
        emailVerified: Boolean = true,
        issuer: String = ISSUER,
        audience: String = AUDIENCE,
        expiresAt: Date = Date(System.currentTimeMillis() + LIFETIME_MS),
        signedWith: KeyPair = keys,
    ): String = JWT.create()
        .withKeyId(KEY_ID)
        .withIssuer(issuer)
        .withAudience(audience)
        .withSubject(subject)
        .withClaim("email", email)
        .withClaim("email_verified", emailVerified)
        .withClaim("name", name)
        .withExpiresAt(expiresAt)
        .sign(Algorithm.RSA256(signedWith.public as RSAPublicKey, signedWith.private as RSAPrivateKey))

    /** A token for a new driver whose account id will be [account]. */
    fun token(account: UUID): String = token(account.toString())

    /** The public key as the service publishes it (a JSON Web Key). */
    private fun publishedKeys(key: RSAPublicKey): JwkProvider {
        // unsigned big-endian bytes, without the sign byte Java adds
        fun base64(n: BigInteger): String {
            val bytes = n.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        val jwk = Jwk.fromValues(
            mapOf(
                "kid" to KEY_ID,
                "kty" to "RSA",
                "alg" to "RS256",
                "use" to "sig",
                "n" to base64(key.modulus),
                "e" to base64(key.publicExponent),
            ),
        )
        return JwkProvider { id -> if (id == KEY_ID) jwk else throw SigningKeyNotFoundException("no key $id", null) }
    }
}
