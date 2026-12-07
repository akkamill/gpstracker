package com.example.gpstracker.model.api

import kotlinx.serialization.Serializable

/*
 * What the app and the server send each other, as JSON. Both sides use these same classes,
 * so a renamed field cannot break one side without the other noticing at compile time.
 *
 * Signing in happens in the sign-in service (Keycloak), not here: the app sends the access
 * token it got from there as "Authorization: Bearer <token>", and no password ever reaches
 * the app's server.
 */

/** The signed-in driver, as the server knows them. */
@Serializable
data class AccountInfo(val id: String, val name: String, val email: String)

/** Every error the server returns has a stable [code] the app can react to, and a readable [message]. */
@Serializable
data class ApiError(val code: String, val message: String) {
    companion object {
        const val INVALID_INPUT = "invalid_input"

        /** The email belongs to an older account and the sign-in service has not confirmed it. */
        const val EMAIL_TAKEN = "email_taken"
        const val UNAUTHORIZED = "unauthorized"
        const val NOT_FOUND = "not_found"
        const val SERVER_ERROR = "server_error"
    }
}

@Serializable
data class HealthResponse(val status: String, val database: String)
