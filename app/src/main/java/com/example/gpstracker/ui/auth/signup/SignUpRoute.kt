package com.example.gpstracker.ui.auth.signup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.gpstracker.ui.auth.SessionViewModel
import com.example.gpstracker.ui.auth.google.rememberGoogleSignIn
import com.example.gpstracker.ui.model.SessionState
import org.koin.compose.viewmodel.koinViewModel

/** Once the new account is signed in (or the driver used Google), the car is set up next. */
@Composable
fun SignUpRoute(
    onSignedUp: () -> Unit,
    onGoToSignIn: () -> Unit,
    onBack: () -> Unit,
    viewModel: SignUpViewModel = koinViewModel(),
    sessionViewModel: SessionViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session by sessionViewModel.session.collectAsStateWithLifecycle()
    val google = rememberGoogleSignIn()

    LaunchedEffect(session) {
        if (session is SessionState.SignedIn) onSignedUp()
    }

    SignUpScreen(
        state = state.copy(formError = state.formError ?: google.error),
        onFirstNameChange = viewModel::onFirstNameChange,
        onLastNameChange = viewModel::onLastNameChange,
        onEmailChange = viewModel::onEmailChange,
        onPasswordChange = viewModel::onPasswordChange,
        onConfirmChange = viewModel::onConfirmChange,
        onTogglePassword = viewModel::onTogglePassword,
        onAcceptPrivacy = viewModel::onAcceptPrivacy,
        onSubmit = viewModel::onSubmit,
        onGoToSignIn = onGoToSignIn,
        onBack = onBack,
        onGoogle = google.start,
        googleSigningIn = google.signingIn,
    )
}
