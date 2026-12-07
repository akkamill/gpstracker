package com.example.gpstracker.data.auth

import com.example.gpstracker.ui.model.SessionState
import kotlinx.coroutines.flow.StateFlow

enum class AuthFailure {
    /** Wrong email or password. */
    InvalidCredentials,

    /** The sign-in service's password rules refused the new password. */
    WeakPassword,

    /** The email already has an account (or belongs to an older one not yet confirmed). */
    EmailTaken,

    /** No answer from the server or the sign-in service: no network, or not running. */
    ServerUnreachable,

    /** The sign-in service refused for another reason (for example, an account that is not set up). */
    SignInFailed,

    /** The server answered, but could not do it. */
    ServerError,
}

class AuthException(val failure: AuthFailure) : Exception(failure.name)

/** Account and session handling. */
interface AuthRepository {
    val session: StateFlow<SessionState>

    /** Signs in with the app's own form; the sign-in service checks the password in the background. */
    suspend fun signIn(email: String, password: String): Result<Unit>

    /** Creates the account in the sign-in service (through the server), then signs in with it. */
    suspend fun signUp(firstName: String, lastName: String, email: String, password: String): Result<Unit>

    /**
     * Finishes a sign-in with tokens from the sign-in service (after Google): the server opens the
     * driver's account, creating it on their first sign-in.
     */
    suspend fun completeSignIn(tokens: SignInTokens): Result<Unit>

    fun continueAsGuest()

    fun signOut()
}
