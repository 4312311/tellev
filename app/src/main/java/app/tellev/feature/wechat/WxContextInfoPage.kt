package app.tellev.feature.wechat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.tellev.R
import app.tellev.core.wechat.WX_CHAT_GROUP
import app.tellev.core.wechat.WX_STORY_FILTER_ALL
import app.tellev.core.wechat.WX_STORY_FILTER_INSIDE
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WechatPromptKit
import app.tellev.core.wechat.WechatSessionSettings
import app.tellev.core.wechat.WechatSettings
import app.tellev.core.wechat.WxChat

/**
 * 只读的「上下文说明」一节：标题 + 一段说明。说明里写清楚材料是什么、当前带多少、
 * 去哪里改；没有开关，也不发请求。2026-12-26 参照剧情分支的上下文面板口径，
 * 给聊天 / 视频通话 / 朋友圈几个没有独立上下文配置页的入口补一张「这轮到底带了什么」。
 */
internal class WxContextInfoSection(
    val title: String,
    val desc: String,
)

/**
 * 全屏的只读上下文说明页。用 Dialog 而不是推入层：聊天窗口 / 通话页 / 朋友圈三处的
 * 根布局各不相同，Dialog 不依赖父级 Box，三处接入一致；返回键走 onDismissRequest。
 */
@Composable
internal fun WxContextInfoDialog(
    title: String,
    sections: List<WxContextInfoSection>,
    onDismiss: () -> Unit,
    subtitle: String? = null,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(Modifier.fillMaxSize().background(Wx.bg0).navigationBarsPadding()) {
            WxTopBar(title = title, subtitle = subtitle, onBack = onDismiss)
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "hint") {
                    Text(
                        stringResource(R.string.wx_ctxinfo_hint),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = Wx.fg1,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                items(sections) { section ->
                    WxSectionTitle(section.title)
                    WxCellsGroup {
                        Text(
                            section.desc,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = Wx.fg0,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 时间窗的展示文案（与注入量页同款）：不限 / 纯小时 / 纯天 / 天 + 小时。 */
@Composable
internal fun wxTimeWindowLabel(days: Int, hours: Int): String {
    val ctx = LocalContext.current
    return when {
        days < 0 -> ctx.getString(R.string.wx_inject_time_unlimited)
        days == 0 -> ctx.getString(R.string.wx_inject_time_hours, hours)
        hours == 0 -> ctx.getString(R.string.wx_inject_time_days, days)
        else -> ctx.getString(R.string.wx_inject_time_days_hours, days, hours)
    }
}

/** 剧情过滤模式的展示文案。 */
@Composable
internal fun wxStoryFilterLabel(filter: String): String = when (filter) {
    WX_STORY_FILTER_INSIDE -> stringResource(R.string.wx_story_filter_inside)
    WX_STORY_FILTER_ALL -> stringResource(R.string.wx_story_filter_all)
    else -> stringResource(R.string.wx_story_filter_outside)
}

/**
 * 聊天 / 视频通话 / 朋友圈共用的材料节：最近正文、世界书、人物档案、我的身份、
 * 提示词与破限、位置声明。每一节都写明当前值和调整入口；固定项直接说明关不掉。
 * [includeProfile] / [includeMe] / [includePrompts] 给朋友圈关掉不适用或另有专节的项。
 */
@Composable
internal fun wxCommonContextInfoSections(
    data: WechatData,
    settings: WechatSettings,
    includeProfile: Boolean = true,
    includeMe: Boolean = true,
    includePrompts: Boolean = true,
    includeLocation: Boolean = true,
): List<WxContextInfoSection> {
    val session = data.sessionSettings ?: WechatSessionSettings()
    val sections = mutableListOf<WxContextInfoSection>()
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_story_title),
        stringResource(
            R.string.wx_ctxinfo_story_desc,
            stringResource(if (settings.includeStoryContext) R.string.wx_ctxinfo_on else R.string.wx_ctxinfo_off),
            session.storyContextFloors,
            wxStoryFilterLabel(session.storyContextFilter),
        ),
    )
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_worldbook_title),
        stringResource(
            R.string.wx_ctxinfo_worldbook_desc,
            session.worldBookIds.size,
            stringResource(
                if (session.worldBookAlwaysInject) R.string.wx_ctxinfo_wb_all else R.string.wx_ctxinfo_wb_keyed,
            ),
            settings.worldBookCharLimit,
            stringResource(
                if (settings.worldBookStripScripts) R.string.wx_ctxinfo_wb_strip else R.string.wx_ctxinfo_wb_keep,
            ),
        ),
    )
    if (includeProfile) {
        sections += WxContextInfoSection(
            stringResource(R.string.wx_ctxinfo_profile_title),
            stringResource(R.string.wx_ctxinfo_profile_desc),
        )
    }
    if (includeMe) {
        sections += WxContextInfoSection(
            stringResource(R.string.wx_ctxinfo_me_title),
            stringResource(R.string.wx_ctxinfo_me_desc),
        )
    }
    if (includePrompts) {
        sections += WxContextInfoSection(
            stringResource(R.string.wx_ctxinfo_prompts_title),
            stringResource(R.string.wx_ctxinfo_prompts_desc),
        )
        sections += WxContextInfoSection(
            stringResource(R.string.wx_ctxinfo_jailbreak_title),
            stringResource(
                R.string.wx_ctxinfo_jailbreak_desc,
                stringResource(
                    if (settings.presetMode) R.string.wx_ctxinfo_jailbreak_on else R.string.wx_ctxinfo_jailbreak_off,
                    settings.presetModePresetName.ifBlank { "—" },
                ),
            ),
        )
    }
    if (includeLocation) {
        sections += WxContextInfoSection(
            stringResource(R.string.wx_ctxinfo_location_title),
            stringResource(R.string.wx_ctxinfo_location_desc),
        )
    }
    return sections
}

/**
 * 聊天窗口的上下文说明：窗口历史与条数、群背景、人物档案、正文 / 世界书 / 身份 / 提示词 /
 * 位置。附近聊天（临时会话）没有联系人也没有群背景，改用陌生人框架一节。
 */
@Composable
internal fun wxChatContextInfoSections(
    data: WechatData,
    settings: WechatSettings,
    chat: WxChat,
): List<WxContextInfoSection> {
    val isGroup = chat.type == WX_CHAT_GROUP
    val isNearby = chat.nearbyPersonId.isNotBlank()
    val limit = if (isGroup) settings.groupHistoryMessageLimit else settings.historyMessageLimit
    val media = if (settings.mediaPromptFullEnabled) {
        stringResource(R.string.wx_ctxinfo_media_full, settings.mediaPromptFullCount)
    } else {
        stringResource(R.string.wx_ctxinfo_media_all)
    }
    val sections = mutableListOf<WxContextInfoSection>()
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_chat_history_title),
        stringResource(R.string.wx_ctxinfo_chat_history_desc, limit, media),
    )
    when {
        isGroup -> sections += WxContextInfoSection(
            stringResource(R.string.wx_ctxinfo_member_title),
            stringResource(
                R.string.wx_ctxinfo_member_desc,
                stringResource(
                    R.string.wx_ctxinfo_member_summary,
                    settings.groupMemberPrivateLimit,
                    wxTimeWindowLabel(settings.groupMemberPrivateDays, settings.groupMemberPrivateHours),
                ),
            ),
        )
        isNearby -> sections += WxContextInfoSection(
            stringResource(R.string.wx_ctxinfo_nearby_title),
            stringResource(R.string.wx_ctxinfo_nearby_desc),
        )
        else -> sections += WxContextInfoSection(
            stringResource(R.string.wx_ctxinfo_peer_title),
            stringResource(
                R.string.wx_ctxinfo_peer_desc,
                stringResource(
                    R.string.wx_ctxinfo_peer_summary,
                    settings.peerGroupHistoryLimit,
                    settings.peerGroupHistoryMaxChats,
                    wxTimeWindowLabel(settings.peerGroupHistoryDays, settings.peerGroupHistoryHours),
                    settings.peerGroupHistoryCharBudget,
                ),
            ),
        )
    }
    sections += wxCommonContextInfoSections(data, settings)
    if (isGroup) {
        sections += WxContextInfoSection(
            stringResource(R.string.wx_ctxinfo_activity_title),
            stringResource(R.string.wx_ctxinfo_activity_desc),
        )
    }
    return sections
}

/** 视频通话的上下文说明：共用聊天材料，另加通话触发语境与画面 / 透视两条固定项。 */
@Composable
internal fun wxCallContextInfoSections(
    data: WechatData,
    settings: WechatSettings,
): List<WxContextInfoSection> {
    val sections = mutableListOf<WxContextInfoSection>()
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_call_history_title),
        stringResource(R.string.wx_ctxinfo_call_history_desc, settings.historyMessageLimit),
    )
    sections += wxCommonContextInfoSections(data, settings)
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_call_context_title),
        stringResource(R.string.wx_ctxinfo_call_context_desc),
    )
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_call_frames_title),
        stringResource(R.string.wx_ctxinfo_call_frames_desc),
    )
    return sections
}

/** 朋友圈的上下文说明：现状 / 聊天窗口 / 联系人档案 / 正文 / 世界书 / 背景 / 提示词 / 待互动。 */
@Composable
internal fun wxMomentsContextInfoSections(
    data: WechatData,
    settings: WechatSettings,
): List<WxContextInfoSection> {
    val sections = mutableListOf<WxContextInfoSection>()
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_moments_feed_title),
        stringResource(R.string.wx_ctxinfo_moments_feed_desc, WechatPromptKit.MOMENTS_FEED_LIMIT),
    )
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_moments_chat_title),
        stringResource(
            R.string.wx_ctxinfo_moments_chat_desc,
            wxTimeWindowLabel(settings.momentsHistoryDays, settings.momentsHistoryHours),
            settings.momentsHistoryMaxPerChat,
        ),
    )
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_moments_contacts_title),
        stringResource(R.string.wx_ctxinfo_moments_contacts_desc),
    )
    sections += wxCommonContextInfoSections(
        data,
        settings,
        includeProfile = false,
        includePrompts = false,
        includeLocation = false,
    )
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_moments_background_title),
        stringResource(R.string.wx_ctxinfo_moments_background_desc),
    )
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_moments_prompts_title),
        stringResource(R.string.wx_ctxinfo_moments_prompts_desc),
    )
    sections += WxContextInfoSection(
        stringResource(R.string.wx_ctxinfo_moments_pending_title),
        stringResource(R.string.wx_ctxinfo_moments_pending_desc),
    )
    return sections
}