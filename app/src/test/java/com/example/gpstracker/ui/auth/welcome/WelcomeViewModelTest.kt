package com.example.gpstracker.ui.auth.welcome

import android.content.Intent
import com.example.gpstracker.data.auth.AuthFailure
import com.example.gpstracker.data.auth.InMemorySessionStore
import com.example.gpstracker.data.auth.RemoteAuthRepository
import com.example.gpstracker.data.auth.SignInOutcome
import com.example.gpstracker.data.auth.SignInService
import com.example.gpstracker.data.auth.TokenRenewal
import com.example.gpstracker.testing.FakeServer
import com.example.gpstracker.testing.FakeTokenRenewal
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WelcomeViewModelTest {
    /** The sign-in page, as if the driver had just finished there with [outcome]. */
    private class FakeSignInPage(private val renewal: FakeTokenRenewal = FakeTokenRenewal()) :
        SignInService,
        TokenRenewal by renewal {
        var outcome: SignInOutcome = SignInOutcome.Cancelled

        override fun signInIntent(createAccount: Boolean): Intent = error("no browser in unit tests")

        override suspend fun finish(data: Intent?): SignInOutcome = outcome
    }

    private val server = FakeServer()
    private val page = FakeSignInPage()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.welcome(): Pair<WelcomeViewModel, RemoteAuthRepository> {
        val auth = RemoteAuthRepository(server.api, InMemorySessionStore(), FakeTokenRenewal(), backgroundScope)
        testScheduler.runCurrent()
        return WelcomeViewModel(page, auth) to auth
    }

    @Test
    fun `a finished sign-in opens the account and continues into the app`() = runTest {
        val (viewModel, auth) = welcome()
        page.outcome = SignInOutcome.SignedIn(tokensFor("ona@example.com"))
        viewModel.onSignInResult(null)
        assertEquals(false, viewModel.signedIn.first())
        assertEquals(SessionState.SignedIn("ona", "ona@example.com"), auth.session.value)
        assertEquals(WelcomeUiState(), viewModel.state.value)
    }

    @Test
    fun `closing the sign-in page changes nothing`() = runTest {
        val (viewModel, auth) = welcome()
        viewModel.onSignInResult(null)
        assertEquals(WelcomeUiState(), viewModel.state.value)
        assertEquals(SessionState.SignedOut, auth.session.value)
    }

    @Test
    fun `failures are shown on the screen`() = runTest {
        val (viewModel, _) = welcome()
        page.outcome = SignInOutcome.Failed(AuthFailure.SignInFailed)
        viewModel.onSignInResult(null)
        assertEquals(AuthFailure.SignInFailed, viewModel.state.value.error)

        page.outcome = SignInOutcome.SignedIn(tokensFor("ona@example.com"))
        server.reachable = false
        viewModel.onSignInResult(null)
        assertEquals(AuthFailure.ServerUnreachable, viewModel.state.value.error)
        assertFalse(viewModel.state.value.signingIn)
    }

    @Test
    fun `the demo needs no sign-in`() = runTest {
        val (viewModel, auth) = welcome()
        viewModel.continueAsGuest()
        assertEquals(SessionState.Guest, auth.session.value)
        assertNull(viewModel.state.value.error)
    }
}
