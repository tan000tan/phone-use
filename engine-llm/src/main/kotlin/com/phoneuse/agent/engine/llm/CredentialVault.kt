package com.phoneuse.agent.engine.llm

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.crypto.tink.Aead
import com.google.crypto.tink.BinaryKeysetReader
import com.google.crypto.tink.BinaryKeysetWriter
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 凭据保险库契约：按别名安全增删改查加密存储的 API Key。
 * 严禁在配置模型、JSON 文件或日志中以明文持久化密钥。
 */
interface CredentialVault {
    suspend fun putApiKey(alias: String, apiKey: String)
    suspend fun getApiKey(alias: String): String?
    suspend fun removeApiKey(alias: String): Boolean
    suspend fun hasApiKey(alias: String): Boolean
    suspend fun listAliases(): Set<String>
    suspend fun clear()
}

/**
 * 密钥掩码与日志脱敏工具，确保界面展示与错误诊断永不泄露完整明文密钥。
 */
object ApiKeyMasker {
    fun mask(apiKey: String): String {
        val trimmed = apiKey.trim()
        if (trimmed.length <= 8) return "****"
        val prefix = trimmed.take(3)
        val suffix = trimmed.takeLast(4)
        return "$prefix****$suffix"
    }

    fun redactSensitiveText(text: String, secrets: Collection<String>): String {
        var sanitized = text
        secrets.asSequence()
            .filter { it.isNotBlank() }
            .sortedByDescending { it.length }
            .forEach { secret ->
                sanitized = sanitized.replace(secret, "***")
            }
        return sanitized
    }
}

/**
 * Tink Keyset 与密文条目存储后端抽象，支持 AndroidKeyStore 生产后端与 JVM 纯内存单测后端切换。
 */
interface KeysetStorageBackend {
    fun loadEncryptedKeyset(): ByteArray?
    fun saveEncryptedKeyset(bytes: ByteArray)
    fun loadCiphertexts(): Map<String, String>
    fun saveCiphertexts(entries: Map<String, String>)
    fun wrapMasterKeyAead(): Aead
}

/**
 * JVM 单元测试专用的纯内存/软件 Tink 存储后端，不依赖 Android Keystore，支持完全离线运行。
 */
class InMemoryKeysetStorageBackend : KeysetStorageBackend {
    private val masterHandle: KeysetHandle by lazy {
        TinkInitializer.ensureRegistered()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
    }
    private var encryptedKeyset: ByteArray? = null
    private var ciphertexts: Map<String, String> = emptyMap()

    override fun loadEncryptedKeyset(): ByteArray? = encryptedKeyset?.copyOf()

    override fun saveEncryptedKeyset(bytes: ByteArray) {
        encryptedKeyset = bytes.copyOf()
    }

    override fun loadCiphertexts(): Map<String, String> = ciphertexts.toMap()

    override fun saveCiphertexts(entries: Map<String, String>) {
        ciphertexts = entries.toMap()
    }

    override fun wrapMasterKeyAead(): Aead = masterHandle.getPrimitive(Aead::class.java)
}

/**
 * 基于 Android 原生 AndroidKeyStore（AES-256-GCM 主密钥）封装的持久化存储后端。
 * 不使用已废弃的 EncryptedSharedPreferences；密钥集与密文均存于应用私有目录。
 */
class AndroidKeystoreStorageBackend(
    private val context: Context,
    private val masterKeyAlias: String = DEFAULT_MASTER_KEY_ALIAS,
    private val keysetFileName: String = DEFAULT_KEYSET_FILE,
    private val entriesFileName: String = DEFAULT_ENTRIES_FILE
) : KeysetStorageBackend {

    private val json = Json { ignoreUnknownKeys = true }

    override fun loadEncryptedKeyset(): ByteArray? {
        val file = File(context.filesDir, keysetFileName)
        return if (file.exists()) file.readBytes() else null
    }

    override fun saveEncryptedKeyset(bytes: ByteArray) {
        writeAtomically(File(context.filesDir, keysetFileName), bytes)
    }

    override fun loadCiphertexts(): Map<String, String> {
        val file = File(context.filesDir, entriesFileName)
        if (!file.exists()) return emptyMap()
        val raw = file.readText(StandardCharsets.UTF_8)
        if (raw.isBlank()) return emptyMap()
        return json.decodeFromString<Map<String, String>>(raw)
    }

    override fun saveCiphertexts(entries: Map<String, String>) {
        val serialized = json.encodeToString(entries).toByteArray(StandardCharsets.UTF_8)
        writeAtomically(File(context.filesDir, entriesFileName), serialized)
    }

    override fun wrapMasterKeyAead(): Aead {
        val secretKey = getOrCreateMasterKey()
        return AndroidKeystoreAeadAdapter(secretKey)
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(masterKeyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            masterKeyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (target.exists() && !tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        } else if (!target.exists() && !tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }

    private class AndroidKeystoreAeadAdapter(
        private val secretKey: SecretKey
    ) : Aead {
        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray?): ByteArray {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            if (associatedData != null && associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext)
            require(iv.size == GCM_IV_LENGTH_BYTES) { "Unexpected GCM IV length: ${iv.size}" }
            return ByteArray(iv.size + ciphertext.size).apply {
                System.arraycopy(iv, 0, this, 0, iv.size)
                System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
            }
        }

        override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray?): ByteArray {
            require(ciphertext.size > GCM_IV_LENGTH_BYTES) { "Ciphertext is too short" }
            val iv = ciphertext.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val payload = ciphertext.copyOfRange(GCM_IV_LENGTH_BYTES, ciphertext.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            if (associatedData != null && associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            return cipher.doFinal(payload)
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_LENGTH_BYTES = 12
        const val GCM_TAG_LENGTH_BITS = 128
        const val DEFAULT_MASTER_KEY_ALIAS = "phone_use_llm_master_key_v1"
        const val DEFAULT_KEYSET_FILE = "llm_vault_keyset.bin"
        const val DEFAULT_ENTRIES_FILE = "llm_vault_entries.json"
    }
}

/**
 * 基于 Google Tink（AES256-GCM）的协程安全凭据库实现。
 * 所有 Keystore 与 Keyset 访问均通过 [Mutex] 串行化，防止并发异常并保证 AAD 别名绑定。
 */
class TinkCredentialVault(
    private val backend: KeysetStorageBackend,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : CredentialVault {

    private val mutex = Mutex()
    private var cachedAead: Aead? = null

    init {
        TinkInitializer.ensureRegistered()
    }

    override suspend fun putApiKey(alias: String, apiKey: String) {
        validateAlias(alias)
        require(apiKey.isNotBlank()) { "API key must not be blank" }
        mutex.withLock {
            withContext(ioDispatcher) {
                val aead = getOrCreateDataAeadLocked()
                val encryptedBytes = aead.encrypt(
                    apiKey.toByteArray(StandardCharsets.UTF_8),
                    associatedDataFor(alias)
                )
                val encoded = Base64.getEncoder().encodeToString(encryptedBytes)
                val updated = backend.loadCiphertexts().toMutableMap()
                updated[alias] = encoded
                backend.saveCiphertexts(updated)
            }
        }
    }

    override suspend fun getApiKey(alias: String): String? {
        validateAlias(alias)
        return mutex.withLock {
            withContext(ioDispatcher) {
                val encoded = backend.loadCiphertexts()[alias] ?: return@withContext null
                val aead = getOrCreateDataAeadLocked()
                val cipherBytes = Base64.getDecoder().decode(encoded)
                val plainBytes = aead.decrypt(cipherBytes, associatedDataFor(alias))
                String(plainBytes, StandardCharsets.UTF_8)
            }
        }
    }

    override suspend fun removeApiKey(alias: String): Boolean {
        validateAlias(alias)
        return mutex.withLock {
            withContext(ioDispatcher) {
                val current = backend.loadCiphertexts()
                if (!current.containsKey(alias)) return@withContext false
                val updated = current.toMutableMap().apply { remove(alias) }
                backend.saveCiphertexts(updated)
                true
            }
        }
    }

    override suspend fun hasApiKey(alias: String): Boolean {
        validateAlias(alias)
        return mutex.withLock {
            withContext(ioDispatcher) {
                backend.loadCiphertexts().containsKey(alias)
            }
        }
    }

    override suspend fun listAliases(): Set<String> = mutex.withLock {
        withContext(ioDispatcher) {
            backend.loadCiphertexts().keys.toSet()
        }
    }

    override suspend fun clear() {
        mutex.withLock {
            withContext(ioDispatcher) {
                backend.saveCiphertexts(emptyMap())
            }
        }
    }

    override fun toString(): String = "TinkCredentialVault(secured=true)"

    private fun getOrCreateDataAeadLocked(): Aead {
        cachedAead?.let { return it }
        val masterAead = backend.wrapMasterKeyAead()
        val storedKeyset = backend.loadEncryptedKeyset()
        val handle = if (storedKeyset != null) {
            KeysetHandle.read(BinaryKeysetReader.withBytes(storedKeyset), masterAead)
        } else {
            KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).also { newHandle ->
                val out = ByteArrayOutputStream()
                newHandle.write(BinaryKeysetWriter.withOutputStream(out), masterAead)
                backend.saveEncryptedKeyset(out.toByteArray())
            }
        }
        return handle.getPrimitive(Aead::class.java).also { cachedAead = it }
    }

    private fun associatedDataFor(alias: String): ByteArray =
        "phone-use:credential:$alias".toByteArray(StandardCharsets.UTF_8)

    private companion object {
        val ALIAS_PATTERN = Regex("^[A-Za-z0-9._-]{1,64}$")
        val FORBIDDEN_PLAINTEXT_PREFIXES = listOf("sk-", "rk-", "pk-", "aiza")

        fun validateAlias(alias: String) {
            require(ALIAS_PATTERN.matches(alias)) {
                "Credential alias must match ^[A-Za-z0-9._-]{1,64}$"
            }
            val lower = alias.lowercase()
            require(FORBIDDEN_PLAINTEXT_PREFIXES.none { lower.startsWith(it) }) {
                "Credential alias must not look like a plaintext API key"
            }
        }
    }
}

internal object TinkInitializer {
    @Volatile
    private var registered = false

    fun ensureRegistered() {
        if (!registered) {
            synchronized(this) {
                if (!registered) {
                    AeadConfig.register()
                    registered = true
                }
            }
        }
    }
}
