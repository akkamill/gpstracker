package com.example.gpstracker.server

import com.example.gpstracker.server.accounts.Account
import com.example.gpstracker.server.accounts.PostgresAccountRepository
import com.example.gpstracker.server.auth.AccountService
import com.example.gpstracker.server.auth.DemoAccount
import com.example.gpstracker.server.auth.KeycloakUserDirectory
import com.example.gpstracker.server.auth.Registrations
import com.example.gpstracker.server.auth.TokenIssuer
import com.example.gpstracker.server.db.Database
import com.example.gpstracker.server.reports.PostgresReportStore
import com.example.gpstracker.server.reports.ReportService
import com.example.gpstracker.server.support.PostgresSupportRepository
import com.example.gpstracker.server.support.SupportHub
import com.example.gpstracker.server.trips.PostgresTripStore
import com.example.gpstracker.simulator.history.DemoHistory
import com.example.gpstracker.simulator.vehicle.CommunityReports
import com.example.gpstracker.tracing.ConsoleSink
import com.example.gpstracker.tracing.Tracing
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Eight weeks of demo trips for the demo account, the first time it signs in. The account
 * itself (email and password) is in the sign-in service.
 */
private suspend fun addDemoTrips(account: Account, trips: PostgresTripStore) {
    if (account.email != DemoAccount.EMAIL || trips.count(account.id) > 0) return
    val history = DemoHistory.build(System.currentTimeMillis(), idPrefix = "demo-account")
    history.forEach { trips.save(account.id, it) }
    Tracing.tracer("server").info("demo trips added", "trips" to history.size)
}

private val DEMO_REPORT_CHECK = 10.minutes

/** Puts the demo reports back whenever they expired or were voted away. */
private fun keepDemoReports(reports: ReportService) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    scope.launch {
        while (isActive) {
            runCatching { reports.refreshDemoReports(CommunityReports.demo(System.currentTimeMillis())) }
                .onFailure { Tracing.tracer("server").error("demo reports not refreshed", it) }
            delay(DEMO_REPORT_CHECK)
        }
    }
}

/** Starts the server: settings from the environment, database migrations, then HTTP. */
fun main() {
    Tracing.install(ConsoleSink())
    val tracer = Tracing.tracer("server")
    val config = ServerConfig.fromEnvironment()
    val dataSource = Database.connect(config.databaseUrl, config.databaseUser, config.databasePassword)
    val migrations = Database.migrate(dataSource)
    tracer.info("database ready", "migrationsRun" to migrations)

    val tripStore = PostgresTripStore(dataSource)
    val accounts = AccountService(PostgresAccountRepository(dataSource)) { account ->
        if (config.seedDemoAccount) addDemoTrips(account, tripStore)
    }
    val deps = ServerDependencies(
        accounts = accounts,
        signIn = TokenIssuer.remote(config.oidcIssuer, config.oidcJwksUrl, config.oidcAudience),
        registrations = Registrations(
            config.oidcClientSecret?.let { KeycloakUserDirectory(config.oidcInternalUrl, config.oidcClientId, it) },
        ),
        databaseUp = { Database.isUp(dataSource) },
        support = SupportHub(PostgresSupportRepository(dataSource)),
        reports = ReportService(PostgresReportStore(dataSource)),
        trips = tripStore,
        agentKey = config.supportAgentKey,
    )
    if (config.seedDemoReports) keepDemoReports(deps.reports)
    tracer.info(
        "server starting",
        "port" to config.port,
        "signIn" to config.oidcIssuer,
        "createAccount" to (config.oidcClientSecret != null),
    )
    embeddedServer(Netty, port = config.port) { driveMetrics(deps) }.start(wait = true)
}
