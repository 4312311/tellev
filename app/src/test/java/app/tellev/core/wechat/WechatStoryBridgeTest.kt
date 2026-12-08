package app.tellev.core.wechat

import app.tellev.core.extension.ExtensionSettingsStore
import app.tellev.core.model.Persona
import app.tellev.core.prompt.worldInfoBudgetFor
import app.tellev.core.prompt.WorldInfoPosition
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
        val entry = bridge.storyWorldBook()!!.entries.single { it.id == WechatStoryBridge.STORY_ENTRY_ID }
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

    /** The story slot's rules become [text]: the user's own preset, picked. */
    private suspend fun useStoryRules(text: String) {
        settingsStore.save(settingsStore.load().using(WechatPromptSlot.STORY, text))
    }

    private fun WechatSettings.using(slot: WechatPromptSlot, text: String) = copy(
        promptPresets = promptPresets + (slot.id to listOf(WechatPromptPreset("id", "我的规则", text))),
        promptSelection = promptSelection + (slot.id to "id"),
    )

    @Test fun `the user's rules decide where the phone's facts go`() = runBlocking {
        store.write("s1", phone())
        bridge.sessionId = "s1"
        useStoryRules("前缀 {{wxContacts}} 后缀")
        val content = bridge.storyWorldBook()!!.entries.single { it.id == WechatStoryBridge.STORY_ENTRY_ID }.content
        assertTrue("got: " + content, content.startsWith("前缀 联系人（只能使用这些名字）：\n- 江棠，关系：邻居"))
        assertTrue(content.endsWith("后缀"))
        // Rules that use a variable are not handed the whole block as well.
        assertFalse(content.contains("【微信当前状态】"))
        // Rules with no variable get it after them (no clock line: the story dates itself).
        useStoryRules("只管写正文。")
        assertTrue(bridge.storyWorldBook()!!.entries.single { it.id == WechatStoryBridge.STORY_ENTRY_ID }.content.startsWith("只管写正文。\n\n【微信当前状态】\nzyy 在微信里的昵称：zyy"))
    }

    @Test fun `the time tag is said once more next to where the model writes`() = runBlocking {
        store.write("s1", phone())
        bridge.sessionId = "s1"
        val tag = bridge.storyWorldBook()!!.entries.single { it.id == WechatStoryBridge.TIME_ENTRY_ID }
        // Always sent; placed in the chat one message from the end as a system line, not up
        // with the other world info the rules entry sits in.
        assertTrue(tag.constant)
        assertTrue(tag.enabled)
        assertTrue(tag.ignoreBudget)
        assertEquals(WorldInfoPosition.AT_DEPTH.value, tag.position)
        assertEquals(1, tag.depth)
        assertEquals(0, tag.role)
        assertTrue(tag.content.contains("<CurrentDateTime>年-月-日 时:分</CurrentDateTime>"))
        // A reply with no WeChat in it still has to carry the tag.
        assertTrue(tag.content.contains("没有任何微信内容时也必须写"))
        // It rides whatever rules the story slot uses: the user's own preset included.
        useStoryRules("只管写正文。")
        val entries = bridge.storyWorldBook()!!.entries
        assertEquals(listOf(WechatStoryBridge.STORY_ENTRY_ID, WechatStoryBridge.TIME_ENTRY_ID), entries.map { it.id })
        assertTrue(entries.first().content.startsWith("只管写正文。"))
        // And it is part of the same switch: off means nothing of the phone reaches the story.
        val off = WechatStoryBridge(store, settingsStore, enabled = { false })
        off.sessionId = "s1"
        assertNull(off.storyWorldBook())
    }

    @Test fun `world book budget is a quarter of the context`() {
        assertEquals(2000, worldInfoBudgetFor(8000))
        assertEquals(250_000, worldInfoBudgetFor(null))
        assertEquals(1, worldInfoBudgetFor(3))
    }

    @Test fun `the me line comes from the phone's own stored user info`() = runBlocking {
        // 微信不再实时继承 App 身份：存档空昵称兜底 "User"，存了什么注入什么。
        store.write("s1", phone().copy(userInfo = WxUserInfo(nickname = "")))
        bridge.sessionId = "s1"
        useStoryRules("只管写正文。")
        assertTrue(bridge.storyWorldBook()!!.entries.single { it.id == WechatStoryBridge.STORY_ENTRY_ID }.content.contains("User 在微信里的昵称：User"))
        // 「跟随正文身份」拷贝一次之后，存档里的昵称就是注入值（无 persona 参数可传）。
        store.write("s1", phone().copy(userInfo = WxUserInfo(nickname = "")).withPersonaCopied(Persona(id = "p", name = "小陆", description = "骑手")))
        assertTrue(bridge.storyWorldBook()!!.entries.single { it.id == WechatStoryBridge.STORY_ENTRY_ID }.content.contains("小陆 在微信里的昵称：小陆"))
    }
}
