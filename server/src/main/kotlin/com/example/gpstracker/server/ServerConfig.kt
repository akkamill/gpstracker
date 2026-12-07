package com.example.gpstracker.server

/**
 * Settings of the server, read from environment variables so the same build runs on a laptop,
 * in Docker and on a cloud host. `compose.yaml` sets them for the local containers.
 */
data class ServerConfig(
    val port: Int,
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    /** The sign-in service whose tokens the server accepts, exactly as written in the tokens ("iss"). */
    val oidcIssuer: String,
    /** The same realm as the server reaches it (inside Docker another address than the phone uses). */
    val oidcInternalUrl: String,
    /** Where the server fetches the sign-in service's public keys. */
    val oidcJwksUrl: String,
    /** Tokens must name this server as their audience ("aud"). */
    val oidcAudience: String,
    /** The server's own client in the sign-in service, for creating users; without a secret, Create account is off. */
    val oidcClientId: String = DEFAULT_AUDIENCE,
    val oidcClientSecret: String? = null,
    /** Gives the demo account its demo trips, for local development and demos. */
    val seedDemoAccount: Boolean = false,
    /** The support team's key for the chat page; without one, the page cannot join chats. */
    val supportAgentKey: String? = null,
    /** Keeps demo road reports along the demo routes, for local development and demos. */
    val seedDemoReports: Boolean = false,
) {
    override fun toString() =
        "ServerConfig(port=$port, databaseUrl=$databaseUrl, databaseUser=$databaseUser, oidcIssuer=$oidcIssuer, secrets=***)"

    companion object {
        private const val DEFAULT_PORT = 8080
        const val DEFAULT_AUDIENCE = "drivemetrics-server"

        fun fromEnvironment(env: Map<String, String> = System.getenv()): ServerConfig {
            fun required(name: String) = env[name]?.takeIf { it.isNotBlank() } ?: error("Environment variable $name is not set")
            val issuer = required("OIDC_ISSUER").trimEnd('/')
            // without a separate address, the server reaches the realm where the tokens come from
            val internal = env["OIDC_INTERNAL_URL"]?.takeIf { it.isNotBlank() }?.trimEnd('/') ?: issuer
            return ServerConfig(
                port = env["PORT"]?.toIntOrNull() ?: DEFAULT_PORT,
                databaseUrl = required("DATABASE_URL"),
                databaseUser = required("DATABASE_USER"),
                databasePassword = required("DATABASE_PASSWORD"),
                oidcIssuer = issuer,
                oidcInternalUrl = internal,
                oidcJwksUrl = env["OIDC_JWKS_URL"]?.takeIf { it.isNotBlank() } ?: "$internal/protocol/openid-connect/certs",
                oidcAudience = env["OIDC_AUDIENCE"]?.takeIf { it.isNotBlank() } ?: DEFAULT_AUDIENCE,
                oidcClientId = env["OIDC_CLIENT_ID"]?.takeIf { it.isNotBlank() } ?: DEFAULT_AUDIENCE,
                oidcClientSecret = env["OIDC_CLIENT_SECRET"]?.takeIf { it.isNotBlank() },
                seedDemoAccount = env["SEED_DEMO_ACCOUNT"].toBoolean(),
                supportAgentKey = env["SUPPORT_AGENT_KEY"]?.takeIf { it.isNotBlank() },
                seedDemoReports = env["SEED_DEMO_REPORTS"].toBoolean(),
            )
        }
    }
}
