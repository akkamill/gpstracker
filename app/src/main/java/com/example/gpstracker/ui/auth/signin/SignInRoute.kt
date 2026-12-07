package com.example.gpstracker.ui.auth.signin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.gpstracker.ui.auth.SessionViewModel
import com.example.gpstracker.ui.auth.google.rememberGoogleSignIn
import com.example.gpstracker.ui.model.SessionState
import org.koin.compose.viewmodel.koinViewModel

/** Leaves for the app once signed in, with the form or with Google. */
@Composable
fun SignInRoute(
    onSignedIn: () -> Unit,
    onGoToSignUp: () -> Unit,
    onBack: () -> Unit,
    viewModel: SignInViewModel = koinViewModel(),
    sessionViewModel: SessionViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session by sessionViewModel.session.collectAsStateWithLifecycle()
    val google = rememberGoogleSignIn()

    LaunchedEffect(session) {
        if (session is SessionState.SignedIn) onSignedIn()
    }

    SignInScreen(
        state = state.copy(formError = state.formError ?: google.error),
        onEmailChange = viewModel::onEmailChange,
        onPasswordChange = viewModel::onPasswordChange,
        onTogglePassword = viewModel::onTogglePassword,
        onSubmit = viewModel::onSubmit,
        onForgotPassword = {},
        onGoToSignUp = onGoToSignUp,
        onBack = onBack,
        onGoogle = google.start,
        googleSigningIn = google.signingIn,
    )
}
