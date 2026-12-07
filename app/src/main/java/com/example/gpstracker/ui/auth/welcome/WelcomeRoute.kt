package com.example.gpstracker.ui.auth.welcome

import androidx.compose.runtime.Composable
import com.example.gpstracker.ui.auth.SessionViewModel
import com.example.gpstracker.ui.auth.google.rememberGoogleSignIn
import org.koin.compose.viewmodel.koinViewModel

/**
 * "Create account" and "Sign in" open the app's own forms; "Continue with Google" opens Google's
 * page and returns signed in. "Try the demo" switches the session to guest and continues.
 */
@Composable
fun WelcomeRoute(
    onCreateAccount: () -> Unit,
    onSignIn: () -> Unit,
    onSignedIn: () -> Unit,
    onGuestStarted: () -> Unit,
    sessionViewModel: SessionViewModel = koinViewModel(),
) {
    val google = rememberGoogleSignIn(onSignedIn)
    WelcomeScreen(
        onCreateAccount = onCreateAccount,
        onSignIn = onSignIn,
        onGoogle = google.start,
        onTryDemo = {
            sessionViewModel.continueAsGuest()
            onGuestStarted()
        },
        signingIn = google.signingIn,
        error = google.error,
    )
}
