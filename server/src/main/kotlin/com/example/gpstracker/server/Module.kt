package com.example.gpstracker.server

import com.example.gpstracker.model.api.ApiError
import com.example.gpstracker.model.api.HealthResponse
import com.example.gpstracker.model.api.RegisterRequest
import com.example.gpstracker.server.auth.AccountService
import com.example.gpstracker.server.auth.Driver
import com.example.gpstracker.server.auth.Registrations
import com.example.gpstracker.server.auth.SignedInUser
import com.example.gpstracker.server.auth.TokenIssuer
import com.example.gpstracker.server.auth.driverId
import com.example.gpstracker.server.reports.ReportService
import com.example.gpstracker.server.reports.roadReports
import com.example.gpstracker.server.support.SupportHub
import com.example.gpstracker.server.support.agentChat
import com.example.gpstracker.server.support.driverChat
import com.example.gpstracker.server.trips.TripStore
import com.example.gpstracker.server.trips.trips
import com.example.gpstracker.tracing.Tracing
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.http.content.staticResources
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.Json

/** An error that becomes a JSON [ApiError] response with [status]. */
class ApiException(val status: HttpStatusCode, val error: ApiError) : RuntimeException(error.code)

/** What the HTTP layer needs; [main] builds it with PostgreSQL, tests with fakes. */
class ServerDependencies(
    val accounts: AccountService,
    /** Who signs the tokens the server accepts (the sign-in service). */
    val signIn: TokenIssuer,
    val databaseUp: () -> Boolean,
    val support: SupportHub,
    val reports: ReportService,
    val trips: TripStore,
    /** The support team's key for the chat page; null turns the page's chat off. */
    val agentKey: String?,
    /** The app's Create account form; without a user directory it answers "not possible right now". */
    val registrations: Registrations = Registrations(null),
)

/**
 * The server's endpoints:
 *
 * - `GET  /health`              is the server up, and can it reach the database?
 * - `POST /api/auth/register`   the app's Create account form: creates the user in the sign-in service
 * - `GET  /api/me`              the signed-in account (needs "Authorization: Bearer <token>")
 * - `WS   /api/support/chat`    a driver's support chat (needs the token)
 * - `WS   /api/support/agent`   the support team's side of all chats (needs the team's key)
 * - `/api/reports`              shared road reports (see ReportRoutes)
 * - `/api/trips`                each driver's trip history (see TripRoutes)
 * - `GET  /support`             the support team's web page
 *
 * Tokens come from the sign-in service (Keycloak): accounts and passwords live there. A driver's
 * first request with a valid token creates their account here.
 */
fun Application.driveMetrics(deps: ServerDependencies) {
    val tracer = Tracing.tracer("server")

    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true })
    }
    install(StatusPages) {
        exception<ApiException> { call, e -> call.respond(e.status, e.error) }
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ApiError(ApiError.INVALID_INPUT, "The request could not be read."))
        }
        exception<Throwable> { call, e ->
            tracer.error("request failed", e, "path" to call.request.local.uri)
            call.respond(HttpStatusCode.InternalServerError, ApiError(ApiError.SERVER_ERROR, "Something went wrong on the server."))
        }
        status(HttpStatusCode.Unauthorized) { call, status ->
            call.respond(status, ApiError(ApiError.UNAUTHORIZED, "Sign in again."))
        }
    }
    install(WebSockets) {
        pingPeriod = PING_PERIOD
        timeout = PING_TIMEOUT
        maxFrameSize = MAX_FRAME_BYTES
    }
    install(Authentication) {
        jwt(TOKEN_AUTH) {
            // signature (the service's public key), issuer, audience and expiry
            verifier(deps.signIn.keys, deps.signIn.issuer) {
                withAudience(deps.signIn.audience)
                acceptLeeway(CLOCK_LEEWAY_S)
            }
            validate { credential ->
                val claims = credential.payload
                val subject = claims.subject ?: return@validate null
                val user = SignedInUser(
                    subject = subject,
                    email = claims.getClaim("email").asString(),
                    emailVerified = claims.getClaim("email_verified").asBoolean() == true,
                    name = claims.getClaim("name").asString(),
                )
                Driver.of { deps.accounts.accountFor(user) }
            }
        }
    }

    routing {
        get("/health") {
            val db = deps.databaseUp()
            call.respond(
                if (db) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable,
                HealthResponse(status = if (db) "ok" else "degraded", database = if (db) "up" else "down"),
            )
        }
        route("/api") {
            post("/auth/register") { call.respond(HttpStatusCode.Created, deps.registrations.register(call.receive<RegisterRequest>())) }
            authenticate(TOKEN_AUTH) {
                get("/me") { call.respond(deps.accounts.account(call.driverId())) }
                driverChat(deps.support)
            }
            agentChat(deps.support, deps.agentKey)
            roadReports(deps.reports, TOKEN_AUTH)
            trips(deps.trips, TOKEN_AUTH)
        }
        staticResources("/support", "support")
    }
}

private const val TOKEN_AUTH = "token"
private val PING_PERIOD = 15.seconds
private val PING_TIMEOUT = 30.seconds
private const val MAX_FRAME_BYTES = 64L * 1024

// the phone's and the sign-in service's clocks may differ a little
private const val CLOCK_LEEWAY_S = 30L
