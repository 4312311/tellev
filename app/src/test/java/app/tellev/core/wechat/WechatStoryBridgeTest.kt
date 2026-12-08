package app.tellev.core.wechat

import app.tellev.core.extension.ExtensionSettingsStore
import app.tellev.core.model.Persona
import app.tellev.core.prompt.worldInfoBudgetFor
import app.tellev.core.storage.StDirectoryLayout
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class WechatStoryBridgeTest {
    private val root = Files.createTempDirectory("tellev-wechat-bridge-")
    @After fun clean() { root.toFile().deleteRecursively() }

    private val store = WechatStore(StDirectoryLayout.fromRoot(root))
    private val settingsStore = WechatSettingsStore(ExtensionSettingsStore(root))
    private val bridge = WechatStoryBridge(store, settingsStore)

    private fun phone() = WechatData(
        userInfo = WxUserInfo(nickname = "zyy"),
        contacts = listOf(WxContact(id = "p1", nickname = "江棠", remark = "江棠阿姨", relation = "邻居")),
        chats = listOf(
            WxChat(
                id = "p1", type = WX_CHAT_SINGLE, contactId = "p1",
                messages = listOf(WxMessage(id = "m1", senderId = WX_ME, text = "在吗", createdAtMillis = 60_000L)),
            ),
        ),
    )

    @Test fun `the story is told who is on the phone and what is unanswered`() = runBlocking {
        store.write("s1", phone())
        bridge.sessionId = "s1"
        val entry = bridge.storyWorldBook()!!.entries.single()
        // Always sent, and counted in the world-book budget.
        assertTrue(entry.constant)
        assertTrue(entry.enabled)
        assertTrue(entry.ignoreBudget)
        assertTrue(entry.content.contains("江棠"))
        // The remark (江棠阿姨) is the user's private label: UI only, never injected.
        assertFalse(entry.content.contains("江棠阿姨"))
        assertTrue(entry.content.contains("尚未回复"))
        assertTrue(entry.content.contains("[文本]zyy: 在吗"))
    }

    @Test fun `nothing is injected without a phone, a session or anybody on it`() = runBlocking {
        bridge.sessionId = "nobody"
        assertNull(bridge.storyWorldBook())
        store.write("empty", WechatData(userInfo = WxUserInfo(nickname = "zyy")))
        bridge.sessionId = "empty"
        assertNull(bridge.storyWorldBook())
        bridge.sessionId = null
        assertNull(bridge.storyWorldBook())
    }

    @Test fun `the app-level switch off keeps every wechat content out of the story`() = runBlocking {
        store.write("s1", phone())
        val off = WechatStoryBridge(store, settingsStore, enabled = { false })
        off.sessionId = "s1"
        assertNull(off.storyWorldBook())
        // 开着时同一部手机照常注入。
        val on = WechatStoryBridge(store, settingsStore, enabled = { true })
        on.sessionId = "s1"
        assertTrue(on.storyWorldBook() != null)
    }

    @Test fun `the user's rules decide where the phone's facts go`() = runBlocking {
        store.write("s1", phone())
        bridge.sessionId = "s1"
        settingsStore.save(settingsStore.load().copy(storyWechatPrompt = "前缀 {{wxContacts}} 后缀"))
        val content = bridge.storyWorldBook()!!.entries.single().content
        assertTrue("got: " + content, content.startsWith("前缀 联系人（只能使用这些名字）：\n- 江棠，关系：邻居"))
        assertTrue(content.endsWith("后缀"))
        // Rules that use a variable are not handed the whole block as well.
        assertFalse(content.contains("【微信当前状态】"))
        // Rules with no variable get it after them (no clock line: the story dates itself).
        settingsStore.save(settingsStore.load().copy(storyWechatPrompt = "只管写正文。"))
        assertTrue(bridge.storyWorldBook()!!.entries.single().content.startsWith("只管写正文。\n\n【微信当前状态】\nzyy 在微信里的昵称：zyy"))
    }

    @Test fun `world book budget is a quarter of the context`() {
        assertEquals(2000, worldInfoBudgetFor(8000))
        assertEquals(250_000, worldInfoBudgetFor(null))
        assertEquals(1, worldInfoBudgetFor(3))
    }

    @Test fun `the me line inherits the persona name when no nickname is stored`() = runBlocking {
        store.write("s1", phone().copy(userInfo = WxUserInfo(nickname = "")))
        val inherited = WechatStoryBridge(store, settingsStore, personaProvider = { Persona(id = "p", name = "小陆", description = "骑手") })
        inherited.sessionId = "s1"
        val content = inherited.storyWorldBook()!!.entries.single().content
        // The rules carry {{wxMe}}: it expands to the inherited name…
        assertTrue("got: " + content.take(200), content.contains("微信昵称是「小陆」"))
        // …and the status block (appended because the example rules use no variable) says it too.
        settingsStore.save(settingsStore.load().copy(storyWechatPrompt = "只管写正文。"))
        assertTrue(inherited.storyWorldBook()!!.entries.single().content.contains("小陆 在微信里的昵称：小陆"))
        // Without a persona the stored (blank) nickname falls back as before.
        bridge.sessionId = "s1"
        assertTrue(bridge.storyWorldBook()!!.entries.single().content.contains("User 在微信里的昵称：User"))
    }
}
