package com.example.gpstracker.data.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

/** Who used the app last, so they do not have to sign in again after a restart. */
sealed interface SavedSession {
    data object None : SavedSession

    data object Guest : SavedSession

    /** A server account and the sign-in service's tokens for it. */
    data class SignedIn(
        val accountId: String,
        val name: String,
        val email: String,
        val tokens: SignInTokens,
    ) : SavedSession {
        override fun toString() = "SignedIn(accountId=$accountId, name=***, email=***, tokens=$tokens)"
    }
}

interface SessionStore {
    suspend fun load(): SavedSession

    suspend fun save(session: SavedSession)
}

/** Keeps the session in memory only, for tests. */
class InMemorySessionStore(private var session: SavedSession = SavedSession.None) : SessionStore {
    override suspend fun load(): SavedSession = session

    override suspend fun save(session: SavedSession) {
        this.session = session
    }
}

/**
 * Keeps the session in a preferences file of its own, in the app's private storage, never a
 * password. The file is left out of backups (see res/xml), so the tokens stay on this phone.
 */
class DataStoreSessionStore(private val store: DataStore<Preferences>) : SessionStore {
    private val kind = stringPreferencesKey("kind")
    private val accountId = stringPreferencesKey("account_id")
    private val name = stringPreferencesKey("name")
    private val email = stringPreferencesKey("email")
    private val accessToken = stringPreferencesKey("access_token")
    private val accessExpiresAt = longPreferencesKey("access_expires_at_ms")
    private val refreshToken = stringPreferencesKey("refresh_token")

    override suspend fun load(): SavedSession {
        val prefs = store.data.first()
        return when (prefs[kind]) {
            KIND_GUEST -> SavedSession.Guest

            KIND_SIGNED_IN -> signedIn(prefs) ?: SavedSession.None

            // includes sessions of older versions (phone-only accounts, the server's own
            // passwords): those drivers sign in once more
            else -> SavedSession.None
        }
    }

    /** Null when any part is missing. */
    private fun signedIn(prefs: Preferences): SavedSession.SignedIn? {
        val expires = prefs[accessExpiresAt] ?: return null
        val parts = listOf(accountId, name, email, accessToken, refreshToken).map { prefs[it] ?: return null }
        return SavedSession.SignedIn(
            accountId = parts[0],
            name = parts[1],
            email = parts[2],
            tokens = SignInTokens(accessToken = parts[3], accessExpiresAtMs = expires, refreshToken = parts[4]),
        )
    }

    override suspend fun save(session: SavedSession) {
        store.edit { prefs ->
            prefs.clear()
            when (session) {
                SavedSession.None -> Unit

                SavedSession.Guest -> prefs[kind] = KIND_GUEST

                is SavedSession.SignedIn -> {
                    prefs[kind] = KIND_SIGNED_IN
                    prefs[accountId] = session.accountId
                    prefs[name] = session.name
                    prefs[email] = session.email
                    prefs[accessToken] = session.tokens.accessToken
                    prefs[accessExpiresAt] = session.tokens.accessExpiresAtMs
                    prefs[refreshToken] = session.tokens.refreshToken
                }
            }
        }
    }

    private companion object {
        const val KIND_GUEST = "guest"
        const val KIND_SIGNED_IN = "sign_in_service"
    }
}
