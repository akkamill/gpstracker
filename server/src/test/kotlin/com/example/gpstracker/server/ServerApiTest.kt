package com.example.gpstracker.server

import com.example.gpstracker.model.api.AccountInfo
import com.example.gpstracker.model.api.ApiError
import com.example.gpstracker.model.api.HealthResponse
import com.example.gpstracker.model.api.RegisterRequest
import com.example.gpstracker.model.api.RegisterResponse
import com.example.gpstracker.server.accounts.Account
import com.example.gpstracker.server.accounts.InMemoryAccountRepository
import com.example.gpstracker.server.auth.AccountService
import com.example.gpstracker.server.auth.Registration
import com.example.gpstracker.server.auth.Registrations
import com.example.gpstracker.server.auth.TestSignIn
import com.example.gpstracker.server.auth.UserDirectory
import com.example.gpstracker.server.reports.InMemoryReportStore
import com.example.gpstracker.server.reports.ReportService
import com.example.gpstracker.server.support.InMemorySupportRepository
import com.example.gpstracker.server.support.SupportHub
import com.example.gpstracker.server.trips.InMemoryTripStore
import com.example.gpstracker.tracing.MemorySink
import com.example.gpstracker.tracing.Tracing
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The HTTP API end to end, with accounts in memory instead of PostgreSQL. */
class ServerApiTest {
    private val sink = MemorySink()
    private var databaseUp = true
    private val accounts = InMemoryAccountRepository()
    private val ona = UUID.randomUUID().toString()

    /** The sign-in service's users, as the server creates them; null when the service is down. */
    private val created = mutableListOf<String>()
    private var users: UserDirectory? = UserDirectory { first, last, email, password ->
        when {
            password.length < 8 -> Registration.PasswordRefused("Invalid password: minimum length 8.")
            created.any { it.endsWith(" $email") } -> Registration.EmailTaken
            else -> Registration.Created.also { created += "$first $last $email" }
        }
    }

    @Before
    fun setUp() {
        Tracing.reset()
        Tracing.install(sink)
    }

    @After
    fun tearDown() = Tracing.reset()

    private fun api(test: suspend ApplicationTestBuilder.(HttpClient) -> Unit) = testApplication {
        application {
            driveMetrics(
                ServerDependencies(
                    accounts = AccountService(accounts),
                    signIn = TestSignIn.issuer,
                    databaseUp = { databaseUp },
                    reports = ReportService(InMemoryReportStore()),
                    trips = InMemoryTripStore(),
                    support = SupportHub(InMemorySupportRepository()),
                    agentKey = null,
                    registrations = Registrations { first, last, email, password ->
                        users?.create(first, last, email, password) ?: Registration.Unavailable
                    },
                ),
            )
        }
        test(createClient { install(ContentNegotiation) { json() } })
    }

    private suspend fun HttpClient.me(token: String?) = get("/api/me") { token?.let { bearerAuth(it) } }

    @Test
    fun `health says whether the database answers`() = api { client ->
        assertEquals(HealthResponse("ok", "up"), client.get("/health").body<HealthResponse>())
        databaseUp = false
        val down = client.get("/health")
        assertEquals(HttpStatusCode.ServiceUnavailable, down.status)
        assertEquals("down", down.body<HealthResponse>().database)
    }

    @Test
    fun `a driver's first request creates their account`() = api { client ->
        val me = client.me(TestSignIn.token(ona, email = "Ona@Example.com", name = "Ona"))
        assertEquals(HttpStatusCode.OK, me.status)
        assertEquals(AccountInfo(ona, "Ona", "ona@example.com"), me.body<AccountInfo>())
        // the same driver again: the same account, with the name as changed in the sign-in service
        assertEquals("Ona P.", client.me(TestSignIn.token(ona, name = "Ona P.")).body<AccountInfo>().name)
    }

    @Test
    fun `only tokens the sign-in service made for this server are accepted`() = api { client ->
        val refused = listOf(
            null,
            "not-a-token",
            TestSignIn.token(ona, signedWith = TestSignIn.newKeys()),
            TestSignIn.token(ona, issuer = "http://elsewhere.test/realms/drivemetrics"),
            TestSignIn.token(ona, audience = "another-app"),
            TestSignIn.token(ona, expiresAt = Date(System.currentTimeMillis() - 5 * 60_000L)),
        )
        refused.forEach { token ->
            val answer = client.me(token)
            assertEquals("token $token", HttpStatusCode.Unauthorized, answer.status)
            assertEquals(ApiError.UNAUTHORIZED, answer.body<ApiError>().code)
        }
        assertEquals(HttpStatusCode.OK, client.me(TestSignIn.token(ona)).status)
    }

    @Test
    fun `an older account is linked only through a confirmed email`() = api { client ->
        val older = Account(UUID.randomUUID(), subject = null, email = "jonas@example.com", name = "Jonas")
        runBlocking { accounts.insert(older) }

        val unconfirmed = client.me(TestSignIn.token("someone-else", email = "jonas@example.com", emailVerified = false))
        assertEquals(HttpStatusCode.Conflict, unconfirmed.status)
        assertEquals(ApiError.EMAIL_TAKEN, unconfirmed.body<ApiError>().code)

        val confirmed = client.me(TestSignIn.token("jonas-in-sign-in", email = "jonas@example.com", name = "Jonas"))
        assertEquals(older.id.toString(), confirmed.body<AccountInfo>().id)
        // once linked, nobody else can take it over, confirmed or not
        assertEquals(HttpStatusCode.Conflict, client.me(TestSignIn.token("third", email = "jonas@example.com")).status)
    }

    @Test
    fun `a sign-in without an email cannot create an account`() = api { client ->
        assertEquals(HttpStatusCode.Forbidden, client.me(TestSignIn.token(ona, email = null)).status)
    }

    @Test
    fun `the old password endpoints are gone`() = api { client ->
        listOf("/api/auth/sign-up", "/api/auth/sign-in").forEach { assertEquals(HttpStatusCode.NotFound, client.post(it).status) }
    }

    private suspend fun HttpClient.register(request: RegisterRequest) = post("/api/auth/register") {
        contentType(ContentType.Application.Json)
        setBody(request)
    }

    private val newOna = RegisterRequest(" Ona ", "Petraitė", " Ona@Example.com ", "ona12345")

    @Test
    fun `create account makes the user in the sign-in service`() = api { client ->
        val answer = client.register(newOna)
        assertEquals(HttpStatusCode.Created, answer.status)
        assertEquals(RegisterResponse("ona@example.com"), answer.body<RegisterResponse>())
        assertEquals(listOf("Ona Petraitė ona@example.com"), created)
        // no account on this server yet: that comes with the first sign-in
        assertEquals(null, accounts.findByEmail("ona@example.com"))
    }

    @Test
    fun `create account explains what is wrong`() = api { client ->
        client.register(newOna)
        val cases = listOf(
            newOna to (HttpStatusCode.Conflict to ApiError.EMAIL_TAKEN),
            newOna.copy(email = "jonas@example.com", password = "short") to (HttpStatusCode.BadRequest to ApiError.WEAK_PASSWORD),
            newOna.copy(lastName = " ") to (HttpStatusCode.BadRequest to ApiError.INVALID_INPUT),
            newOna.copy(email = "ona@") to (HttpStatusCode.BadRequest to ApiError.INVALID_INPUT),
        )
        cases.forEach { (request, expected) ->
            val answer = client.register(request)
            assertEquals("$request", expected, answer.status to answer.body<ApiError>().code)
        }
        assertEquals("Invalid password: minimum length 8.", client.register(cases[1].first).body<ApiError>().message)
        users = null
        assertEquals(HttpStatusCode.ServiceUnavailable, client.register(newOna.copy(email = "x@example.com")).status)
    }

    @Test
    fun `logs never contain emails, names or tokens`() = api { client ->
        val token = TestSignIn.token(ona, email = "ona@example.com", name = "Ona")
        client.me(token)
        client.me(TestSignIn.token("x", email = "ona@example.com", emailVerified = false))
        val logs = sink.records.value.joinToString("\n") { it.format() }
        assertTrue(logs.contains("account created"))
        listOf("@", "Ona", token).forEach { assertTrue("logs contain $it", it !in logs) }
    }
}
