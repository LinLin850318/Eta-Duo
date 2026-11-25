# COUI-Kit AAR 接入评估与迁移清单

> 结论（2026-11-25，基于 Maven Central AAR/POM 实测）：当前宿主基线**暂不直接引用**
> `io.github.itoseo:coui` AAR，底栏与 COUI 视觉沿用内置 miuix + 本地 COUI token 实现。
> 原因是 AAR 的工具链门槛与现有依赖基线存在硬性冲突，强行接入会导致 4GB 沙箱编译/打包失败，
> 且可能破坏已出包的稳定功能。本文记录实测约束与后续迁移步骤。

## 1. 上游仓库比对

| 仓库 | 形态 | 坐标 / 说明 |
| --- | --- | --- |
| `suqi8/coui` | Compose Multiplatform（基于 Miuix 演进，按 ColorOS 17 / COUI 17 校准） | Maven `io.github.suqi8.coui.kmp`，文档站 suqi8.github.io/coui |
| `ItosEO/COUI-Kit` | 原生 Android Jetpack Compose 库，namespace `com.itos.coui`，MPL-2.0 | Maven Central `io.github.itoseo:coui:0.0.1-alpha9` |

Gitee 上未找到 COUI-Kit 的 Compose 镜像；搜到的 `color-ui/ColorUI` 为微信小程序框架，无关。

## 2. AAR 实测约束（alpha5 / alpha6 / alpha9 一致）

`https://repo1.maven.org/maven2/io/github/itoseo/coui/0.0.1-alpha9/coui-0.0.1-alpha9.pom`

- Manifest：`uses-sdk minSdkVersion="31"`；其 `NavigationBar` 另带 `@RequiresApi(34)` 注解。
- POM 传递依赖：
  - `androidx.compose:compose-bom-alpha:2026.08.01`
  - `androidx.compose.foundation:foundation:1.12.0`
  - `androidx.compose.runtime:runtime:1.12.0`
  - `androidx.compose.animation:animation`（随 BOM）
  - `androidx.compose.ui:ui`（随 BOM）
  - `org.jetbrains.kotlin:kotlin-stdlib:2.4.20`
  - `androidx.compose.dynamicanimation:dynamicanimation:1.1.0`
  - `androidx.core:core-ktx:1.19.1`
- 源码 `build.gradle.kts` 要求：min AGP 9.1.0、compileSdk 37(minor 2)、Compose 1.13.0、Kotlin 2.4.20、material3 1.5.0。

## 3. 宿主当前基线（接入前现状）

- AGP 9.3.2 / Kotlin 2.4.10 / Compose ui-foundation 1.10.3 / material3 1.4.0
- minSdk 26（app=26，moyun-ui / noticeflow-sdk / toolbox=24），compileSdk/targetSdk 37
- 旧 Compose 基线依赖：miuix 0.9.4-rc01、haze 1.6.6、multiplatform-markdown-renderer 0.43.0、sharedview-kit 1.0.0.5
- 沙箱 2 核约 4GB、无 swap；历史上 R8 / 全量编译反复 OOM 被终止（exit 143）。

## 4. 硬性冲突

1. **minSdk**：AAR 要求 31，底栏组件实际要求 API 34；宿主当前 26，覆盖 Android 7–13 设备。
   接入需把 app 与全部 library 模块 minSdk 抬到 31（甚至 34），放弃低版本覆盖。
2. **Compose 版本**：AAR 依赖 foundation/runtime 1.12.0 + compose-bom-alpha 2026.08.01，
   宿主为 1.10.3；运行时 ui 1.10 与 runtime 1.12 混用存在 API 缺失风险。
3. **Kotlin**：AAR stdlib 2.4.20，宿主编译器 2.4.10；需同步升级 Kotlin 2.4.20。
4. **旧依赖兼容**：miuix 0.9.4-rc01、haze 1.6.6、markdown-renderer 0.43.0、sharedview-kit 1.0.0.5
   均锁定旧 Compose 基线，在 Compose 1.12/1.13 + material3 1.5 下需逐一回归，可能需要升版或替换。
5. **资源/包体积**：现有原生 llama.cpp、onnxruntime、工具库已使 release 包约 67MB；
   全量 Compose 升级后需重新验证 dex/so 体积与 100MB 上限。

## 5. 迁移步骤（在具备充足内存的构建机上执行）

1. 备份当前可出包基线（当前 release 基线提交见 git log）。
2. 版本目录升级：Kotlin 2.4.20、material3 1.5.0、Compose 1.12/1.13，引入 compose-bom-alpha 2026.08.01。
3. 模块 minSdk 统一抬到 31；若使用 AAR `NavigationBar`，该调用点限定 API 34 或做版本回退。
4. 逐个升级/替换 miuix、haze、markdown-renderer、sharedview-kit 到兼容新 Compose 的版本；
   无法升级的组件隔离到独立模块，避免污染主图。
5. 加入 `implementation("io.github.itoseo:coui:0.0.1-alpha9")`，先用 AAR 底栏替换 `LiquidGlassNavBar`，
   保持现有路由与交互不变。
6. 先 `assembleDebug` 全量编译通过，再开 R8/资源压缩出 release；在 Android 13/14/15 真机回归
   底栏选中态、胶囊材质、图标 180ms 淡入、标签 10sp Medium 等 COUI token。

## 6. COUI 视觉 token（已在本地实现，供迁移对照）

- 选中内容：亮/暗 `0xE6FFFFFF`、未选中 `0xB8FFFFFF`（即 230/255=0.902，184/255=0.722）。
- 胶囊材质：亮 `0x99F5F5F5`，暗 `0xB3262626`。
- 图标 24dp、顶留 9dp；标签 10sp Medium、底留 7dp；选中蒙版圆角 8dp；图标跨态 180ms 淡入；底栏高 56dp。
- 色板：light labelPrimary `0xE6000000` / labelSecondary `0x8A000000` / backgroundWithCard `0xFFF0F1F2` /
  bar `0xFFFAFAFA`；dark background 黑 / surface `0xFF1E1E1E` / bar `0xFF1E1E1E`；
  强调蓝 `0xFF0080FF`（暗 `0xFF1A8CFF`），成功 `0xFF00BD13`，警告 `0xFFFFB200`，危险 `0xFFEB3B2F`。


---

## 状态更新（0.2.0 起）

上文「暂不直引 AAR」的结论已作废。`:workbox` 已直接依赖 Maven Central 制品
`io.github.itoseo:coui:0.0.1-alpha9`，底栏（`NavigationBar` + `CouiNavigationItem`）、
主题（`CouiTheme`）、文字（`CouiText`/`CouiTextKind`）、液态背景
（`rememberCouiBackdrop` + `Modifier.couiBackdrop`）均为官方组件，无自研替代实现。
