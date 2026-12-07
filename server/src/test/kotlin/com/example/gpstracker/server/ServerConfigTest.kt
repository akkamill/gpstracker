package com.example.gpstracker.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerConfigTest {
    private val env = mapOf(
        "DATABASE_URL" to "jdbc:postgresql://db:5432/drivemetrics",
        "DATABASE_USER" to "drivemetrics",
        "DATABASE_PASSWORD" to "db-password",
        "OIDC_ISSUER" to "https://sign-in.example.org/realms/drivemetrics/",
    )

    @Test
    fun `reads the environment with sensible defaults`() {
        val config = ServerConfig.fromEnvironment(env)
        assertEquals(8080, config.port)
        assertEquals("https://sign-in.example.org/realms/drivemetrics", config.oidcIssuer)
        assertEquals("https://sign-in.example.org/realms/drivemetrics/protocol/openid-connect/certs", config.oidcJwksUrl)
        assertEquals("drivemetrics-server", config.oidcAudience)
        assertFalse(config.seedDemoAccount)
        assertTrue(ServerConfig.fromEnvironment(env + ("SEED_DEMO_ACCOUNT" to "true")).seedDemoAccount)
        assertEquals(9000, ServerConfig.fromEnvironment(env + ("PORT" to "9000")).port)
        assertEquals(
            "http://keycloak:8080/certs",
            ServerConfig.fromEnvironment(env + ("OIDC_JWKS_URL" to "http://keycloak:8080/certs")).oidcJwksUrl,
        )
    }

    @Test
    fun `inside Docker the server reaches the sign-in service by another address`() {
        val config = ServerConfig.fromEnvironment(
            env + ("OIDC_INTERNAL_URL" to "http://keycloak:8080/realms/drivemetrics") + ("OIDC_CLIENT_SECRET" to "s3cret"),
        )
        assertEquals("https://sign-in.example.org/realms/drivemetrics", config.oidcIssuer)
        assertEquals("http://keycloak:8080/realms/drivemetrics/protocol/openid-connect/certs", config.oidcJwksUrl)
        assertEquals("drivemetrics-server", config.oidcClientId)
        assertEquals("s3cret", config.oidcClientSecret)
        assertEquals(null, ServerConfig.fromEnvironment(env).oidcClientSecret)
    }

    @Test
    fun `refuses to start without a database or a sign-in service`() {
        assertThrows(IllegalStateException::class.java) { ServerConfig.fromEnvironment(env - "DATABASE_URL") }
        assertThrows(IllegalStateException::class.java) { ServerConfig.fromEnvironment(env - "OIDC_ISSUER") }
    }

    @Test
    fun `secrets are not printed`() {
        val text = ServerConfig.fromEnvironment(env + ("OIDC_CLIENT_SECRET" to "s3cret")).toString()
        assertFalse("db-password" in text || "s3cret" in text)
    }
}
