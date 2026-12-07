package app.tellev.core.wechat

import app.tellev.core.extension.ExtensionSettingsStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class WechatSettingsStoreTest {
    private val root = Files.createTempDirectory("tellev-wechat-settings-")
    @After fun clean() { root.toFile().deleteRecursively() }

    @Test fun `missing settings get prompt slots seeded once`() = runBlocking {
        val store = WechatSettingsStore(ExtensionSettingsStore(root))
        val loaded = store.load()
        assertTrue(loaded.promptsInitialized)
        assertEquals(WechatPromptKit.INITIAL_JAILBREAK_PROMPT, loaded.jailbreakPrompt)
        assertEquals(WechatPromptKit.initialSingleChatPrompt(), loaded.singleChatPrompt)
        assertEquals(WechatPromptKit.initialGroupChatPrompt(), loaded.groupChatPrompt)
        assertEquals(WechatPromptKit.initialContactPrompt(), loaded.aiContactPrompt)
        // Seeding persisted: a fresh store reads the seeded values instead of re-seeding.
        assertEquals(loaded, WechatSettingsStore(ExtensionSettingsStore(root)).load())
    }

    @Test fun `blank slots are not re-seeded after initialization`() = runBlocking {
        val store = WechatSettingsStore(ExtensionSettingsStore(root))
        store.load()
        store.save(WechatSettings(jailbreakPrompt = "", promptsInitialized = true))
        assertEquals("", store.load().jailbreakPrompt)
    }

    @Test fun `save then load roundtrips all fields`() = runBlocking {
        val store = WechatSettingsStore(ExtensionSettingsStore(root))
        val settings = WechatSettings(
            apiMode = WX_API_CUSTOM,
            customProviderId = "custom:abc",
            jailbreakPrompt = "破限",
            chatPrompt = "规则",
            singleChatPrompt = "单聊",
            groupChatPrompt = "群聊",
            momentsPrompt = "朋友圈",
            aiContactPrompt = "联系人",
            worldBookIds = listOf("w1", "w2"),
            worldBookCharLimit = 8000,
            worldBookExcludedEntries = mapOf("w1" to listOf("0", "3")),
            includeStoryContext = false,
            storyContextFloors = 5,
            storyContextFilter = WX_STORY_FILTER_INSIDE,
            storyContextFilterTags = "content, dream_body",
            historyMessageLimit = 20,
            temperature = 0.9,
            maxTokens = 512,
            promptsInitialized = true,
        )
        store.save(settings)
        // Loading runs the seed rounds the stored version is behind: rounds 1–2 fill blanks
        // (nothing to fill here), round 3 replaces the two moments-protocol slots outright
        // because the old texts cannot drive the new parser. Everything else comes back as saved.
        assertEquals(
            settings.copy(
                storyWechatPrompt = WechatPromptKit.initialStoryWechatPrompt(),
                momentsPrompt = WechatPromptKit.initialMomentsPrompt(),
                promptSeedVersion = 3,
            ),
            store.load(),
        )
    }

    @Test fun `unrelated extension settings are not clobbered`() = runBlocking {
        val base = ExtensionSettingsStore(root)
        base.saveSettings("other_ext", kotlinx.serialization.json.buildJsonObject {
            put("keep", kotlinx.serialization.json.JsonPrimitive(7))
        })
        WechatSettingsStore(base).save(WechatSettings(chatPrompt = "规则"))
        assertEquals(
            7,
            base.getSettings("other_ext")["keep"]!!.toString().toInt(),
        )
        assertTrue(base.getSettings("wechat")["settings"].toString().contains("规则"))
    }
}
