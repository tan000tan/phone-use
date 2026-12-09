package com.phoneuse.agent.engine.llm

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialVaultTest {

    @Test
    fun putGetRemoveClearRoundTripEncryptsAtRest() = runTest {
        val backend = InMemoryKeysetStorageBackend()
        val vault = TinkCredentialVault(backend)

        assertNull(vault.getApiKey("missing_alias"))
        assertFalse(vault.hasApiKey("missing_alias"))

        val secret = "sk-test-secret-key-9876543210"
        vault.putApiKey("deepseek_main", secret)

        assertTrue(vault.hasApiKey("deepseek_main"))
        assertEquals(secret, vault.getApiKey("deepseek_main"))
        assertEquals(setOf("deepseek_main"), vault.listAliases())

        // 验证底层持久化存储中绝不出现明文密钥，也不被 Keyset 明文泄漏
        val storedCiphertexts = backend.loadCiphertexts()
        assertEquals(1, storedCiphertexts.size)
        val rawCiphertext = storedCiphertexts["deepseek_main"]!!
        assertNotEquals(secret, rawCiphertext)
        assertFalse(rawCiphertext.contains(secret))

        // 更新密钥可覆盖
        val updatedSecret = "sk-updated-key-00001111"
        vault.putApiKey("deepseek_main", updatedSecret)
        assertEquals(updatedSecret, vault.getApiKey("deepseek_main"))

        // 重建 Vault 实例共享同一后端仍可解密（验证 Keyset 持久化读写）
        val reopenedVault = TinkCredentialVault(backend)
        assertEquals(updatedSecret, reopenedVault.getApiKey("deepseek_main"))

        assertTrue(reopenedVault.removeApiKey("deepseek_main"))
        assertFalse(reopenedVault.removeApiKey("deepseek_main"))
        assertNull(reopenedVault.getApiKey("deepseek_main"))

        reopenedVault.putApiKey("k1", "sk-one")
        reopenedVault.putApiKey("k2", "sk-two")
        reopenedVault.clear()
        assertTrue(reopenedVault.listAliases().isEmpty())
    }

    @Test
    fun rejectInvalidAliasOrBlankSecretAndPreventCiphertextSwap() = runTest {
        val backend = InMemoryKeysetStorageBackend()
        val vault = TinkCredentialVault(backend)

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { vault.putApiKey("bad alias", "sk-123") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { vault.putApiKey("sk-plaintext-alias", "sk-123") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { vault.putApiKey("valid_alias", "   ") }
        }

        // 验证密文与 alias 绑定（AAD 校验），密文搬运到另一个 alias 下必须解密失败
        vault.putApiKey("alias_a", "sk-secret-a")
        val raw = backend.loadCiphertexts().toMutableMap()
        raw["alias_b"] = raw.getValue("alias_a")
        backend.saveCiphertexts(raw)

        val reopened = TinkCredentialVault(backend)
        assertEquals("sk-secret-a", reopened.getApiKey("alias_a"))
        assertThrows(Exception::class.java) {
            kotlinx.coroutines.runBlocking { reopened.getApiKey("alias_b") }
        }
    }

    @Test
    fun concurrentCoroutinesAccessIsSerializedSafely() = runTest {
        val backend = InMemoryKeysetStorageBackend()
        val vault = TinkCredentialVault(backend)

        val jobs = (1..24).map { idx ->
            async {
                val alias = "provider_$idx"
                val key = "sk-concurrent-secret-$idx-value"
                vault.putApiKey(alias, key)
                alias to key
            }
        }
        val expected = jobs.awaitAll().toMap()
        assertEquals(expected.keys, vault.listAliases())
        expected.forEach { (alias, key) ->
            assertEquals(key, vault.getApiKey(alias))
        }
    }

    @Test
    fun maskerAndRedactorNeverExposeFullPlaintext() {
        val fullKey = "sk-proj-1234567890abcdef"
        val masked = ApiKeyMasker.mask(fullKey)
        assertFalse(masked.contains("1234567890"))
        assertTrue(masked.endsWith("cdef"))
        assertEquals("****", ApiKeyMasker.mask("short"))

        val logLine = "Auth failed for key=$fullKey on endpoint"
        val redacted = ApiKeyMasker.redactSensitiveText(logLine, listOf(fullKey))
        assertFalse(redacted.contains(fullKey))
        assertTrue(redacted.contains("***"))
    }
}
