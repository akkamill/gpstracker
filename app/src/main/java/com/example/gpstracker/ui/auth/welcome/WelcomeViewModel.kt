package com.example.gpstracker.ui.auth.welcome

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.gpstracker.data.auth.AuthException
import com.example.gpstracker.data.auth.AuthFailure
import com.example.gpstracker.data.auth.AuthRepository
import com.example.gpstracker.data.auth.SignInOutcome
import com.example.gpstracker.data.auth.SignInService
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [error] is shown under the buttons; null when there is none. */
data class WelcomeUiState(
    val signingIn: Boolean = false,
    val error: AuthFailure? = null,
)

/**
 * The first screen when signed out. "Sign in" and "Create account" open the sign-in service's
 * page; when it returns, the server opens the driver's account. [signedIn] then says where to
 * go: true after "Create account", so the new driver sets up their car first.
 */
class WelcomeViewModel(
    private val signIn: SignInService,
    private val auth: AuthRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(WelcomeUiState())
    val state: StateFlow<WelcomeUiState> = _state.asStateFlow()

    private val _signedIn = Channel<Boolean>(Channel.BUFFERED)
    val signedIn: Flow<Boolean> = _signedIn.receiveAsFlow()

    private var creatingAccount = false

    /** The sign-in page to open. */
    fun signInIntent(createAccount: Boolean): Intent {
        creatingAccount = createAccount
        _state.update { it.copy(error = null) }
        return signIn.signInIntent(createAccount)
    }

    /** What the sign-in page returned ([data] is null when nothing came back). */
    fun onSignInResult(data: Intent?) {
        _state.update { it.copy(signingIn = true, error = null) }
        viewModelScope.launch {
            val outcome = signIn.finish(data)
            val error = when (outcome) {
                is SignInOutcome.SignedIn -> auth.completeSignIn(outcome.tokens).failureOrNull()
                SignInOutcome.Cancelled -> null
                is SignInOutcome.Failed -> outcome.failure
            }
            _state.update { WelcomeUiState(signingIn = false, error = error) }
            if (outcome is SignInOutcome.SignedIn && error == null) _signedIn.send(creatingAccount)
        }
    }

    private fun Result<Unit>.failureOrNull(): AuthFailure? =
        exceptionOrNull()?.let { (it as? AuthException)?.failure ?: AuthFailure.ServerError }

    fun continueAsGuest() = auth.continueAsGuest()
}
