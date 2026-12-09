package com.phoneuse.agent.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 基于临时文件写入与原子替换的轻量本地 JSON 文件持久化工具。
 */
class AtomicJsonStore(
    private val targetFile: File,
    val json: Json = DEFAULT_JSON
) {
    private val fileLock = Any()

    fun <T> readOrDefault(serializer: KSerializer<T>, defaultValue: () -> T): T =
        synchronized(fileLock) {
            if (!targetFile.exists()) return defaultValue()
            val raw = runCatching { targetFile.readText(StandardCharsets.UTF_8) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: return defaultValue()
            runCatching { json.decodeFromString(serializer, raw) }
                .getOrElse { defaultValue() }
        }

    fun <T> write(serializer: KSerializer<T>, value: T) {
        val payload = json.encodeToString(serializer, value).toByteArray(StandardCharsets.UTF_8)
        synchronized(fileLock) {
            val parent = targetFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val tmpFile = File(parent, "${targetFile.name}.${System.nanoTime()}.tmp")
            try {
                tmpFile.writeBytes(payload)
                val moved = runCatching {
                    Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                    true
                }.getOrElse {
                    runCatching {
                        Files.move(
                            tmpFile.toPath(),
                            targetFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                        true
                    }.getOrDefault(false)
                }
                if (!moved) {
                    if (targetFile.exists()) {
                        targetFile.delete()
                    }
                    if (!tmpFile.renameTo(targetFile)) {
                        targetFile.writeBytes(payload)
                    }
                }
            } finally {
                if (tmpFile.exists()) {
                    tmpFile.delete()
                }
            }
        }
    }

    companion object {
        val DEFAULT_JSON: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = true
        }
    }
}
