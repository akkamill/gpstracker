package com.example.gpstracker.server.accounts

import java.util.UUID
import javax.sql.DataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A driver's account on the server. [subject] is the driver's id in the sign-in service; null
 * for an older account that has not signed in through it yet. [email] is always lower-case.
 */
data class Account(
    val id: UUID,
    val subject: String?,
    val email: String,
    val name: String,
) {
    override fun toString() = "Account(id=$id, subject=$subject, email=***, name=***)"
}

interface AccountRepository {
    suspend fun findBySubject(subject: String): Account?

    suspend fun findByEmail(email: String): Account?

    suspend fun findById(id: UUID): Account?

    /** Returns false when the email or the subject is already taken. */
    suspend fun insert(account: Account): Boolean

    /** Links an older account to its sign-in service user. */
    suspend fun link(id: UUID, subject: String)

    suspend fun rename(id: UUID, name: String)
}

/** Accounts in PostgreSQL. JDBC blocks, so every query runs on the IO threads. */
class PostgresAccountRepository(private val dataSource: DataSource) : AccountRepository {
    override suspend fun findBySubject(subject: String): Account? = query("SELECT * FROM accounts WHERE subject = ?", subject)

    override suspend fun findByEmail(email: String): Account? = query("SELECT * FROM accounts WHERE email = ?", email)

    override suspend fun findById(id: UUID): Account? = query("SELECT * FROM accounts WHERE id = ?", id)

    override suspend fun insert(account: Account): Boolean = update(
        "INSERT INTO accounts (id, subject, email, name) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING",
        account.id,
        account.subject,
        account.email,
        account.name,
    ) == 1

    override suspend fun link(id: UUID, subject: String) {
        update("UPDATE accounts SET subject = ? WHERE id = ? AND subject IS NULL", subject, id)
    }

    override suspend fun rename(id: UUID, name: String) {
        update("UPDATE accounts SET name = ? WHERE id = ?", name, id)
    }

    private suspend fun update(sql: String, vararg values: Any?): Int = withContext(Dispatchers.IO) {
        dataSource.connection.use { connection ->
            connection.prepareStatement(sql).use { statement ->
                values.forEachIndexed { i, value -> statement.setObject(i + 1, value) }
                statement.executeUpdate()
            }
        }
    }

    private suspend fun query(sql: String, value: Any): Account? = withContext(Dispatchers.IO) {
        dataSource.connection.use { connection ->
            connection.prepareStatement(sql).use { statement ->
                statement.setObject(1, value)
                statement.executeQuery().use { rows ->
                    if (!rows.next()) {
                        null
                    } else {
                        Account(
                            id = rows.getObject("id", UUID::class.java),
                            subject = rows.getString("subject"),
                            email = rows.getString("email"),
                            name = rows.getString("name"),
                        )
                    }
                }
            }
        }
    }
}

/** Accounts in memory, for tests and for running the server without a database. */
class InMemoryAccountRepository : AccountRepository {
    private val accounts = LinkedHashMap<UUID, Account>()

    override suspend fun findBySubject(subject: String): Account? = synchronized(accounts) {
        accounts.values.firstOrNull {
            it.subject ==
                subject
        }
    }

    override suspend fun findByEmail(email: String): Account? = synchronized(accounts) { accounts.values.firstOrNull { it.email == email } }

    override suspend fun findById(id: UUID): Account? = synchronized(accounts) { accounts[id] }

    override suspend fun insert(account: Account): Boolean = synchronized(accounts) {
        val taken = account.id in accounts ||
            accounts.values.any { it.email == account.email || (account.subject != null && it.subject == account.subject) }
        if (taken) return false
        accounts[account.id] = account
        true
    }

    override suspend fun link(id: UUID, subject: String) = synchronized(accounts) {
        accounts[id]?.takeIf { it.subject == null }?.let { accounts[id] = it.copy(subject = subject) }
        Unit
    }

    override suspend fun rename(id: UUID, name: String) = synchronized(accounts) {
        accounts[id]?.let { accounts[id] = it.copy(name = name) }
        Unit
    }
}
