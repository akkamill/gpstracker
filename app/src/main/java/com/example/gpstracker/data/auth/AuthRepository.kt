package com.example.gpstracker.data.auth

import com.example.gpstracker.ui.model.SessionState
import kotlinx.coroutines.flow.StateFlow

enum class AuthFailure {
    /** The email belongs to an older account that the sign-in service has not confirmed as theirs. */
    EmailTaken,

    /** No answer from the server or the sign-in service: no network, or not running. */
    ServerUnreachable,

    /** The sign-in page reported an error. */
    SignInFailed,

    /** The server answered, but could not do it. */
    ServerError,
}

class AuthException(val failure: AuthFailure) : Exception(failure.name)

/** Account and session handling. */
interface AuthRepository {
    val session: StateFlow<SessionState>

    /**
     * Finishes a sign-in with the tokens from the sign-in service: the server opens the driver's
     * account, creating it on their first sign-in.
     */
    suspend fun completeSignIn(tokens: SignInTokens): Result<Unit>

    fun continueAsGuest()

    fun signOut()
}
