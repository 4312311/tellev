package app.tellev.feature.wechat.nearby

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.LocalTellevGraph
import app.tellev.R
import app.tellev.core.wechat.WxNearbyPerson
import app.tellev.feature.wechat.Wx
import app.tellev.feature.wechat.WxAvatar
import app.tellev.feature.wechat.WxTextButton
import app.tellev.feature.wechat.wxMapColors
import java.io.File

/**
 * 附近的人的卡片与小组件（M4；设计纪要 §15.4）。
 * 档案卡只展示：头像 / 名字 / 当前地点 / 心情 chip / 近况 / 标记（聊过、好友）/ 打招呼按钮。
 * 心情色从 [wxMapColors] 取（与地图图钉的心情小色点同源）。
 */

/** [WxNearbyPerson.mood]（中文存档值）→ 心情小色点同源的色。 */
@Composable
internal fun nearbyMoodColor(mood: String): Color {
    val colors = wxMapColors()
    return when (mood) {
        "愉悦" -> colors.moodJoy
        "低落" -> colors.moodLow
        "烦躁" -> colors.moodAnnoy
        "戒备" -> colors.moodGuard
        else -> colors.moodCalm
    }
}

/** [WxNearbyPerson.mood]（中文存档值）→ 本地化的心情名（存档里的中文与界面语言解耦）。 */
@Composable
internal fun nearbyMoodLabel(mood: String): String = when (mood) {
    "愉悦" -> stringResource(R.string.wx_nearby_mood_joy)
    "平静" -> stringResource(R.string.wx_nearby_mood_calm)
    "低落" -> stringResource(R.string.wx_nearby_mood_low)
    "烦躁" -> stringResource(R.string.wx_nearby_mood_annoy)
    "戒备" -> stringResource(R.string.wx_nearby_mood_guard)
    else -> mood
}

/** 头像文件：档案里存的是数据目录相对路径（转正沿用，不重生成）。 */
@Composable
internal fun rememberNearbyAvatarFile(person: WxNearbyPerson): File? {
    val graph = LocalTellevGraph.current
    return remember(person.id, person.avatarPath) {
        person.avatarPath?.takeIf { it.isNotBlank() }?.let {
            File(graph.dataStore.layout.root.toFile(), it).takeIf { file -> file.isFile }
        }
    }
}

/** 一张附近的人的档案卡（长按弹菜单：改名 / 删除，回调在页面层接 WxActionSheet）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WxNearbyPersonCard(
    person: WxNearbyPerson,
    placeName: String,
    greetedMe: Boolean,
    onGreet: () -> Unit,
    onMenu: () -> Unit,
) {
    val mood = person.mood
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Wx.bg2)
            .combinedClickable(onClick = onGreet, onLongClick = onMenu)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            WxAvatar(file = rememberNearbyAvatarFile(person), name = person.name, size = 48.dp)
            if (mood != null && mood.mood.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .padding(2.dp)
                        .size(10.dp)
                        .background(nearbyMoodColor(mood.mood), CircleShape),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    person.name,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Wx.fg0,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (person.promotedContactId != null) {
                    NearbyTag(text = stringResource(R.string.wx_nearby_tag_friend), color = Wx.brand)
                } else if (person.interacted) {
                    NearbyTag(text = stringResource(R.string.wx_nearby_tag_chatted), color = Wx.fg1)
                }
                if (person.worldBookRef != null) {
                    NearbyTag(text = stringResource(R.string.wx_nearby_tag_worldbook), color = Wx.purple)
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                placeName.ifBlank { stringResource(R.string.wx_nearby_unknown_place) },
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = Wx.fg1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (mood != null && mood.mood.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                NearbyMoodChip(mood = mood.mood, reason = mood.reason)
            }
            if (person.statusText.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    person.statusText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = Wx.fg1,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        if (person.promotedContactId == null) {
            WxTextButton(
                text = stringResource(
                    if (greetedMe) R.string.wx_nearby_reply else R.string.wx_nearby_greet,
                ),
                onClick = onGreet,
            )
        }
    }
}

/** 「给你打过招呼」置顶区的小标头（§15.4）。 */
@Composable
internal fun WxNearbyGreetedHeader(count: Int) {
    Text(
        stringResource(R.string.wx_nearby_greeted_me_header, count),
        fontSize = 13.sp,
        color = Wx.orange,
        modifier = Modifier
            .fillMaxWidth()
            .background(Wx.bg0)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** 名字旁边的灰 / 彩色小标记（聊过、好友、世界书）。 */
@Composable
private fun NearbyTag(text: String, color: Color) {
    Spacer(Modifier.width(6.dp))
    Text(
        text,
        fontSize = 11.sp,
        color = color,
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/** 心情 chip：色点 + 本地化心情名 + 一句原因（§15.1 的心情小色点规格）。 */
@Composable
internal fun NearbyMoodChip(mood: String, reason: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Start) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(nearbyMoodColor(mood), CircleShape),
        )
        Spacer(Modifier.width(5.dp))
        val label = nearbyMoodLabel(mood)
        Text(
            if (reason.isBlank()) label else "$label · $reason",
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = Wx.fg1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 刷新段 key（`yyyyMMdd#段`）的段部分 → 本地化的时段名（凌晨 / 上午 / 下午 / 晚上）。 */
@Composable
internal fun nearbyPartLabel(segmentKey: String): String =
    when (app.tellev.core.wechat.WechatTimeFormat.nearbySegmentPart(segmentKey)) {
        "dawn" -> stringResource(R.string.wx_nearby_part_dawn)
        "morning" -> stringResource(R.string.wx_nearby_part_morning)
        "afternoon" -> stringResource(R.string.wx_nearby_part_afternoon)
        "evening" -> stringResource(R.string.wx_nearby_part_evening)
        else -> ""
    }
