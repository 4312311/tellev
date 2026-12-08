# Release 签名与打包流程

**签名材料临时入 git**（2026-12-08 所有者决定）：`.keystore/tellev.jks` 与 `signing.properties`
均随仓库走，任何机器 clone 后即可用同一把 key 打包。这是便利性与安全性的权衡——
私钥与密码在 git 历史里明文可见，**该阶段结束时应换新 key 并废弃本仓库历史里的这份材料**。
发布内容门禁（版本号、四语言更新指引、tag 与 APK 资产命名）见根目录 `CLAUDE.md` 与
`AGENTS.md`，此处不重复。

## 签名四字段（仓库内 `signing.properties`）

| 字段 | 值 |
| --- | --- |
| `tellevStoreFile` | `.keystore/tellev.jks`（相对仓库根；`mnn-image-gen` 渠道用 `tellevMnn*` 系列字段） |
| `tellevStorePassword` / `tellevKeyPassword` | 明文写在 `signing.properties`，同一个值 |
| `tellevKeyAlias` | `tellev` |

- keystore：`.keystore/tellev.jks`，RSA 4096，有效期 100 年，DN `CN=tellev, O=tellev, C=CN`。
- 证书 SHA-256：`cc9b6e2743de48fb77a5677bbab2e825781c6f67cbbe9de04200cc0016b2df1f`
  （校验新包用；与已发布包的签名不一致说明拿错了 key）。
- 凭据读取优先级（`app/build.gradle.kts` 的 `prop()`）：命令行 `-P` → `local.properties`
  （gitignored，只放 `sdk.dir` 等本机配置）→ `signing.properties`。
- 2026-12-07 之前分发的 APK 是另一套签名，与本 key 互不覆盖。

## 打包流程

```bash
# 构建（自动签名；环境变量 JAVA_HOME / GRADLE_USER_HOME 见本机开发手册）
gradle.bat :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

三步校验（build-tools 取最新版）：

1. 签名：`apksigner verify --print-certs app-release.apk` — 证书 SHA-256 应为上表指纹；
2. 包名/版本：`aapt2 dump badging app-release.apk` — `app.tellev`（不得带 `.debug` 后缀）、
   versionName 与本次发布一致；
3. 渠道内容：`unzip -l` 不得出现 `libstable_diffusion_core.so` / `assets/ldcvt/`
   （master 渠道门禁，MNN 包则必须包含）。

交付：复制为 `tellev-X.Y.Z.apk` 放到交付目录。命名必须符合 `AGENTS.md` 的 CHANNEL 约定
——tag 与资产名错一个字，App 内更新检查就看不到这次发布。

## 正式发布清单（打 tag + GitHub Release 时）

- [ ] `app/build.gradle.kts` 提升 `versionCode` / `versionName`
- [ ] 四语言更新指引 `app/src/main/assets/guide/update/{zh-CN,en,ja,ko}.md`（`:app:verifyUpdateGuides` 是 `preReleaseBuild` 依赖）
- [ ] README 顶部更新日志与「当前源码版本」、新增 `docs/RELEASE_X.md`
- [ ] tag `vX.Y.Z` + 资产 `tellev-X.Y.Z.apk`（MNN 渠道 `-mnn` 后缀，互不可混用）

## 换电脑

clone 即可打包，无需迁移签名材料（keystore 与四字段都在仓库里）。仍需本机配置：
`local.properties` 写 `sdk.dir`，JDK/SDK 路径与 gradle 环境变量看根目录 `CLAUDE.md` 常用命令节。
仓库外的 `.keystore/tellev.jks` 冷备份仍建议保留一份（不可再生资产：丢失后已发布包永远无法同签名更新）。
