package com.example.gpstracker.data.auth

import com.example.gpstracker.data.remote.ApiClient
import com.example.gpstracker.data.remote.ApiResult
import com.example.gpstracker.data.support.TokenProvider
import com.example.gpstracker.model.api.ApiError
import com.example.gpstracker.model.api.RegisterRequest
import com.example.gpstracker.tracing.Tracing
import com.example.gpstracker.ui.model.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The signed-in driver's account on the project's server, with tokens from the sign-in service.
 *
 * Signing in with the app's own form sends the email and password to the sign-in service in the
 * background; creating an account goes through the server, which creates the user there. After
 * any sign-in the server is asked for the account, which it creates on the driver's first
 * sign-in. The tokens are saved, so the app opens signed in after a restart, also without
 * network. An access token works for a few minutes; shortly before it runs out the next request
 * first gets a new one with the refresh token. When the sign-in service says the sign-in is
 * over, or the server no longer knows the driver, the driver is signed out. Demo mode (guest)
 * never needs either.
 *
 * Logs never contain emails, names or tokens.
 */
class RemoteAuthRepository(
    private val api: ApiClient,
    private val sessions: SessionStore,
    private val signInService: TokenService,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) : AuthRepository,
    TokenProvider {
    private val tracer = Tracing.tracer("auth")

    private val _session = MutableStateFlow<SessionState>(SessionState.Loading)
    override val session: StateFlow<SessionState> = _session.asStateFlow()

    /** The saved sign-in, or null in demo mode or when signed out. */
    @Volatile
    private var current: SavedSession.SignedIn? = null

    /** One renewal at a time: the refresh token may be replaced by each one. */
    private val renewing = Mutex()

    private val _accountId = MutableStateFlow<String?>(null)

    /** The signed-in account's id; null in demo mode or when signed out. Trips are kept per account. */
    val accountId: StateFlow<String?> = _accountId.asStateFlow()

    init {
        scope.launch {
            if (restore()) checkWithServer()
        }
    }

    override fun currentAccount(): String? = current?.accountId

    override suspend fun currentToken(): String? {
        val signedIn = current ?: return null
        if (signedIn.tokens.accessExpiresAtMs - RENEW_EARLY_MS > clock()) return signedIn.tokens.accessToken
        return renewing.withLock {
            val now = current ?: return@withLock null
            // another request renewed it while this one waited
            if (now.tokens.accessExpiresAtMs - RENEW_EARLY_MS > clock()) return@withLock now.tokens.accessToken
            renew(now)
        }
    }

    private suspend fun renew(signedIn: SavedSession.SignedIn): String? = when (
        val result = signInService.renew(
            signedIn.tokens.refreshToken,
        )
    ) {
        is Renewal.Renewed -> {
            val renewed = signedIn.copy(tokens = result.tokens)
            if (current?.accountId == signedIn.accountId) {
                current = renewed
                sessions.save(renewed)
            }
            renewed.tokens.accessToken
        }

        Renewal.Ended -> {
            tracer.warn("sign-in ended, signing out")
            if (current?.accountId == signedIn.accountId) endLocally(SessionState.SignedOut, SavedSession.None)
            null
        }

        // offline: the old token, which the server will refuse; the next request tries again
        Renewal.Unreachable -> signedIn.tokens.accessToken
    }

    override suspend fun signIn(email: String, password: String): Result<Unit> =
        when (val outcome = signInService.signIn(email.trim(), password)) {
            is SignInOutcome.SignedIn -> completeSignIn(outcome.tokens)
            is SignInOutcome.Failed -> Result.failure(AuthException(outcome.failure))
            SignInOutcome.Cancelled -> Result.failure(AuthException(AuthFailure.SignInFailed))
        }

    override suspend fun signUp(firstName: String, lastName: String, email: String, password: String): Result<Unit> {
        val request = RegisterRequest(firstName.trim(), lastName.trim(), email.trim(), password)
        return when (val result = api.register(request)) {
            is ApiResult.Success -> {
                tracer.info("account created")
                signIn(email, password)
            }

            is ApiResult.Failure -> {
                tracer.warn("account not created", "status" to result.status, "code" to result.error.code)
                val failure = when (result.error.code) {
                    ApiError.EMAIL_TAKEN -> AuthFailure.EmailTaken
                    ApiError.WEAK_PASSWORD -> AuthFailure.WeakPassword
                    else -> AuthFailure.ServerError
                }
                Result.failure(AuthException(failure))
            }

            ApiResult.Unreachable -> Result.failure(AuthException(AuthFailure.ServerUnreachable))
        }
    }

    override suspend fun completeSignIn(tokens: SignInTokens): Result<Unit> = when (val result = api.me(tokens.accessToken)) {
        is ApiResult.Success -> {
            val account = result.value
            val saved = SavedSession.SignedIn(account.id, account.name, account.email, tokens)
            sessions.save(saved)
            current = saved
            _accountId.value = saved.accountId
            _session.value = SessionState.SignedIn(saved.name, saved.email)
            tracer.info("signed in")
            Result.success(Unit)
        }

        is ApiResult.Failure -> {
            tracer.warn("server refused the sign-in", "status" to result.status, "code" to result.error.code)
            scope.launch { signInService.end(tokens.refreshToken) }
            Result.failure(AuthException(if (result.status == HTTP_CONFLICT) AuthFailure.EmailTaken else AuthFailure.ServerError))
        }

        ApiResult.Unreachable -> {
            tracer.warn("server unreachable")
            scope.launch { signInService.end(tokens.refreshToken) }
            Result.failure(AuthException(AuthFailure.ServerUnreachable))
        }
    }

    override fun continueAsGuest() {
        tracer.info("demo started as guest")
        endLocally(SessionState.Guest, SavedSession.Guest)
    }

    override fun signOut() {
        tracer.info("signed out")
        endLocally(SessionState.SignedOut, SavedSession.None)
    }

    /** Forgets the sign-in on this phone and tells the sign-in service, which may take a moment. */
    private fun endLocally(state: SessionState, saved: SavedSession) {
        val ended = current
        current = null
        _accountId.value = null
        _session.value = state
        scope.launch {
            sessions.save(saved)
            ended?.let { signInService.end(it.tokens.refreshToken) }
        }
    }

    /** Opens the app as it was left. Returns true when signed in, to check with the server. */
    private suspend fun restore(): Boolean {
        val saved = sessions.load()
        val state = when (saved) {
            SavedSession.Guest -> SessionState.Guest
            is SavedSession.SignedIn -> SessionState.SignedIn(saved.name, saved.email)
            SavedSession.None -> SessionState.SignedOut
        }
        if (saved is SavedSession.SignedIn) {
            current = saved
            _accountId.value = saved.accountId
        }
        _session.value = state
        tracer.info("session restored", "state" to state.javaClass.simpleName)
        return saved is SavedSession.SignedIn
    }

    private suspend fun checkWithServer() {
        val signedIn = current ?: return
        val token = currentToken() ?: return
        when (val result = api.me(token)) {
            is ApiResult.Success -> {
                val account = result.value
                val now = current
                if (account.name != signedIn.name && now?.accountId == signedIn.accountId) {
                    val renamed = now.copy(name = account.name)
                    current = renamed
                    sessions.save(renamed)
                    _session.value = SessionState.SignedIn(account.name, account.email)
                }
            }

            is ApiResult.Failure -> if (result.status == HTTP_UNAUTHORIZED && current?.accountId == signedIn.accountId) {
                tracer.warn("sign-in no longer accepted by the server, signing out")
                signOut()
            }

            // offline: stay signed in, the server checks the token again on the next request
            ApiResult.Unreachable -> Unit
        }
    }

    private companion object {
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_CONFLICT = 409

        /** Renew this long before the access token runs out, so it does not expire on the way. */
        const val RENEW_EARLY_MS = 60_000L
    }
}
