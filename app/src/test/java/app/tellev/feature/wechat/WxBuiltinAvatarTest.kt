package app.tellev.feature.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「我」内置默认头像的存储解析：`builtin:<id>` 与旧版 `builtin:<序号>` 的兼容映射。
 * 列表换版后旧数据不能错位，也不该因未知 id 崩溃（WxMeAvatar 会落到兜底分支）。
 */
class WxBuiltinAvatarTest {

    @Test
    fun `groups cover 32 avatars with unique ids`() {
        val all = WX_AVATAR_GROUPS.flatMap { it.avatars }
        assertEquals(32, all.size)
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(3, WX_AVATAR_GROUPS.size)
    }

    @Test
    fun `resolves new id format`() {
        assertEquals(
            app.tellev.R.drawable.wx_avatar_cute_fox,
            wxBuiltinAvatarRes("builtin:fox"),
        )
        assertEquals("fox", wxBuiltinAvatarId("builtin:fox"))
    }

    @Test
    fun `legacy numeric index maps to matching mono id`() {
        // 旧版 builtin:<i> 的第 i 张矢量图 → 新 mono_0i，逐位对齐不换版错位。
        for (i in 1..8) {
            assertEquals("mono_%02d".format(i), wxBuiltinAvatarId("builtin:$i"))
            assertNotNull(wxBuiltinAvatarRes("builtin:$i"))
        }
    }

    @Test
    fun `non builtin or unknown id returns null`() {
        assertNull(wxBuiltinAvatarId("user/avatars/av-me-1.png"))
        assertNull(wxBuiltinAvatarId(""))
        assertNull(wxBuiltinAvatarId("builtin:"))
        assertNull(wxBuiltinAvatarId("builtin:nope"))
        assertNull(wxBuiltinAvatarRes("builtin:9"))
    }

    @Test
    fun `every drawable reference is a valid resource int`() {
        WX_AVATAR_GROUPS.flatMap { it.avatars }.forEach { assertTrue(it.res != 0) }
    }
}
