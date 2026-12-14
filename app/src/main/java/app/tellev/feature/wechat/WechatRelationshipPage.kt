package app.tellev.feature.wechat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.R
import app.tellev.core.wechat.WX_CHAT_SINGLE
import app.tellev.core.wechat.WX_MS_CHAT
import app.tellev.core.wechat.WX_MS_CONFESS
import app.tellev.core.wechat.WX_MS_DATE
import app.tellev.core.wechat.WX_MS_FIGHT
import app.tellev.core.wechat.WX_MS_GIFT
import app.tellev.core.wechat.WX_MS_KISS
import app.tellev.core.wechat.WX_MS_MEET
import app.tellev.core.wechat.WX_MS_NIGHT
import app.tellev.core.wechat.WX_MS_OTHER
import app.tellev.core.wechat.WX_MS_PROMISE
import app.tellev.core.wechat.WX_REL_SOURCE_STORY
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WxContact
import app.tellev.core.wechat.WxRelationship
import app.tellev.core.wechat.WxRelationshipMilestone
import app.tellev.core.wechat.WechatRelationshipOps
import app.tellev.core.wechat.body
import app.tellev.core.wechat.complete
import app.tellev.core.wechat.heart
import app.tellev.core.wechat.overall
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 攻略进度页（单联系人）与攻略总览页。数据来自 `WechatData.relationships`，只给用户看；
 * 手动触发分析（[WechatViewModel.analyzeRelationship]），结果过时（消息数 / 正文楼层数
 * 变了）时顶部出提示条。两个页面都由 [WechatScreen] 的屏幕级 WxSlideOver 承载，
 * 不放进 tab pager。
 */

@Composable
internal fun WechatCrushPage(
    viewModel: WechatViewModel,
    data: WechatData,
    contact: WxContact,
    onBack: () -> Unit,
) {
    val analyzing by viewModel.analyzingContactId.collectAsState()
    val floorCount by viewModel.storyFloorCount.collectAsState()
    val isAnalyzing = analyzing == contact.id
    val rel = data.relationships[contact.id]
    val chat = data.chats.firstOrNull { it.type == WX_CHAT_SINGLE && it.contactId == contact.id }
    val chatEmpty = chat?.messages.isNullOrEmpty()
    val stale = rel != null && WechatRelationshipOps.isStale(rel, chat?.messages?.size ?: 0, floorCount)

    var menuOpen by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Wx.bg0)) {
        WxTopBar(
            title = stringResource(R.string.wx_rel_title),
            subtitle = contact.displayName(),
            onBack = onBack,
            actions = {
                if (rel != null && !isAnalyzing) {
                    IconButton(onClick = { menuOpen = true }) {
                        WxIcon(WxIcMore, tint = Wx.fg0)
                    }
                }
            },
        )
        when {
            rel == null && isAnalyzing -> EmptyState(
                data = data,
                contact = contact,
                hint = stringResource(R.string.wx_rel_empty_hint),
                busy = true,
            )
            rel == null -> EmptyState(
                data = data,
                contact = contact,
                hint = stringResource(if (chatEmpty) R.string.wx_rel_no_material else R.string.wx_rel_empty_hint),
                busy = false,
                startEnabled = !chatEmpty,
                onStart = { viewModel.analyzeRelationship(contact.id) },
            )
            else -> AnalysisBody(
                contact = contact,
                rel = rel,
                stale = stale,
                analyzing = isAnalyzing,
                onReanalyze = { viewModel.analyzeRelationship(contact.id) },
            )
        }
    }

    if (menuOpen) {
        WxActionSheet(
            onDismiss = { menuOpen = false },
            items = listOf(
                WxActionSheetItem(stringResource(R.string.wx_rel_reanalyze)),
                WxActionSheetItem(stringResource(R.string.wx_rel_menu_clear)),
            ),
            cancelText = stringResource(R.string.wx_cancel),
            onSelectItem = { index ->
                menuOpen = false
                when (index) {
                    0 -> viewModel.analyzeRelationship(contact.id)
                    1 -> confirmClear = true
                }
            },
        )
    }
    if (confirmClear) {
        WxDialog(
            onDismiss = { confirmClear = false },
            text = stringResource(R.string.wx_rel_clear_confirm, contact.displayName().ifBlank { contact.nickname }),
            confirmText = stringResource(R.string.wx_delete),
            destructive = true,
            onConfirm = {
                confirmClear = false
                viewModel.clearRelationship(contact.id)
            },
            dismissText = stringResource(R.string.wx_cancel),
        )
    }
}

/** 未分析的空态：说明文案 + 开始分析（没有可分析的材料时不给按钮）。 */
@Composable
private fun EmptyState(
    data: WechatData,
    contact: WxContact,
    hint: String,
    busy: Boolean,
    startEnabled: Boolean = false,
    onStart: () -> Unit = {},
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        WxContactAvatar(data, contact.id, 72.dp)
        Spacer(Modifier.height(12.dp))
        Text(
            contact.displayName().ifBlank { contact.nickname },
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = Wx.fg0,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text(hint, fontSize = 14.sp, lineHeight = 21.sp, color = Wx.fg1, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = Wx.heart, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.wx_rel_analyzing), fontSize = 13.sp, color = Wx.fg1)
            }
        } else if (startEnabled) {
            WxPrimaryButton(
                text = stringResource(R.string.wx_rel_start),
                onClick = onStart,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
        Spacer(Modifier.height(64.dp))
    }
}

/** 有结果的整体：概览卡（环 + 身心 + 现状）、分项、纪念日、建议、页脚。 */
@Composable
private fun AnalysisBody(
    contact: WxContact,
    rel: WxRelationship,
    stale: Boolean,
    analyzing: Boolean,
    onReanalyze: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .alpha(if (analyzing) 0.5f else 1f),
    ) {
        if (analyzing) {
            WxNoticeBar(text = stringResource(R.string.wx_rel_reanalyzing), busy = true)
        } else if (stale) {
            WxNoticeBar(
                text = stringResource(R.string.wx_rel_stale),
                actionText = stringResource(R.string.wx_rel_reanalyze),
                onAction = onReanalyze,
            )
        }
        HeroCard(rel)
        WxSectionTitle(stringResource(R.string.wx_rel_dims))
        WxCellsGroup {
            DimensionRow(stringResource(R.string.wx_rel_dim_trust), rel.trust, rel.trustNote)
            DimensionRow(stringResource(R.string.wx_rel_dim_affection), rel.affection, rel.affectionNote)
            DimensionRow(stringResource(R.string.wx_rel_dim_intimacy), rel.intimacy, rel.intimacyNote)
            DimensionRow(stringResource(R.string.wx_rel_dim_devotion), rel.devotion, rel.devotionNote, showDivider = false)
        }
        WxSectionTitle(stringResource(R.string.wx_rel_milestones))
        WxCellsGroup {
            if (rel.milestones.isEmpty()) {
                Text(
                    stringResource(R.string.wx_rel_milestones_empty),
                    fontSize = 14.sp,
                    color = Wx.fg1,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                )
            } else {
                rel.milestones.forEachIndexed { index, milestone ->
                    MilestoneRow(milestone, showLine = index != rel.milestones.lastIndex)
                }
            }
        }
        WxSectionTitle(stringResource(R.string.wx_rel_hints))
        WxCellsGroup {
            if (rel.hints.isEmpty()) {
                Text(
                    stringResource(R.string.wx_rel_hints_empty),
                    fontSize = 14.sp,
                    color = Wx.fg1,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                )
            } else {
                rel.hints.forEachIndexed { index, hint ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(20.dp)
                                .background(Wx.heart.copy(alpha = 0.12f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${index + 1}", fontSize = 11.sp, color = Wx.heart, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(hint, fontSize = 14.sp, lineHeight = 20.sp, color = Wx.fg1, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        FooterBasis(rel, analyzing, onReanalyze)
    }
}

/** 顶部概览卡：进度环 + 身 / 心小条 + 一句话现状。 */
@Composable
private fun HeroCard(rel: WxRelationship) {
    var summaryExpanded by remember(rel.summary) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(WxDim.DIALOG_CORNER.dp))
                .background(Wx.bg2)
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WxProgressRing(rel.overall, rel.complete)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.wx_rel_progress), fontSize = 13.sp, color = Wx.fg1)
                    Spacer(Modifier.height(6.dp))
                    GaugeRow(stringResource(R.string.wx_rel_body), rel.body)
                    Spacer(Modifier.height(6.dp))
                    GaugeRow(stringResource(R.string.wx_rel_heart), rel.heart)
                }
            }
            if (rel.summary.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "「${rel.summary}」",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = Wx.fg1,
                    maxLines = if (summaryExpanded) 20 else 3,
                    modifier = Modifier.clickable { summaryExpanded = !summaryExpanded },
                )
            }
        }
    }
}

/** 进度环：heart 色圆环 + 中央百分比；已攻略加实底徽标。 */
@Composable
private fun WxProgressRing(percent: Int, complete: Boolean) {
    // Wx.* 的取色是 @Composable getter，先在组合期读出再进画布 lambda。
    val track = Wx.line
    val fill = Wx.heart
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(96.dp)) {
            val stroke = 10.dp.toPx()
            val inset = stroke / 2
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
            drawArc(
                track, -90f, 360f, false,
                style = Stroke(stroke, cap = StrokeCap.Round),
                topLeft = topLeft, size = arcSize,
            )
            drawArc(
                fill, -90f, 360f * percent.coerceIn(0, 100) / 100f, false,
                style = Stroke(stroke, cap = StrokeCap.Round),
                topLeft = topLeft, size = arcSize,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${percent.coerceIn(0, 100)}%", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Wx.fg0)
            if (complete) {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.wx_rel_complete_badge),
                    fontSize = 10.sp,
                    color = Color.White,
                    modifier = Modifier
                        .background(Wx.heart, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** 身 / 心的一行小条：标签 + 迷你进度条 + 分值。 */
@Composable
private fun GaugeRow(label: String, score: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = Wx.fg1)
        Spacer(Modifier.width(8.dp))
        WxRelBar(score, barWidth = 72.dp)
        Spacer(Modifier.width(8.dp))
        Text("$score", fontSize = 13.sp, color = Wx.fg0, fontWeight = FontWeight.SemiBold)
    }
}

/** 进度条：line 色轨道 + heart 色填充，圆角胶囊；barWidth 空 = 撑满整行。 */
@Composable
private fun WxRelBar(score: Int, barWidth: Dp? = null, barHeight: Dp = 6.dp, color: Color = Wx.heart) {
    val track: Modifier = if (barWidth != null) Modifier.width(barWidth) else Modifier.fillMaxWidth()
    Box(
        track
            .height(barHeight)
            .clip(RoundedCornerShape(barHeight / 2))
            .background(Wx.line),
    ) {
        Box(
            Modifier
                .fillMaxWidth(score.coerceIn(0, 100) / 100f)
                .height(barHeight)
                .clip(RoundedCornerShape(barHeight / 2))
                .background(color),
        )
    }
}

/** 分项行：标签 + 分值 + 进度条 + 一句依据。 */
@Composable
private fun DimensionRow(label: String, score: Int, note: String, showDivider: Boolean = true) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 15.sp, color = Wx.fg0, modifier = Modifier.weight(1f))
            Text("$score", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Wx.fg0)
        }
        Spacer(Modifier.height(6.dp))
        WxRelBar(score, barHeight = 8.dp)
        if (note.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(note, fontSize = 12.sp, lineHeight = 17.sp, color = Wx.fg2, maxLines = 2)
        }
    }
    if (showDivider) {
        Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(1.dp).background(Wx.line))
    }
}

/** 纪念日时间线的一行：图标圆点 + 竖线，右侧时间 / 标题 / 经过 / 原话与来源。 */
@Composable
private fun MilestoneRow(milestone: WxRelationshipMilestone, showLine: Boolean) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(24.dp)) {
            Box(
                Modifier
                    .size(24.dp)
                    .background(Wx.heart.copy(alpha = 0.12f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                WxIcon(milestoneIcon(milestone.kind), tint = Wx.heart, modifier = Modifier.size(13.dp))
            }
            if (showLine) {
                Box(Modifier.width(1.dp).fillMaxSize().background(Wx.line))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (milestone.timeMillis > 0L) {
                Text(
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(milestone.timeMillis)),
                    fontSize = 12.sp,
                    color = Wx.fg2,
                )
            } else {
                Text(stringResource(R.string.wx_rel_ms_no_time), fontSize = 12.sp, color = Wx.fg2)
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(milestoneKindLabel(milestone.kind)), fontSize = 12.sp, color = Wx.fg2)
                if (milestone.title.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(milestone.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Wx.fg0)
                }
            }
            if (milestone.detail.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(milestone.detail, fontSize = 13.sp, lineHeight = 19.sp, color = Wx.fg1)
            }
            if (milestone.quote.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "「${milestone.quote}」",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = Wx.fg1,
                        maxLines = 2,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Wx.bg1)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    if (milestone.source.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                if (milestone.source == WX_REL_SOURCE_STORY) R.string.wx_rel_source_story else R.string.wx_rel_source_wechat,
                            ),
                            fontSize = 11.sp,
                            color = Wx.fg3,
                        )
                    }
                }
            }
        }
    }
}

/** 页脚：材料依据 + 重新分析按钮。 */
@Composable
private fun FooterBasis(rel: WxRelationship, analyzing: Boolean, onReanalyze: () -> Unit) {
    val timeText = if (rel.analyzedAtMillis > 0L) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(rel.analyzedAtMillis))
    } else {
        "--"
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp)) {
        Text(
            if (rel.storyMentionCount > 0) {
                stringResource(R.string.wx_rel_basis, timeText, rel.messageCount, rel.storyMentionCount)
            } else {
                stringResource(R.string.wx_rel_basis_no_story, timeText, rel.messageCount)
            },
            fontSize = 12.sp,
            color = Wx.fg2,
        )
        Spacer(Modifier.height(12.dp))
        WxPrimaryButton(
            text = stringResource(R.string.wx_rel_reanalyze),
            enabled = !analyzing,
            tonal = true,
            onClick = onReanalyze,
        )
        Spacer(Modifier.height(24.dp))
    }
}

// ----------------------------------------------------------------------
// 攻略总览
// ----------------------------------------------------------------------

/** 总览：所有联系人按攻略进度排一列（已分析的按进度降序，未分析的排最后）。 */
@Composable
internal fun WechatCrushOverviewPage(
    viewModel: WechatViewModel,
    data: WechatData,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val floorCount by viewModel.storyFloorCount.collectAsState()
    val contacts = data.contacts
    val analyzed = contacts.mapNotNull { c -> data.relationships[c.id]?.let { c to it } }
    val done = analyzed.count { it.second.complete }
    val unanalyzed = contacts.size - analyzed.size

    Column(Modifier.fillMaxSize().background(Wx.bg0)) {
        WxTopBar(
            title = stringResource(R.string.wx_rel_overview_title),
            subtitle = if (contacts.isEmpty()) {
                null
            } else {
                stringResource(R.string.wx_rel_overview_summary, done, contacts.size, unanalyzed)
            },
            onBack = onBack,
        )
        if (contacts.isEmpty()) {
            EmptyHint(stringResource(R.string.wx_empty_contacts))
        } else {
            val sorted = analyzed.sortedByDescending { it.second.overall }.map { it.first } +
                contacts.filter { c -> data.relationships[c.id] == null }
            LazyColumn(Modifier.fillMaxSize()) {
                item(key = "list") {
                    WxCellsGroup {
                        sorted.forEachIndexed { index, contact ->
                            val rel = data.relationships[contact.id]
                            val chat = data.chats.firstOrNull {
                                it.type == WX_CHAT_SINGLE && it.contactId == contact.id
                            }
                            val stale = rel != null &&
                                WechatRelationshipOps.isStale(rel, chat?.messages?.size ?: 0, floorCount)
                            WxCell(
                                title = contact.displayName(),
                                desc = when {
                                    rel != null && rel.stage.isNotBlank() -> rel.stage
                                    rel != null -> stringResource(R.string.wx_rel_progress)
                                    else -> stringResource(R.string.wx_rel_unanalyzed)
                                },
                                onClick = { onOpen(contact.id) },
                                leading = { WxContactAvatar(data, contact.id, 40.dp) },
                                trailing = {
                                    if (rel != null) {
                                        Column(horizontalAlignment = Alignment.End) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                WxIcon(WxIcLikeFilled, tint = Wx.heart, modifier = Modifier.size(12.dp))
                                                Spacer(Modifier.width(3.dp))
                                                Text(
                                                    "${rel.overall}%",
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (stale) Wx.orange else Wx.fg0,
                                                )
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            WxRelBar(rel.overall, barWidth = 56.dp)
                                        }
                                    } else {
                                        Text("—", fontSize = 15.sp, color = Wx.fg2)
                                    }
                                },
                                showDivider = index != sorted.lastIndex,
                                dividerInset = 16.dp + 40.dp + 12.dp,
                            )
                        }
                    }
                }
                item(key = "tail") { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

// ----------------------------------------------------------------------
// 小工具
// ----------------------------------------------------------------------

/** 里程碑 kind → 图标（只决定时间线上的圆点画什么）。 */
private fun milestoneIcon(kind: String): WxIconData = when (kind) {
    WX_MS_MEET -> WxIcLocation
    WX_MS_CHAT -> WxIcComment
    WX_MS_DATE -> WxIcTime
    WX_MS_GIFT -> WxIcTransfer
    WX_MS_KISS, WX_MS_NIGHT -> WxIcLikeFilled
    WX_MS_CONFESS -> WxIcInner
    WX_MS_FIGHT -> WxIcClose
    WX_MS_PROMISE -> WxIcLink
    else -> WxIcNote
}

/** 里程碑 kind → 词条（kind 的中文名）。 */
private fun milestoneKindLabel(kind: String): Int = when (kind) {
    WX_MS_MEET -> R.string.wx_rel_ms_meet
    WX_MS_CHAT -> R.string.wx_rel_ms_chat
    WX_MS_DATE -> R.string.wx_rel_ms_date
    WX_MS_GIFT -> R.string.wx_rel_ms_gift
    WX_MS_KISS -> R.string.wx_rel_ms_kiss
    WX_MS_NIGHT -> R.string.wx_rel_ms_night
    WX_MS_CONFESS -> R.string.wx_rel_ms_confess
    WX_MS_FIGHT -> R.string.wx_rel_ms_fight
    WX_MS_PROMISE -> R.string.wx_rel_ms_promise
    else -> R.string.wx_rel_ms_other
}
