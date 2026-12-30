package app.thelauncher.account

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WebVaultTest {
	private val keys = AccountKeys(ByteArray(32) { 7 })
	private val asked = mutableListOf<List<String?>>()
	private fun vault(code: Int, text: String) = WebVault { method, path, headers, body -> asked += listOf(method, path, headers["Authorization"], body); code to text }

	@Test fun whatTheServerSays() = runBlocking {
		assertEquals(Vault.Got.Found(3, "x"), vault(200, """{"version":3,"body":"x"}""").get(keys))
		assertEquals(Vault.Got.Moved(mapOf("tv" to "note")), vault(200, """{"moved":{"tv":"note"}}""").get(keys))
		assertEquals(Vault.Got.Missing, vault(404, """{"error":"no setup"}""").get(keys))
		assertEquals(Vault.Put.CONFLICT, vault(409, "{}").put(keys, 1, "x"))
		assertEquals(Vault.Taken.TooOld, vault(410, "{}").take("c"))
		assertEquals(Vault.Taken.Unknown, vault(404, """{"error":"no code"}""").take("c"))
	}

	/** A hotel's sign-in page or a broken server must never look like "deleted": this TV would leave the account. */
	@Test fun anythingElseIsNoAnswer() = runBlocking {
		listOf(404 to "Not found", 404 to "{}", 200 to "<html>", 200 to "{}", 500 to "", 403 to "{}").forEach { (code, text) ->
			assertTrue("$code $text", runCatching { vault(code, text).get(keys) }.exceptionOrNull() is IOException)
		}
	}

	@Test fun theProofIsNeverInAnAddress() = runBlocking {
		vault(200, """{"version":1,"body":"x"}""").get(keys)
		val (_, path, header, _) = asked.single()
		assertFalse(keys.address in path!! || keys.proof in path)
		assertEquals("setl ${keys.address}.${keys.proof}", header)
	}
}
