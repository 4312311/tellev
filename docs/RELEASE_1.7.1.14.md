# v1.7.1.14 · 注入量集中设置、朋友圈带入近期聊天记录

- **「微信上下文注入量」设置页**：微信 → 我 → 设置新增「微信上下文注入量」入口（`WechatInjectSettingsPage`），三个分组——聊天窗口 / 朋友圈 / 微信 → 正文。原「提示词设置」页里混排的两个注入条数输入框（正文注入条数、朋友圈注入条数，含 token 估算与世界书预算提示）整体搬入，提示词页只留槽位、内容版本与生成结果写法。
- **聊天窗口注入条数可调**：私聊回复、群聊回复、AI 代发共用的 `historyMessageLimit` 首次开放 UI（1-2000），默认 40 → 200。旧存档里只有旧默认 40 可存（此前没有 UI），`WechatSettingsStore.load` 一次性把 40 抬到 200——判定条件是存档尚无本版才写入的 `momentsHistoryDays` 字段，此后用户在新 UI 里自己存的 40 不再被动。
- **朋友圈请求注入聊天记录**：朋友圈刷新 / 互动的 system prompt 新增【聊天记录】块（`WechatPromptKit.momentsChatHistoryText`），所有有消息的窗口（私聊 + 群聊）各一节，行格式与聊天回复历史一致。先按时间过滤（距微信当前时间 `momentsHistoryDays` 天 + `momentsHistoryHours` 小时以内，-1 = 不限），再按 `momentsHistoryMaxPerChat`（默认 100）每窗口截断留最新；范围内一条消息都没有则整块不出现。
- **时间范围滚轮**：自制双列滚轮弹层（`WxWheelPicker.kt`，LazyColumn + snap fling，前后垫空行让 firstVisibleItemIndex 即选中项），天 0-30 +「不限」、小时 0-23；选「不限」时小时列变灰并在确认时落 (-1, 0)。
- **版本指引**：四语言指引更新为 1.7.1.14（3 页），`verifyUpdateGuides` 通过。

Android 正式版，包名 `app.tellev`，版本 `1.7.1.14`（56），沿用官方签名，可覆盖安装。

APK SHA-256：`28d8944cda66a30bb1901b55201f9ac7782dd48c8146f201b122fa9672ff14f6`

## 验证记录

- 新增单测：`WechatMomentsTest` 四条——时间过滤 + 每窗口截断（旧消息 / 未来消息排除、留最新）、不限时间、窗口无范围内消息返回空串、system prompt 仅在块非空时带【聊天记录】；`WechatSettingsStoreTest` 一条——存档 40 → 200 一次性迁移、用户自存的 40 不被动。
- 全量 `./gradlew test` 通过；`verifyUpdateGuides` 通过。
- 模拟器回归（debug 包）：注入量页三分组渲染正常；滚轮选「不限」小时列变灰、确认后摘要显示「不限」，改回「1 天」落盘；聊天窗口条数输入 200 落盘；存量存档因滚轮测试已写入新字段而按设计跳过迁移（由单测覆盖）。
