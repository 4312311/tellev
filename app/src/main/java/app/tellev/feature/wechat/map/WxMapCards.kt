package app.tellev.feature.wechat.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.R
import app.tellev.core.wechat.WxFogRegion
import app.tellev.core.wechat.WxPlace
import app.tellev.feature.wechat.Wx
import app.tellev.feature.wechat.WxAvatar
import app.tellev.feature.wechat.WxTextButton
import app.tellev.feature.wechat.wxMapColors

// ----------------------------------------------------------------------
// 底部卡片（设计纪要 §15.2）：自制浮层（WxActionSheet 只能放动作项，展示不了富内容）
// ----------------------------------------------------------------------

/** 底部卡片当前展示的对象：地点 / 雾团 / 个人卡。 */
internal sealed interface WxMapSelection {
    data class Place(val place: WxPlace) : WxMapSelection
    data class Fog(val region: WxFogRegion) : WxMapSelection
    data class Person(val person: WxMapPerson) : WxMapSelection
}

/** 地点类型 → 名称（type ∈ home|work|school|cafe|park|hospital|shop|road|other）。 */
internal fun wxMapTypeLabelRes(type: String): Int = when (type) {
    "home" -> R.string.wx_map_type_home
    "work" -> R.string.wx_map_type_work
    "school" -> R.string.wx_map_type_school
    "cafe" -> R.string.wx_map_type_cafe
    "park" -> R.string.wx_map_type_park
    "hospital" -> R.string.wx_map_type_hospital
    "shop" -> R.string.wx_map_type_shop
    "road" -> R.string.wx_map_type_road
    else -> R.string.wx_map_type_other
}

/**
 * 点图钉 / 雾团 / 头像弹出的底部卡片：scrim 吃掉点击关卡片，卡片圆角浮在底部、
 * 内容超出滚动。地点卡有「去这里·偶遇」与「改名」，雾团卡没有偶遇（§13）。
 */
@Composable
internal fun WxMapBottomCard(
    selection: WxMapSelection,
    peopleHere: List<WxMapPerson>,
    onDismiss: () -> Unit,
    onPersonTap: (WxMapPerson) -> Unit,
    onEncounter: (WxPlace) -> Unit,
    onRenamePlace: (WxPlace) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mc = wxMapColors()
    Box(modifier.fillMaxSize()) {
        // scrim：点空白关卡片。
        Box(
            Modifier
                .fillMaxSize()
                .background(Wx.fg0.copy(alpha = 0.24f))
                .clickable(onClick = onDismiss),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(Wx.bg2)
                // 吃掉卡片自身的点击，不让它漏到下面的 scrim 上把卡片关掉。
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .background(Wx.line, RoundedCornerShape(2.dp)),
                )
            }
            when (selection) {
                is WxMapSelection.Place -> PlaceCard(selection.place, peopleHere, onPersonTap, onEncounter, onRenamePlace)
                is WxMapSelection.Fog -> FogCard(selection.region, peopleHere, onPersonTap)
                is WxMapSelection.Person -> PersonCard(selection.person)
            }
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(mc.blockLine),
            )
            WxTextButton(text = stringResource(R.string.wx_close), onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** 卡片标题行：名字 + 类型小签。 */
@Composable
private fun CardTitle(name: String, tag: String?, trailing: (@Composable () -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Wx.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (tag != null) {
                Text(tag, fontSize = 12.sp, color = Wx.fg1, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}

/** 富文本动作行按钮：tonal 圆角小按钮。 */
@Composable
private fun CardAction(text: String, enabled: Boolean = true, onClick: () -> Unit = {}, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(36.dp)
            .background(if (enabled) Wx.brand.copy(alpha = 0.12f) else Wx.bg1, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 14.sp, color = if (enabled) Wx.brand else Wx.fg2, maxLines = 1)
    }
}

/** 本地地点卡：名 / 类型 / 描述 / 谁在这里；看档案与发消息本期占位禁用。 */
@Composable
private fun PlaceCard(
    place: WxPlace,
    people: List<WxMapPerson>,
    onPersonTap: (WxMapPerson) -> Unit,
    onEncounter: (WxPlace) -> Unit,
    onRenamePlace: (WxPlace) -> Unit,
) {
    val mc = wxMapColors()
    Column(Modifier.fillMaxWidth()) {
        CardTitle(
            name = place.displayName,
            tag = stringResource(wxMapTypeLabelRes(place.type)),
            trailing = {
                WxTextButton(
                    text = stringResource(R.string.wx_map_rename),
                    onClick = { onRenamePlace(place) },
                    modifier = Modifier.height(36.dp),
                )
            },
        )
        if (place.description.isNotBlank()) {
            Text(
                place.description,
                fontSize = 14.sp,
                lineHeight = 22.sp,
                color = Wx.fg1,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        WxMapPeopleList(people, onPersonTap, modifier = Modifier.padding(top = 8.dp))
        if (people.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                CardAction(text = stringResource(R.string.wx_map_view_profile), enabled = false)
                CardAction(text = stringResource(R.string.wx_map_send_message), enabled = false)
                CardAction(
                    text = stringResource(R.string.wx_map_encounter),
                    enabled = true,
                    onClick = { onEncounter(place) },
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(mc.blockLine))
    }
}

/** 远方雾团卡：区域描述 + 谁在这里；只有占位动作，没有「去这里·偶遇」（§13）。 */
@Composable
private fun FogCard(region: WxFogRegion, people: List<WxMapPerson>, onPersonTap: (WxMapPerson) -> Unit) {
    val mc = wxMapColors()
    Column(Modifier.fillMaxWidth()) {
        CardTitle(
            name = region.name,
            tag = stringResource(R.string.wx_map_far_tag),
        )
        if (region.description.isNotBlank()) {
            Text(
                region.description,
                fontSize = 14.sp,
                lineHeight = 22.sp,
                color = Wx.fg1,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        WxMapPeopleList(people, onPersonTap, modifier = Modifier.padding(top = 8.dp))
        if (people.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                CardAction(text = stringResource(R.string.wx_map_view_profile), enabled = false)
                CardAction(text = stringResource(R.string.wx_map_send_message), enabled = false)
                CardAction(text = stringResource(R.string.wx_map_call), enabled = false)
            }
        }
        Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(mc.blockLine))
    }
}

/** 个人卡：头像 / 名 / 心情 / 近况 / 一句话档案 / 最近小动态。 */
@Composable
private fun PersonCard(person: WxMapPerson) {
    val mc = wxMapColors()
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            WxAvatar(file = person.avatarFile, name = person.name, size = 44.dp)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(person.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Wx.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (person.mood != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .background(wxMapMoodColor(person.mood, mc), RoundedCornerShape(4.dp)),
                        )
                        Text(person.mood, fontSize = 12.sp, color = Wx.fg1, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
            if (!person.friend) {
                CardAction(text = stringResource(R.string.wx_map_greet), enabled = false)
            }
        }
        Text(
            person.statusText.ifBlank { stringResource(R.string.wx_map_status_none) },
            fontSize = 14.sp,
            lineHeight = 22.sp,
            color = Wx.fg1,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        if (person.profile.isNotBlank()) {
            Text(
                person.profile,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = Wx.fg2,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        person.recentNotes.take(3).forEach { note ->
            Text(
                note,
                fontSize = 12.sp,
                color = Wx.fg2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(mc.blockLine))
    }
}

/** 「谁在这里」列表：头像 + 名 + 心情 + 近况；点行进个人卡。 */
@Composable
private fun WxMapPeopleList(people: List<WxMapPerson>, onPersonTap: (WxMapPerson) -> Unit, modifier: Modifier = Modifier) {
    val mc = wxMapColors()
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.wx_map_who_here),
            fontSize = 12.sp,
            color = Wx.fg2,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (people.isEmpty()) {
            Text(
                stringResource(R.string.wx_map_no_one),
                fontSize = 14.sp,
                color = Wx.fg2,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        } else {
            Column(
                Modifier
                    .heightIn(max = 200.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                people.forEachIndexed { i, person ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPersonTap(person) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        WxAvatar(file = person.avatarFile, name = person.name, size = 36.dp, corner = 18.dp)
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            Text(person.name, fontSize = 15.sp, color = Wx.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val moodText = person.statusText.ifBlank { person.profile }
                            if (moodText.isNotBlank()) {
                                Text(moodText, fontSize = 12.sp, color = Wx.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (person.mood != null) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .background(wxMapMoodColor(person.mood, mc), RoundedCornerShape(4.dp)),
                            )
                        }
                    }
                    if (i < people.lastIndex) {
                        Box(
                            Modifier
                                .padding(start = 62.dp)
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(Wx.line),
                        )
                    }
                }
            }
        }
    }
}
