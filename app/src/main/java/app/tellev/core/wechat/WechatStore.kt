package app.tellev.core.wechat

import app.tellev.core.storage.JournaledFileWriter
import app.tellev.core.storage.StDirectoryLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.nio.file.Path

/**
 * Per-session WeChat phone persistence: one pretty-printed JSON per chat session under
 * `<root>/wechat/<sessionId>.json`, written through [JournaledFileWriter] like the extension
 * settings store. Missing files decode to an empty [WechatData]; a session id with path-hostile
 * characters is sanitized the same way ExtensionSettingsStore sanitizes extension ids.
 */
class WechatStore(private val layout: StDirectoryLayout) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    private val writer = JournaledFileWriter(layout.root)
    private val mutex = Mutex()

    private fun fileFor(sessionId: String): Path {
        val safe = sessionId.map { c ->
            if (c.isLetterOrDigit() || c == '-' || c == '_' || c == '.') c else '_'
        }.joinToString("")
        val dir = layout.root.resolve(DIR_NAME)
        dir.toFile().mkdirs()
        return dir.resolve("$safe.json")
    }

    suspend fun read(sessionId: String): WechatData = withContext(Dispatchers.IO) {
        val file = fileFor(sessionId)
        if (!file.toFile().isFile) return@withContext WechatData()
        runCatching {
            json.decodeFromString(WechatData.serializer(), file.toFile().readText())
        }.getOrDefault(WechatData())
    }

    suspend fun write(sessionId: String, data: WechatData) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                writer.write(fileFor(sessionId), json.encodeToString(data).toByteArray(Charsets.UTF_8))
            }
        }
    }

    /** Read-modify-write helper so concurrent senders can't clobber each other's messages. */
    suspend fun update(sessionId: String, transform: (WechatData) -> WechatData): WechatData {
        mutex.withLock {
            return withContext(Dispatchers.IO) {
                val file = fileFor(sessionId)
                val current = if (file.toFile().isFile) {
                    runCatching {
                        json.decodeFromString(WechatData.serializer(), file.toFile().readText())
                    }.getOrDefault(WechatData())
                } else {
                    WechatData()
                }
                val next = transform(current)
                writer.write(file, json.encodeToString(next).toByteArray(Charsets.UTF_8))
                next
            }
        }
    }

    suspend fun delete(sessionId: String) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val file = fileFor(sessionId)
                if (file.toFile().exists()) writer.delete(file)
            }
        }
    }

    /** Exposed for diagnostics/tests: the raw JSON of a session document. */
    suspend fun readRaw(sessionId: String): JsonObject? = withContext(Dispatchers.IO) {
        val file = fileFor(sessionId)
        if (!file.toFile().isFile) return@withContext null
        runCatching { json.decodeFromString(JsonObject.serializer(), file.toFile().readText()) }.getOrNull()
    }

    private companion object {
        const val DIR_NAME = "wechat"
    }
}
