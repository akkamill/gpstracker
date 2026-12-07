package com.example.gpstracker.model.api

import kotlinx.serialization.Serializable

/*
 * What the app and the server send each other, as JSON. Both sides use these same classes,
 * so a renamed field cannot break one side without the other noticing at compile time.
 *
 * Signing in happens in the sign-in service (Keycloak): the app sends the access token it got
 * from there as "Authorization: Bearer <token>". Only a new account's password passes through
 * the server, on its way to the sign-in service; the server keeps no passwords.
 */

/**
 * A new account, made by the app's own form. The server creates it in the sign-in service, then
 * the app signs in with the same email and password. The password is hidden in toString().
 */
@Serializable
data class RegisterRequest(val firstName: String, val lastName: String, val email: String, val password: String) {
    override fun toString() = "RegisterRequest(firstName=***, lastName=***, email=***, password=***)"
}

@Serializable
data class RegisterResponse(val email: String)

/** The signed-in driver, as the server knows them. */
@Serializable
data class AccountInfo(val id: String, val name: String, val email: String)

/** Every error the server returns has a stable [code] the app can react to, and a readable [message]. */
@Serializable
data class ApiError(val code: String, val message: String) {
    companion object {
        const val INVALID_INPUT = "invalid_input"

        /** The email is already used: by another account, or by an older one not yet confirmed. */
        const val EMAIL_TAKEN = "email_taken"

        /** The sign-in service refused the password; the message says why. */
        const val WEAK_PASSWORD = "weak_password"

        /** Creating accounts is not possible right now (the sign-in service did not answer). */
        const val UNAVAILABLE = "unavailable"

        const val UNAUTHORIZED = "unauthorized"
        const val NOT_FOUND = "not_found"
        const val SERVER_ERROR = "server_error"
    }
}

@Serializable
data class HealthResponse(val status: String, val database: String)
