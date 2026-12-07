package com.example.gpstracker.server.auth

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.net.ConnectException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The calls to Keycloak's admin API, against a stand-in that answers like Keycloak. */
class KeycloakUserDirectoryTest {
    private val realm = "http://keycloak.test/realms/drivemetrics"
    private val requests = mutableListOf<String>()
    private var now = 0L
    private var usersAnswer: MockRequestHandleScope.() -> HttpResponseData = { respond("", HttpStatusCode.Created) }
    private var tokenStatus = HttpStatusCode.OK

    private val engine = MockEngine { request ->
        requests += listOfNotNull(request.method.value, request.url.toString(), request.headers[HttpHeaders.Authorization], body(request))
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        when (request.url.encodedPath) {
            "/realms/drivemetrics/protocol/openid-connect/token" ->
                respond("""{"access_token":"service-token","expires_in":300}""", tokenStatus, json)

            "/admin/realms/drivemetrics/users" -> usersAnswer()

            else -> respond("", HttpStatusCode.NotFound)
        }
    }

    private val directory = KeycloakUserDirectory(
        realm,
        "drivemetrics-server",
        "s3cret",
        http = KeycloakUserDirectory.defaultClient(engine),
        clock = { now },
    )

    private suspend fun body(request: HttpRequestData) = String(request.body.toByteArray())

    private fun create() = runBlocking { directory.create("Ona", "Petraitė", "ona@example.com", "ona12345") }

    @Test
    fun `a new user is created with the server's own token`() {
        assertEquals(Registration.Created, create())
        assertEquals(
            "POST http://keycloak.test/realms/drivemetrics/protocol/openid-connect/token " +
                "grant_type=client_credentials&client_id=drivemetrics-server&client_secret=s3cret",
            requests[0],
        )
        val create = requests[1]
        assertTrue(create, create.startsWith("POST http://keycloak.test/admin/realms/drivemetrics/users Bearer service-token"))
        listOf(
            "\"username\":\"ona@example.com\"",
            "\"firstName\":\"Ona\"",
            "\"lastName\":\"Petraitė\"",
            "\"enabled\":true",
            "\"emailVerified\":false",
            "\"type\":\"password\"",
            "\"value\":\"ona12345\"",
            "\"temporary\":false",
        ).forEach { assertTrue("$it in $create", it in create) }
    }

    @Test
    fun `the server's token is reused until shortly before it runs out`() {
        create()
        create()
        assertEquals(1, requests.count { "openid-connect/token" in it })
        now += 271_000 // 29 s left of 300
        create()
        assertEquals(2, requests.count { "openid-connect/token" in it })
    }

    @Test
    fun `keycloak's answers become results`() {
        usersAnswer = { respond("""{"errorMessage":"User exists with same email"}""", HttpStatusCode.Conflict, json) }
        assertEquals(Registration.EmailTaken, create())

        usersAnswer = {
            respond(
                """{"error":"invalidPasswordMinLengthMessage","error_description":"Invalid password: minimum length 8."}""",
                HttpStatusCode.BadRequest,
                json,
            )
        }
        assertEquals(Registration.PasswordRefused("Invalid password: minimum length 8."), create())

        usersAnswer = { respond("", HttpStatusCode.Forbidden) }
        assertEquals(Registration.Unavailable, create())

        usersAnswer = { throw ConnectException("refused") }
        assertEquals(Registration.Unavailable, create())
    }

    @Test
    fun `a wrong server secret means unavailable`() {
        tokenStatus = HttpStatusCode.Unauthorized
        assertEquals(Registration.Unavailable, create())
        assertEquals("no user created without a token", 1, requests.size)
    }

    private companion object {
        val json = headersOf(HttpHeaders.ContentType, "application/json")
    }
}
