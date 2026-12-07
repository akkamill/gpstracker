package com.example.gpstracker.ui.auth.google

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.gpstracker.R
import com.example.gpstracker.ui.auth.AuthMessages
import org.koin.compose.viewmodel.koinViewModel

/** What a screen shows for Google sign-in: [error] is a ready text, or null. */
class GoogleSignInUi(val signingIn: Boolean, val error: String?, val start: () -> Unit)

/**
 * Connects a screen's Google button to Google's page: opens it, and hands what comes back to
 * [GoogleSignInViewModel]. [onSignedIn] runs once the driver is signed in.
 */
@Composable
fun rememberGoogleSignIn(
    onSignedIn: () -> Unit = {},
    viewModel: GoogleSignInViewModel = koinViewModel(),
): GoogleSignInUi {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val googlePage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        viewModel.onResult(result.data)
    }
    val signedIn by rememberUpdatedState(onSignedIn)
    LaunchedEffect(viewModel) {
        viewModel.signedIn.collect { signedIn() }
    }
    return GoogleSignInUi(
        signingIn = state.signingIn,
        error = state.error?.let { AuthMessages.failure(context, it) },
        start = { googlePage.launch(viewModel.signInIntent()) },
    )
}

/** "Continue with Google"; shows a spinner while the sign-in finishes. */
@Composable
fun GoogleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    signingIn: Boolean = false,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled && !signingIn,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.fillMaxWidth().height(56.dp),
    ) {
        if (signingIn) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                stringResource(R.string.google_signing_in),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 12.dp),
            )
        } else {
            Text(stringResource(R.string.google_continue), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** A line with "or" in the middle, between the form and the Google button. */
@Composable
fun OrDivider(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f))
        Text(
            stringResource(R.string.welcome_or),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(Modifier.weight(1f))
    }
}
