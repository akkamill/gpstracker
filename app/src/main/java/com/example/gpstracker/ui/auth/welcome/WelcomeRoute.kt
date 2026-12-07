package com.example.gpstracker.ui.auth.welcome

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.gpstracker.ui.auth.AuthMessages
import org.koin.compose.viewmodel.koinViewModel

/**
 * Opens the sign-in page in a browser tab and waits for it to come back. "Try the demo"
 * switches the session to guest and continues into the app.
 *
 * @param onSignedIn called with true for a new account, which sets up its car first.
 */
@Composable
fun WelcomeRoute(
    onSignedIn: (newAccount: Boolean) -> Unit,
    onGuestStarted: () -> Unit,
    viewModel: WelcomeViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val signInPage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        viewModel.onSignInResult(result.data)
    }

    LaunchedEffect(viewModel) {
        viewModel.signedIn.collect { newAccount -> onSignedIn(newAccount) }
    }

    WelcomeScreen(
        signingIn = state.signingIn,
        error = state.error?.let { AuthMessages.failure(context, it) },
        onCreateAccount = { signInPage.launch(viewModel.signInIntent(createAccount = true)) },
        onSignIn = { signInPage.launch(viewModel.signInIntent(createAccount = false)) },
        onTryDemo = {
            viewModel.continueAsGuest()
            onGuestStarted()
        },
    )
}
