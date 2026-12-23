package app.tellev.feature.wechat.nearby

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.LocalTellevGraph
import app.tellev.R
import app.tellev.core.media.MEDIA_TYPE_IMAGE
import app.tellev.core.media.MEDIA_TYPE_VIDEO
import app.tellev.core.media.MediaGenStatus
import app.tellev.core.media.MediaRecord
import app.tellev.core.wechat.WX_ME
import app.tellev.core.wechat.WX_MEDIA_DELETED
import app.tellev.core.wechat.WX_MEDIA_DONE
import app.tellev.core.wechat.WX_MEDIA_ERROR
import app.tellev.core.wechat.WX_MEDIA_GENERATING
import app.tellev.core.wechat.WX_MSG_VIDEO
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WxMomentImage
import app.tellev.core.wechat.WxMomentPost
import app.tellev.core.wechat.WxNearbyPerson
import app.tellev.feature.chat.MediaLightbox
import app.tellev.feature.wechat.WechatViewModel
import app.tellev.feature.wechat.MomentImageGrid
import app.tellev.feature.wechat.MomentPostCard
import app.tellev.feature.wechat.Wx
import app.tellev.feature.wechat.WxAvatar
import app.tellev.feature.wechat.WxDim
import app.tellev.feature.wechat.WxGenderBadge
import app.tellev.feature.wechat.WxTopBar
import java.io.File

/**
 * 「TA 的朋友圈」个人主页（V2 §7.3，陌生人版）：顶部头像 + 昵称 + 签名 / 关系，
 * 下面只列这个人的帖子（时间倒序）。可点赞、不可评论（评论输入条不显示）、无长按菜单——
 * 点赞写回 [WxNearbyPerson.moments] 的 likes（含 WX_MOMENT_ME），成为 TA 下次敲门的理由之一。
 * 联系人版本复用主朋友圈页的过滤模式（WechatMomentsPage(filterContactId)），不在这里。
 */
@Composable
internal fun WxPersonMomentsPage(
    viewModel: WechatViewModel,
    data: WechatData,
    person: WxNearbyPerson,
    onBack: () -> Unit,
) {
    var lightboxImage by remember { mutableStateOf<WxMomentImage?>(null) }
    val posts = person.moments.sortedByDescending { it.createdAtMillis }
    val subtitle = person.profile.signature.takeIf { it.isNotBlank() }
        ?: person.profile.identity.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.wx_nearby_tag_stranger)
    Column(Modifier.fillMaxSize().background(Wx.bg0)) {
        WxTopBar(title = stringResource(R.string.wx_person_moments_title), onBack = onBack)
        // 顶部头像 + 昵称 + 签名 / 关系。
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            WxAvatar(file = rememberNearbyAvatarFile(person), name = person.name, size = 48.dp, corner = 10.dp)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        person.name,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Wx.fg0,
                        maxLines = 1,
                    )
                    WxGenderBadge(person.gender, Modifier.padding(start = 6.dp))
                }
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = Wx.fg1,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Text(
                stringResource(R.string.wx_person_moments_count, posts.size),
                fontSize = 12.sp,
                color = Wx.fg2,
            )
        }
        if (posts.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.wx_moments_empty),
                    color = Wx.fg1,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.Top,
            ) {
                items(posts, key = { it.id }) { post ->
                    MomentPostCard(
                        post = post,
                        authorName = person.name,
                        avatar = {
                            WxAvatar(file = rememberNearbyAvatarFile(person), name = person.name, size = WxDim.AVATAR_MESSAGE.dp, corner = 8.dp)
                        },
                        busy = false,
                        // 陌生人朋友圈的赞名单里只有我（别人的赞 AI 不写），首字占位兜底。
                        nameOf = { id ->
                            if (id == WX_ME || id == "") data.userInfo.nickname.ifBlank { "User" } else id
                        },
                        // 可点赞、不可评论（V2 §13.4）。
                        onLike = { viewModel.nearbyModule.togglePersonMomentLike(post.id) },
                        onComment = null,
                        onLongPress = {},
                        onImageClick = { lightboxImage = it },
                        onRetryImage = { image -> viewModel.nearbyModule.retryPersonMomentMedia(post.id, image.id) },
                        onCommentLongPress = {},
                    )
                    Spacer(Modifier.height(1.dp).background(Wx.bg1))
                }
            }
        }
    }
    lightboxImage?.let { image ->
        val graph = LocalTellevGraph.current
        val record = remember(image.id, image.path, image.prompt, image.type) {
            MediaRecord(
                id = image.id,
                sessionId = "",
                messageId = image.id,
                occurrence = 0,
                promptHash = "",
                rawPrompt = image.prompt,
                status = MediaGenStatus.DONE,
                relativePath = image.path,
                mediaType = if (image.type == WX_MSG_VIDEO) MEDIA_TYPE_VIDEO else MEDIA_TYPE_IMAGE,
                format = image.format.ifBlank { image.path.substringAfterLast('.').ifBlank { "png" } },
                posterPath = image.posterPath.takeIf { it.isNotBlank() },
                declare = null,
            )
        }
        MediaLightbox(
            record = record,
            dataRoot = remember { graph.dataStore.layout.root.toFile() },
            defaultSound = false,
            onDismiss = { lightboxImage = null },
        )
    }
}
