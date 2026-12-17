package app.tellev.core.wechat

import app.tellev.core.model.MessageRole
import app.tellev.core.extension.ExtensionSettingsStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * 预设模式（[WechatSettings.presetMode]）的合成与解析，见 docs/WECHAT_PRESET_MODE_DESIGN.md：
 * 历史楼层化、合成卡 / persona、格式尾注落位、导入预设的解析。
 */
class WechatPresetModeTest {

    private fun data(nickname: String = "阿测") = WechatData(
        userInfo = WxUserInfo(nickname = nickname),
        contacts = listOf(WxContact(id = "p1", nickname = "林雨")),
    )

    /** 我一条 → 对方两条 → 我一条：两轮。 */
    private fun chat() = WxChat(
        id = "c1", type = WX_CHAT_SINGLE, contactId = "p1",
        messages = listOf(
            WxMessage(id = "m1", senderId = WX_ME, type = WX_MSG_TEXT, text = "早", createdAtMillis = 1_760_000_000_000L),
            WxMessage(id = "m2", senderId = "p1", type = WX_MSG_TEXT, text = "早呀", createdAtMillis = 1_760_000_060_000L, fromAi = true),
            WxMessage(id = "m3", senderId = "p1", type = WX_MSG_TEXT, text = "怎么了", createdAtMillis = 1_760_000_120_000L, fromAi = true),
            WxMessage(id = "m4", senderId = WX_ME, type = WX_MSG_TEXT, text = "没事", createdAtMillis = 1_760_000_180_000L),
        ),
    )

    @Test
    fun `floors group consecutive sides and assistant floor reads like a real reply`() {
        // 待回复的 m4 由调用方剔除：历史只剩第一轮。
        val chat = chat().copy(messages = chat().messages.dropLast(1))
        val floors = WechatPromptKit.presetModeFloors(data(), chat, 200)
        assertEquals(2, floors.size)
        assertEquals(MessageRole.User, floors[0].role)
        assertTrue(floors[0].content.contains("[文本]阿测: 早"))
        assertEquals(MessageRole.Assistant, floors[1].role)
        val block = floors[1].content
        assertTrue(block.startsWith("<CurrentDateTime>"))
        assertTrue(block.contains("""<wechat date="2025-10-09" chatType="私聊" chatName="林雨">"""))
        assertTrue(block.contains("[文本]林雨: 早呀"))
        assertTrue(block.contains("[文本]林雨: 怎么了"))
        // 块内行用短时间戳（与回复格式一致），不带日期。
        assertTrue(block.contains("[16:"))
        assertFalse(block.contains("[2025-10-09 16:"))
        assertTrue(block.trimEnd().endsWith("</wechat>"))
    }

    @Test
    fun `empty history makes no floors`() {
        assertTrue(WechatPromptKit.presetModeFloors(data(), WxChat(id = "c1", type = WX_CHAT_SINGLE, contactId = "p1"), 200).isEmpty())
    }

    @Test
    fun `synthetic card and persona carry the wechat sides`() {
        val card = WechatPromptKit.presetModeCharacter("林雨", "- 林雨，人设：文静", "剧情背景")
        assertEquals("林雨", card.name)
        assertEquals("- 林雨，人设：文静", card.description)
        assertEquals("剧情背景", card.scenario)
        assertEquals("Assistant", WechatPromptKit.presetModeCharacter("", "", "").name)
        val persona = WechatPromptKit.presetModePersona("阿测", "描述")
        assertEquals("阿测", persona.name)
        assertEquals("User", WechatPromptKit.presetModePersona("", "").name)
    }

    @Test
    fun `tail carries rules slot and priority line`() {
        val settings = WechatSettings().copy(
            promptPresets = mapOf(WechatPromptSlot.SINGLE.id to listOf(WechatPromptPreset("s1", "我的单聊", "按我写的来 {{chatName}}"))),
            promptSelection = mapOf(WechatPromptSlot.SINGLE.id to "s1"),
        )
        val vars = mapOf("user" to "阿测", "chatName" to "林雨")
        val tail = WechatPromptKit.presetModeTail(settings, chat(), vars)
        assertEquals("按我写的来 林雨", tail.substringBefore("\n\n"))
        assertTrue(tail.contains("输出格式以上面的微信格式规范为准"))
        // 群聊用群聊槽（内置默认）。
        val groupTail = WechatPromptKit.presetModeTail(WechatSettings(), chat().copy(type = WX_CHAT_GROUP), vars)
        assertTrue(groupTail.contains("微信群聊"))
    }

    @Test
    fun `tail goes last but stays before a trailing assistant prefill`() {
        val tail = "尾注"
        val sys = app.tellev.core.prompt.PromptMessage(MessageRole.System, content = "系统")
        val usr = app.tellev.core.prompt.PromptMessage(MessageRole.User, content = "输入")
        val prefill = app.tellev.core.prompt.PromptMessage(MessageRole.Assistant, content = "<think_nya>喵</think_nya>")
        val plain = WechatPromptKit.withPresetModeTail(listOf(sys, usr), tail)
        assertEquals(3, plain.size)
        assertEquals(tail, plain.last().content)
        val withPrefill = WechatPromptKit.withPresetModeTail(listOf(sys, usr, prefill), tail)
        assertEquals(4, withPrefill.size)
        assertEquals(tail, withPrefill[2].content)
        assertEquals(MessageRole.Assistant, withPrefill.last().role)
    }

    @Test
    fun `imported preset parses prompts and samplers`() {
        val json = """
            {"temperature": 1.05, "top_p": 0.97,
             "prompts": [{"identifier": "main", "name": "Main", "role": "system", "content": "你好 {{char}}"}],
             "prompt_order": [{"character_id": 100001, "order": [{"identifier": "main", "enabled": true}]}]}
        """.trimIndent()
        val preset = WechatPromptKit.parseImportedPreset("我的预设", json, "openai-compatible")
        assertTrue(preset != null)
        assertEquals(1.05, preset!!.temperature!!, 1e-9)
        assertEquals(0.97, preset.topP!!, 1e-9)
        assertEquals(1, preset.prompts.size)
        assertEquals("你好 {{char}}", preset.prompts.first().content)
        // 名字即文件名去后缀。
        assertEquals("我的预设", preset.name)
        assertNull(WechatPromptKit.parseImportedPreset("坏", "{not json", "openai-compatible"))
        assertNull(WechatPromptKit.parseImportedPreset("空", "  ", "openai-compatible"))
    }

    @Test
    fun `preset mode defaults to off and roundtrips`() = runBlocking {
        assertFalse(WechatSettings().presetMode)
        assertEquals("", WechatSettings().presetModePresetJson)
        val root = Files.createTempDirectory("wx-preset-rt-")
        val store = WechatSettingsStore(ExtensionSettingsStore(root))
        store.save(WechatSettings(presetMode = true, presetModePresetName = "我的预设", presetModePresetJson = "{}"))
        val loaded = store.load()
        assertTrue(loaded.presetMode)
        assertEquals("我的预设", loaded.presetModePresetName)
        root.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun `continuous history defaults off and roundtrips`() = runBlocking {
        // 「历史保持连续」默认关 = 现状（@深度 条目照插历史中间）；开了要能存取。
        assertFalse(WechatSettings().presetModeContinuousHistory)
        val root = Files.createTempDirectory("wx-cont-rt-")
        val store = WechatSettingsStore(ExtensionSettingsStore(root))
        store.save(WechatSettings(presetMode = true, presetModeContinuousHistory = true))
        assertTrue(store.load().presetModeContinuousHistory)
        // 旧存档没有这个字段：读出来就是默认的关。
        store.save(WechatSettings(presetMode = true))
        assertFalse(store.load().presetModeContinuousHistory)
        root.toFile().deleteRecursively()
        Unit
    }
}
