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

    @Test fun `missing settings load as defaults`() = runBlocking {
        assertEquals(WechatSettings(), WechatSettingsStore(ExtensionSettingsStore(root)).load())
    }

    @Test fun `save then load roundtrips all fields`() = runBlocking {
        val store = WechatSettingsStore(ExtensionSettingsStore(root))
        val settings = WechatSettings(
            apiMode = WX_API_CUSTOM,
            customProviderId = "custom:abc",
            jailbreakPrompt = "破限",
            chatPrompt = "规则",
            momentsPrompt = "朋友圈",
            aiContactPrompt = "联系人",
            worldBookIds = listOf("w1", "w2"),
            includeStoryContext = false,
            storyContextFloors = 5,
            storyContextFloorCharLimit = 200,
            historyMessageLimit = 20,
            temperature = 0.9,
            maxTokens = 512,
        )
        store.save(settings)
        assertEquals(settings, store.load())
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
