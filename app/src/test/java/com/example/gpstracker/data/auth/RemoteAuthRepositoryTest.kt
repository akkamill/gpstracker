package com.example.gpstracker.data.auth

import com.example.gpstracker.testing.FakeServer
import com.example.gpstracker.testing.FakeTokenService
import com.example.gpstracker.testing.tokensFor
import com.example.gpstracker.ui.model.SessionState
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteAuthRepositoryTest {
    private val demo = "demo@drivemetrics.app"
    private val server = FakeServer().apply { addAccount("Demo Driver", demo) }
    private val sessions = InMemorySessionStore()
    private var now = 1_000_000L
    private val renewal = FakeTokenService(clock = { now }, users = server.signInUsers.apply { put(demo, "demo1234") })

    /** A fresh repository on the same session file, as after an app restart. */
    private fun TestScope.open() = RemoteAuthRepository(server.api, sessions, renewal, backgroundScope, clock = { now })
        .also { testScheduler.runCurrent() }

    private fun failureOf(result: Result<Unit>) = (result.exceptionOrNull() as AuthException).failure

    private suspend fun saved() = sessions.load() as SavedSession.SignedIn

    @Test
    fun `starts signed out when nothing was saved`() = runTest {
        assertEquals(SessionState.SignedOut, open().session.value)
    }

    @Test
    fun `a sign-in opens the account on the server and saves the tokens`() = runTest {
        val repo = open()
        assertTrue(repo.completeSignIn(tokensFor(demo)).isSuccess)
        assertEquals(SessionState.SignedIn("Demo Driver", demo), repo.session.value)
        assertEquals("token-$demo", repo.currentToken())
        assertEquals("id-1", repo.currentAccount())
        assertEquals(tokensFor(demo), saved().tokens)
    }

    @Test
    fun `the app's own form signs in with email and password`() = runTest {
        val repo = open()
        assertEquals(AuthFailure.InvalidCredentials, failureOf(repo.signIn(demo, "wrong123")))
        assertEquals(SessionState.SignedOut, repo.session.value)
        assertTrue(repo.signIn(" $demo ", "demo1234").isSuccess)
        assertEquals(SessionState.SignedIn("Demo Driver", demo), repo.session.value)
        assertEquals("token-$demo", repo.currentToken())
    }

    @Test
    fun `create account makes the account, then signs in with it`() = runTest {
        val repo = open()
        assertTrue(repo.signUp("Ona", "Petraite", "ona@example.com", "ona12345").isSuccess)
        assertEquals(SessionState.SignedIn("Ona Petraite", "ona@example.com"), repo.session.value)
        assertEquals(listOf("/api/auth/register", "/api/me"), server.calls)
    }

    @Test
    fun `create account explains what went wrong`() = runTest {
        val repo = open()
        assertEquals(AuthFailure.EmailTaken, failureOf(repo.signUp("Demo", "Driver", demo, "demo12345")))
        assertEquals(AuthFailure.WeakPassword, failureOf(repo.signUp("Ona", "P", "ona@example.com", "short")))
        server.reachable = false
        assertEquals(AuthFailure.ServerUnreachable, failureOf(repo.signUp("Ona", "P", "ona@example.com", "ona12345")))
        assertEquals(SessionState.SignedOut, repo.session.value)
    }

    @Test
    fun `a new driver's first sign-in creates their account`() = runTest {
        val repo = open()
        assertTrue(repo.completeSignIn(tokensFor("ona@example.com")).isSuccess)
        assertEquals(SessionState.SignedIn("ona", "ona@example.com"), repo.session.value)
    }

    @Test
    fun `the server's answers become messages the screens know, and the sign-in is ended`() = runTest {
        val repo = open()
        server.takenEmails += demo
        assertEquals(AuthFailure.EmailTaken, failureOf(repo.completeSignIn(tokensFor(demo))))
        server.reachable = false
        assertEquals(AuthFailure.ServerUnreachable, failureOf(repo.completeSignIn(tokensFor(demo))))
        testScheduler.runCurrent()
        assertEquals(SessionState.SignedOut, repo.session.value)
        assertEquals(listOf(tokensFor(demo).refreshToken, tokensFor(demo).refreshToken), renewal.ended)
    }

    @Test
    fun `after a restart the app is still signed in, also without network`() = runTest {
        open().completeSignIn(tokensFor(demo))
        server.reachable = false
        renewal.answer = Renewal.Unreachable
        val restarted = open()
        assertEquals(SessionState.SignedIn("Demo Driver", demo), restarted.session.value)
        assertEquals("token-$demo", restarted.currentToken())
    }

    @Test
    fun `a token about to run out is renewed first, once, and the new one saved`() = runTest {
        val repo = open()
        repo.completeSignIn(tokensFor(demo, expiresAtMs = now + 5 * 60_000))
        now += 4 * 60_000 + 30_000 // half a minute left

        val tokens = List(3) { async { repo.currentToken() } }.map { it.await() }

        assertEquals(List(3) { "token-$demo" }, tokens)
        assertEquals(listOf(tokensFor(demo).refreshToken), renewal.renewed)
        assertEquals(tokensFor(demo, expiresAtMs = now + renewal.lifetimeMs, generation = 1), saved().tokens)
        assertEquals("token-$demo", repo.currentToken())
        assertEquals("no second renewal", 1, renewal.renewed.size)
    }

    @Test
    fun `a sign-in the sign-in service ended signs the driver out`() = runTest {
        val repo = open()
        repo.completeSignIn(tokensFor(demo, expiresAtMs = now))
        renewal.answer = Renewal.Ended
        assertNull(repo.currentToken())
        assertEquals(SessionState.SignedOut, repo.session.value)
        testScheduler.runCurrent()
        assertEquals(SavedSession.None, sessions.load())
    }

    @Test
    fun `without the sign-in service the old token is used and the driver stays signed in`() = runTest {
        val repo = open()
        repo.completeSignIn(tokensFor(demo, expiresAtMs = now))
        renewal.answer = Renewal.Unreachable
        assertEquals("token-$demo", repo.currentToken())
        assertTrue(repo.session.value is SessionState.SignedIn)
    }

    @Test
    fun `an account the server no longer accepts is signed out after a restart`() = runTest {
        open().completeSignIn(tokensFor(demo))
        server.acceptsTokens = false
        val restarted = open()
        // the check with the server runs in the background, on the HTTP client's threads
        restarted.session.first { it == SessionState.SignedOut }
        assertNull(restarted.currentToken())
        testScheduler.runCurrent()
        assertEquals(SavedSession.None, sessions.load())
    }

    @Test
    fun `signing out forgets the tokens and tells the sign-in service`() = runTest {
        val repo = open()
        repo.completeSignIn(tokensFor(demo))
        repo.signOut()
        testScheduler.runCurrent()
        assertNull(repo.currentToken())
        assertNull(repo.currentAccount())
        assertEquals(SavedSession.None, sessions.load())
        assertEquals(listOf(tokensFor(demo).refreshToken), renewal.ended)
    }

    @Test
    fun `a name changed on the server shows after the next start`() = runTest {
        open().completeSignIn(tokensFor(demo))
        server.rename(demo, "Demo Driver 2")
        val renamed = open().session.first { (it as? SessionState.SignedIn)?.name == "Demo Driver 2" }
        assertEquals(SessionState.SignedIn("Demo Driver 2", demo), renamed)
    }

    @Test
    fun `guest mode needs no server and is remembered`() = runTest {
        server.reachable = false
        val repo = open()
        repo.continueAsGuest()
        testScheduler.runCurrent()
        assertEquals(SessionState.Guest, open().session.value)
        assertTrue("nothing to end", renewal.ended.isEmpty())
    }
}
