package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模块任务契约（V2 docs/WECHAT_NEARBY_V2_DESIGN.md §2.2 / §2.5）：各调用取对材料、
 * 材料文本拼装、模块任务声明尾注原文。
 */
class WechatModuleTaskTest {

    @Test fun `map init and full share the widest material set`() {
        val full = moduleTaskMaterials(WxModuleTaskKinds.MAP_FULL)
        assertEquals(moduleTaskMaterials(WxModuleTaskKinds.MAP_INIT), full)
        for (key in listOf(
            WxModuleMaterials.CHARACTER, WxModuleMaterials.WORLD_BOOK, WxModuleMaterials.STORY,
            WxModuleMaterials.CHATS, WxModuleMaterials.CONTACTS, WxModuleMaterials.MOMENTS,
            WxModuleMaterials.NEARBY, WxModuleMaterials.FEED, WxModuleMaterials.ME,
        )) {
            assertTrue(key, key in full)
        }
    }

    @Test fun `incremental map does not read chats moments nearby or feed`() {
        val inc = moduleTaskMaterials(WxModuleTaskKinds.MAP_INC)
        assertEquals(
            setOf(WxModuleMaterials.CHARACTER, WxModuleMaterials.WORLD_BOOK, WxModuleMaterials.STORY, WxModuleMaterials.CONTACTS),
            inc,
        )
    }

    @Test fun `mood refresh reads feed and me but not chats`() {
        val mood = moduleTaskMaterials(WxModuleTaskKinds.MOOD_REFRESH)
        assertTrue(WxModuleMaterials.FEED in mood)
        assertTrue(WxModuleMaterials.ME in mood)
        assertFalse(WxModuleMaterials.CHATS in mood)
        assertFalse(WxModuleMaterials.CONTACTS in mood)
    }

    @Test fun `book scan carries no materials`() {
        assertTrue(moduleTaskMaterials(WxModuleTaskKinds.BOOK_SCAN).isEmpty())
    }

    @Test fun `context toText skips empty sections and uses the section headers`() {
        val ctx = WxModuleContext(character = "角色卡正文", contacts = "- 林夏，身份：店员")
        val text = ctx.toText(WxModuleMaterials.ALL)
        assertTrue(text.contains("【世界观（角色卡）】"))
        assertTrue(text.contains("角色卡正文"))
        assertTrue(text.contains("【微信联系人】"))
        assertTrue(text.contains("- 林夏，身份：店员"))
        // 空 section 不出标题。
        assertFalse(text.contains("【世界书设定】"))
        assertFalse(text.contains("【微信聊天记录】"))
    }

    @Test fun `module task tail keeps the design wording verbatim`() {
        val tail = WX_MODULE_TASK_TAIL
        assertTrue(tail.startsWith("【本轮任务声明】这一轮是系统后台任务，不是角色扮演对话。"))
        assertTrue(tail.contains("忽略前面预设里关于输出格式"))
        assertTrue(tail.contains("只按【任务】输出一个 JSON 对象"))
    }
}
