package com.example.gpstracker.ui.auth.google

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

/** [error] is shown on the screen with the button; null when there is none. */
data class GoogleSignInUiState(
    val signingIn: Boolean = false,
    val error: AuthFailure? = null,
)

/**
 * "Continue with Google", on the Welcome, Sign in and Create account screens. Google's page
 * opens in a browser tab; when it returns, the code is exchanged for tokens and the server
 * opens the driver's account. [signedIn] then fires once.
 */
class GoogleSignInViewModel(
    private val signIn: SignInService,
    private val auth: AuthRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(GoogleSignInUiState())
    val state: StateFlow<GoogleSignInUiState> = _state.asStateFlow()

    private val _signedIn = Channel<Unit>(Channel.BUFFERED)
    val signedIn: Flow<Unit> = _signedIn.receiveAsFlow()

    /** Google's sign-in page, to open in a browser tab. */
    fun signInIntent(): Intent {
        _state.update { it.copy(error = null) }
        return signIn.googleSignInIntent()
    }

    /** What Google's page returned ([data] is null when nothing came back). */
    fun onResult(data: Intent?) {
        _state.update { it.copy(signingIn = true, error = null) }
        viewModelScope.launch {
            val outcome = signIn.finish(data)
            val error = when (outcome) {
                is SignInOutcome.SignedIn -> auth.completeSignIn(outcome.tokens).failureOrNull()
                SignInOutcome.Cancelled -> null
                is SignInOutcome.Failed -> outcome.failure
            }
            _state.value = GoogleSignInUiState(signingIn = false, error = error)
            if (outcome is SignInOutcome.SignedIn && error == null) _signedIn.send(Unit)
        }
    }

    private fun Result<Unit>.failureOrNull(): AuthFailure? =
        exceptionOrNull()?.let { (it as? AuthException)?.failure ?: AuthFailure.ServerError }
}
