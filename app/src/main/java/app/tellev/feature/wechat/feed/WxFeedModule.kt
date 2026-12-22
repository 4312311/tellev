package app.tellev.feature.wechat.feed

import app.tellev.feature.wechat.WxModuleHost

/**
 * 同城动态与活动模块宿主（M6 填充；设计纪要 §7 / §9 / §17.2）。
 * 负责：动态墙（发帖 / 点赞 / 评论 / AI 回评论，正文只注入用户帖与已认识角色的帖）、
 * 活动（默认上限 6 人可调 2~10，落地微信群，到点「去现场」手动点走偶遇通道）。
 */
internal class WxFeedModule(private val host: WxModuleHost)
