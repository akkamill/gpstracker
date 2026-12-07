package com.example.gpstracker.server.auth

import com.example.gpstracker.server.accounts.Account
import com.example.gpstracker.server.accounts.InMemoryAccountRepository
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountServiceTest {
    private val repo = InMemoryAccountRepository()
    private val firstSignIns = mutableListOf<Account>()
    private val service = AccountService(repo) { firstSignIns += it }

    private fun user(subject: String, email: String? = "$subject@example.com", name: String? = "Ona", verified: Boolean = true) =
        SignedInUser(subject, email, verified, name)

    @Test
    fun `a new driver's account takes the sign-in service's id, and is reported once`() = runBlocking {
        val subject = UUID.randomUUID().toString()
        val id = service.accountFor(user(subject))
        assertEquals(subject, id.toString())
        assertEquals(id, service.accountFor(user(subject)))
        assertEquals(listOf(id), firstSignIns.map { it.id })
    }

    @Test
    fun `a subject that is not a uuid still gets an account`() = runBlocking {
        val id = service.accountFor(user("google-1234"))
        assertEquals(id, service.accountFor(user("google-1234")))
    }

    @Test
    fun `without a name the email's first part is shown`() = runBlocking {
        val id = service.accountFor(user("a", email = " Ona.P@Example.com ", name = " "))
        assertEquals("ona.p", service.account(id).name)
        assertEquals("ona.p@example.com", service.account(id).email)
    }

    @Test
    fun `linking an older account reports it, so the demo account gets its trips`() = runBlocking {
        val demo = Account(UUID.randomUUID(), null, DemoAccount.EMAIL, "Demo Driver")
        repo.insert(demo)
        assertEquals(demo.id, service.accountFor(user("demo-subject", email = DemoAccount.EMAIL)))
        assertEquals(listOf(demo.copy(subject = "demo-subject")), firstSignIns)
    }
}
