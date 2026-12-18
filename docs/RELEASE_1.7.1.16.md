# v1.7.1.16 · 视频通话小窗与提示词改版

- **通话最小化**：通话页左上角新增「最小化」，收起后微信根层右上角显示悬浮小窗（最新帧 + 计时 + 红色挂断钮），点小窗回全屏；系统返回键/侧边滑动返回同样是最小化。离开聊天窗口甚至离开微信都不再挂断，通话状态与在途帧留在 ViewModel。
- **通话中锁私聊**：当前联系人的私聊被暂锁——发消息、生成回复、AI 代发、红包/转账都会被拦下并提示先挂断；其他联系人不受影响，「生成回复」的 busy 改为按聊天独立，可并行跑多轮。
- **通话页改版**：本场所有帧（声明帧 + 兜底续帧）按完成先后存进 `WxVideoCall.framePaths`，左右拖动回看，顶部胶囊指示位置，新帧自动跟到最新；通话页与快照页都支持。生成中旧帧上覆 shimmer、右上角白圈；气泡区抬高到约 3/5 屏；画面改为静态展示，去掉自己的头像小窗。接听新来电先给当前通话落「通话时长」记录再建新通话。
- **主动来电**：生图档私聊回复里写一行 `[视频来电]` 现在会置 `pendingVideoCall` 并弹 app 级来电页（此前解析器认识、下游没人处理，行会被静默丢弃）；接听/拒绝由用户决定，新来电顶替旧来电时旧的落「未接来电」。群聊与通话轮次忽略。正文来电规则与示例同步补全场景与克制条件。
- **通话台词规则**：每条 `[视频通话]` 必须有说出口的话，括号里的动作/表情只作补充、不能单独成行；画面/镜头变化改走 `[视频通话·画面]`；槽位内新增完整格式示例。
- **生图/视频提示词通用化**：所有内置默认提示词（私聊、群聊、朋友圈、正文、通话、AI 代发）的媒体示例统一为 `[img_Declare]${IMG_DECLARE}[/img_Declare][image]${GLOBAL_PROMPT}[/image]`（视频对应 `[video_Declare]`/`[video]`），并说明提示词可用中文、英文或标签，世界书生图规则优先、无规则自行写全；世界书探测保留为「加强句」，探测范围补上视频标签。
- **历史通话行说明**：生图档默认提示词与非槽位兜底（格式尾注、预设压轴声明、正文 `{{wxChats}}` 块头、群聊）说明聊天记录里的 `[视频通话]`/`[视频通话·画面]` 是以前通话的记录，普通回复不要模仿。
- **预设模式说明**：提示词设置页「强力破限模式」新增「这是什么 / 怎么用 / 原理」说明卡片，导入前先在预设编辑器里关掉文风、小总结、选项等条目。

Android 正式版，包名 `app.tellev`，版本 `1.7.1.16`（58），沿用官方签名，可覆盖安装。

APK SHA-256：`e171ded738a9e45b1f57e039d64bc659b50eda87f27e90ee61f79e176db6cbc5`

## 验证记录

- `:app:verifyUpdateGuides` 通过（四语言指引 1.7.1.16）；`app.tellev.core.guide.*` 资产与判定测试通过。
- `app.tellev.core.wechat.*` 全量单测通过（含新增的来电门控、通话台词规则、通用占位符、历史通话行守卫用例）。
- 全量 `:app:testMvuValidationUnitTest` 1901 项：仅已知 flaky 的 `CreationViewModelPersistenceTest.closeFlushesBeforeAnImmediateReopen` 在并行负载下报 `UncaughtExceptionsBeforeTest`，单独重跑通过（CLAUDE.md 已记录）。
- `:app:assembleRelease` 成功；`apksigner verify --print-certs`：证书 SHA-256 `cc9b6e2743de48fb77a5677bbab2e825781c6f67cbbe9de04200cc0016b2df1f`（CN=tellev），V1/V2/V3 签名有效。
- `aapt2 dump badging`：`package: name='app.tellev' versionCode='58' versionName='1.7.1.16'`。
- ZIP 内容核对：不含 `libstable_diffusion_core.so`，不含 `assets/ldcvt/`（master 渠道无本地 MNN 推理）。