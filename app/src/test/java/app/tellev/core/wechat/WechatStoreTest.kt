package app.tellev.core.wechat

import app.tellev.core.storage.StDirectoryLayout
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class WechatStoreTest {
    private val root = Files.createTempDirectory("tellev-wechat-store-")
    @After fun clean() { root.toFile().deleteRecursively() }

    private fun newStore() = WechatStore(StDirectoryLayout.fromRoot(root))

    @Test fun `missing session reads as empty data`() = runBlocking {
        assertEquals(WechatData(), newStore().read("s1"))
        assertNull(newStore().readRaw("s1"))
    }

    @Test fun `write then read roundtrips contacts chats and moments`() = runBlocking {
        val store = newStore()
        val contact = WxContact(id = "p1", nickname = "林雨", remark = "小雨", gender = WX_GENDER_FEMALE, relation = "同学", persona = "文静")
        val chat = WxChat(
            id = "c1", type = WX_CHAT_SINGLE, contactId = "p1", unread = 2,
            messages = listOf(
                WxMessage(id = "m1", senderId = "me", type = WX_MSG_TEXT, text = "你好", createdAtMillis = 5L),
                WxMessage(id = "m2", senderId = "p1", type = WX_MSG_IMAGE, text = "[image]a girl[/image]", mediaStatus = WX_MEDIA_PENDING, fromAi = true),
            ),
        )
        val data = WechatData(userInfo = WxUserInfo(nickname = "阿测"), contacts = listOf(contact), chats = listOf(chat))
        store.write("s1", data)
        assertEquals(data, store.read("s1"))
    }

    @Test fun `unknown fields are tolerated on load and dropped by update`() = runBlocking {
        val store = newStore()
        store.update("s2") { it.copy(userInfo = WxUserInfo(nickname = "甲")) }
        // Simulate a future version adding a field: patch the file JSON directly.
        val file = root.resolve("wechat").resolve("s2.json")
        val patched = store.readRaw("s2")!!.toMutableMap().apply {
            put("future_field", kotlinx.serialization.json.JsonPrimitive(1))
        }
        Files.write(file, kotlinx.serialization.json.JsonObject(patched).toString().toByteArray())
        // Loading tolerates the unknown field instead of crashing…
        assertEquals("甲", store.read("s2").userInfo.nickname)
        // …but the next typed update rewrites the document without it.
        store.update("s2") { it.copy(userInfo = WxUserInfo(nickname = "乙")) }
        assertEquals("乙", store.read("s2").userInfo.nickname)
        assertNull(store.readRaw("s2")!!["future_field"])
    }

    @Test fun `hostile session ids sanitize to a single file`() = runBlocking {
        val store = newStore()
        store.update("a/b\\c:d") { it.copy(userInfo = WxUserInfo(nickname = "甲")) }
        assertTrue(root.resolve("wechat").toFile().list()!!.size == 1)
        assertEquals("甲", store.read("a/b\\c:d").userInfo.nickname)
    }

    @Test fun `delete removes the document`() = runBlocking {
        val store = newStore()
        store.write("s3", WechatData(userInfo = WxUserInfo(nickname = "甲")))
        store.delete("s3")
        assertEquals(WechatData(), store.read("s3"))
    }
}
