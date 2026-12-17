# v1.7.1.15 · 思维链识别修复（包裹标签预设）

- **问题**：Meowssiah 等预设让模型把整段回复包在自有标签里（如 `<soliumbra_reply>`），`<think_nya>` 因此不在回复开头；`MessageReasoning.openTag` 锚定 `^\s*<`，永远匹配不到，思维链全部混进正文。1.7.1.14 的 think_nya 变体扩展对该预设无效正是这个原因。
- **修复**：`openTag` 允许前导若干包裹标签（`MessageReasoning.LEADING_WRAPPERS`），但每个包裹必须独占一行——文档式标记（`<html><body><think>…` 单行粘连）与 ```` ``` ```` 围栏内的示例标签仍保持正文不拆。闭合同名、未闭合/错名归 `ambiguous` 全留正文（与 ST 一致）、编辑正文补闭合后渲染期自动重新拆分等语义不变。`fromResponse` 流式未闭合路径与 `CreationEngine` 流式展示共用 `openTag`，一并受益。
- **已知不修**：Meowssiah 预设「前端综合面板」与卡片「选项/G」在显示阶段互相嵌套打断 ```html 围栏，导致 oracle 面板破碎、comment 露原文。核对 ST 源码后确认执行顺序（全局→预设→卡片）与 tellev 一致，ST 同样会产生该中间文本，属预设/卡片脚本自身冲突，本次不处理。正文在修复后位于所有围栏之前，不再被吞。

Android 正式版，包名 `app.tellev`，版本 `1.7.1.15`（57），沿用官方签名，可覆盖安装。

APK SHA-256：`f84a744f1e364c2ac89c849f88047029d3a4b6a1d20285b67c657502500536d6`

## 验证记录（补充：模拟器回归）

- 模拟器（debug 包 1.7.1.15）：升级首启更新指引显示 1.7.1.15 首页（4 页）后正常关闭；Meowssiah 预设楼层（`<soliumbra_reply>` 包裹 + `<think_nya>`）思维链进入「思考过程·点击展开」折叠条，`<game>` 正文完整显示，插图占位正常渲染。

## 验证记录

- 新增单测：`MessageReasoningTest` 四条——包裹标签+闭合正常拆分（多包裹/大小写变体）、包裹+未闭合与错名闭合归 `ambiguous`、单行粘连文档式标记不拆、编辑补闭合后 `reasoningParts` 自动重拆。
- 全量 `./gradlew test` 通过；`verifyUpdateGuides` 通过（四语言指引 1.7.1.15）。
