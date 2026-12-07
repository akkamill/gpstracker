package com.example.gpstracker.ui.auth.google

import android.content.Intent
import com.example.gpstracker.data.auth.AuthFailure
import com.example.gpstracker.data.auth.InMemorySessionStore
import com.example.gpstracker.data.auth.RemoteAuthRepository
import com.example.gpstracker.data.auth.SignInOutcome
import com.example.gpstracker.data.auth.SignInService
import com.example.gpstracker.data.auth.TokenService
import com.example.gpstracker.testing.FakeServer
import com.example.gpstracker.testing.FakeTokenService
import com.example.gpstracker.testing.tokensFor
import com.example.gpstracker.ui.model.SessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GoogleSignInViewModelTest {
    /** Google's page, as if the driver had just finished there with [outcome]. */
    private class FakeGooglePage(private val tokens: FakeTokenService = FakeTokenService()) :
        SignInService,
        TokenService by tokens {
        var outcome: SignInOutcome = SignInOutcome.Cancelled

        override fun googleSignInIntent(): Intent = error("no browser in unit tests")

        override suspend fun finish(data: Intent?): SignInOutcome = outcome
    }

    private val server = FakeServer()
    private val page = FakeGooglePage()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.google(): Pair<GoogleSignInViewModel, RemoteAuthRepository> {
        val auth = RemoteAuthRepository(server.api, InMemorySessionStore(), FakeTokenService(), backgroundScope)
        testScheduler.runCurrent()
        return GoogleSignInViewModel(page, auth) to auth
    }

    @Test
    fun `a finished Google sign-in opens the account and continues into the app`() = runTest {
        val (viewModel, auth) = google()
        page.outcome = SignInOutcome.SignedIn(tokensFor("ona@example.com"))
        viewModel.onResult(null)
        assertEquals(Unit, viewModel.signedIn.first())
        assertEquals(SessionState.SignedIn("ona", "ona@example.com"), auth.session.value)
        assertEquals(GoogleSignInUiState(), viewModel.state.value)
    }

    @Test
    fun `closing Google's page changes nothing`() = runTest {
        val (viewModel, auth) = google()
        viewModel.onResult(null)
        assertEquals(GoogleSignInUiState(), viewModel.state.value)
        assertEquals(SessionState.SignedOut, auth.session.value)
    }

    @Test
    fun `failures are shown on the screen`() = runTest {
        val (viewModel, _) = google()
        page.outcome = SignInOutcome.Failed(AuthFailure.SignInFailed)
        viewModel.onResult(null)
        assertEquals(AuthFailure.SignInFailed, viewModel.state.value.error)

        page.outcome = SignInOutcome.SignedIn(tokensFor("ona@example.com"))
        server.reachable = false
        viewModel.onResult(null)
        assertEquals(AuthFailure.ServerUnreachable, viewModel.state.value.error)
        assertFalse(viewModel.state.value.signingIn)
    }
}
