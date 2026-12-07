# Release 签名与打包流程

签名材料永不入 git；本文档只记流程与指纹，随仓库走。发布内容门禁（版本号、四语言更新指引、
tag 与 APK 资产命名）见根目录 `CLAUDE.md` 与 `AGENTS.md`，此处不重复。

## 签名四字段（gitignored 的 `local.properties`）

| 字段 | 值 |
| --- | --- |
| `tellevStoreFile` | `.keystore/tellev.jks`（相对仓库根；`mnn-image-gen` 渠道用 `tellevMnn*` 系列字段） |
| `tellevStorePassword` / `tellevKeyPassword` | 明文只写在 `local.properties`，同一个值 |
| `tellevKeyAlias` | `tellev` |

- keystore：`.keystore/tellev.jks`，RSA 4096，有效期 100 年，DN `CN=tellev, O=tellev, C=CN`。
- 证书 SHA-256：`cc9b6e2743de48fb77a5677bbab2e825781c6f67cbbe9de04200cc0016b2df1f`
  （校验新包用；与已发布包的签名不一致说明拿错了 key）。
- `.keystore/` 与 `local.properties` 均在 `.gitignore` 里（第 5、11 行），**git clone 不会带上**，
  换电脑必须手工迁移（见文末清单）。2026-12-07 之前分发的 APK 是另一套签名，与本 key 互不覆盖。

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

## 换电脑迁移清单

1. 备份恢复 `.keystore/tellev.jks`（不可再生资产：丢失后已发布包永远无法同签名更新，务必备份在 git 之外的安全处）；
2. 新建 `local.properties`：`sdk.dir` + 上表四字段（密码从备份取，仓库与本文档都没有）；
3. 其余全部可从仓库推出（JDK/SDK 路径、gradle 环境变量等本机配置看根目录 `CLAUDE.md` 常用命令节）。
