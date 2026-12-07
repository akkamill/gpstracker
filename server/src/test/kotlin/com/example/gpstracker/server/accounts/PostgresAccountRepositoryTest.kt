package com.example.gpstracker.server.accounts

import com.example.gpstracker.server.db.Database
import com.example.gpstracker.server.db.TestPostgres
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The real migrations and queries against PostgreSQL in Docker (skipped without Docker). */
class PostgresAccountRepositoryTest {
    private val dataSource by lazy { TestPostgres.dataSource() }
    private val repo by lazy { PostgresAccountRepository(dataSource) }

    private fun account(email: String, subject: String? = null) = Account(UUID.randomUUID(), subject, email, "Ona")

    @Test
    fun accountsAreStoredAndFound() = runBlocking {
        val ona = account("ona-${UUID.randomUUID()}@example.com")
        assertTrue(repo.insert(ona))
        assertEquals(ona, repo.findByEmail(ona.email))
        assertEquals(ona, repo.findById(ona.id))
        assertNull(repo.findByEmail("nobody@example.com"))
    }

    @Test
    fun anEmailIsStoredOnlyOnce() = runBlocking {
        val email = "twice-${UUID.randomUUID()}@example.com"
        assertTrue(repo.insert(account(email)))
        assertFalse(repo.insert(account(email)))
    }

    @Test
    fun anOlderAccountIsLinkedOnceAndRenamed() = runBlocking {
        val older = account("older-${UUID.randomUUID()}@example.com")
        repo.insert(older)
        val subject = UUID.randomUUID().toString()
        repo.link(older.id, subject)
        repo.link(older.id, "someone-else")
        repo.rename(older.id, "Ona P.")
        assertEquals(older.copy(subject = subject, name = "Ona P."), repo.findBySubject(subject))
        assertNull(repo.findBySubject("someone-else"))
        assertFalse(repo.insert(account("new-${UUID.randomUUID()}@example.com", subject = subject)))
    }

    @Test
    fun everyMigrationRanOnceOnAFreshDatabase() {
        assertTrue(Database.isUp(dataSource))
        val scripts = javaClass.classLoader.getResource("db/migration")!!.let { java.io.File(it.toURI()).list()!!.size }
        assertEquals(scripts, TestPostgres.migrationsRun)
        assertEquals(0, Database.migrate(dataSource))
    }
}
