# 自约 · SelfPact

一个以本地数据为核心的 Android 个人承诺与履约记录工具：写下约定，登记结果，核对每天的执行情况。

A local-first Android app for personal commitments, accountability, and daily review.

## 功能

- **承诺与责任**：短期承诺、长期合约、履约、违约、客观原因、责任完成与失信记录，支持符合规则的修约和误操作撤回。
- **每日核对**：在同一时间轴查看计划、实际记录和履约情况，保存每日快照与人工判定。
- **数据来源**：通过本地 API 或备份文件读取 [时间积木](https://github.com/Liu-LuJia/timebricks)；通过备份文件读取爱时间。读取方式、授权和自动读取时间可配置。
- **桌面小组件**：查看待处理承诺与责任，快速新建、查看详情、履约或登记违约。
- **提醒与结算**：到期通知、结算时段和自定义检查项目。
- **外观与数据**：浅色/纯黑背景深色模式，主题色、字号、疏密、圆角及小组件外观；本地备份导入与记录导出。

不使用日程联动时，可在 **设置 → 核对来源** 取消“显示核对页”，隐藏底部核对入口。

## 当前版本

**1.6.6 · versionCode 13**。本次改进小组件数量与列表同步、新增核对页显示开关，并统一设置内页和修约页的返回导航。详见 [CHANGELOG.md](CHANGELOG.md)。

这是从个人使用中逐步完善的项目，使用 AI 辅助开发。当前版本已通过 Debug 构建、66 项单元测试和 lint 检查（仍有警告）；使用者已反馈本轮修改成功。不同桌面和系统的行为仍可能存在差异。

## 构建

使用支持本项目 Android Gradle Plugin 的 Android Studio 打开仓库根目录，安装对应 SDK，完成 Gradle 同步后运行 `app`。

| 项目 | 当前配置 |
| --- | --- |
| 最低 Android 版本 | Android 8.0 / API 26 |
| compileSdk / targetSdk | 37 |
| Android Gradle Plugin | 9.4.1 |
| Gradle Wrapper | 9.6.0 |
| Kotlin Compose 插件 | 2.2.10 |
| Compose BOM | 2026.02.01 |

本次本地验证使用 Android Studio 自带的 JBR 25.0.3。不要把 Java 编译目标 11 误认为 Gradle 运行环境要求。SDK 路径由本机 Android Studio 生成，不提交 `local.properties`。

仓库中的 `gradle/gradle-daemon-jvm.properties` 已指定 Gradle daemon 使用 Java 25；请确保对应工具链可用。

Windows：

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

macOS / Linux：

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

设备测试使用独立包名，说明见 [测试与验证](docs/testing.md)。仓库不包含 APK、签名密钥或用户备份；自行构建的版本需使用自己的签名。更新已有安装时，请保持原签名。

## 使用边界

本 App 不提供云端账号或云同步，主清单没有申请网络权限。数据保存在设备上，导出文件由用户自行保管；Android 系统备份行为取决于系统和设备设置。

时间积木 API 需要安装兼容版本并完成读取授权；爱时间只支持当前已适配的备份格式。后台读取和提醒受通知权限、精确闹钟权限及手机省电策略影响，不能保证所有设备完全准时。隐藏核对入口不会清除历史数据，也不会自动改动已有定时读取设置。

## 代码结构

业务代码位于 `app/src/main/java/com/vera/selfpact/`：

| 模块 | 主要文件 |
| --- | --- |
| 合约、责任与历史记录 | `PactRepository.kt`、`PactRecords.kt` |
| 主界面、外观与导航 | `MainActivity.kt`、`PactScreens.kt`、`PactStyle.kt`、`NavigationSettings.kt` |
| 日程来源、格式转换与快照 | `DailyReviewData.kt`、`ReviewBackupParsers.kt`、`TimeBricksApiDataSource.kt`、`ReviewSnapshotStore.kt` |
| 每日核对界面 | `DailyReviewScreen.kt` |
| 通知与定时读取 | `PactNotifications.kt`、`ReviewDailyScheduler.kt` |
| 桌面小组件 | `SelfPactWidget.kt` |

更多说明见 [架构说明](docs/architecture.md)。

## 反馈与许可

反馈问题时请附上 App 版本、Android 版本、手机/桌面型号及复现步骤。截图和日志请先去除个人日程、承诺内容与授权信息。

项目采用 [MIT License](LICENSE)。第三方图标等资源保留原有许可，见 [THIRD_PARTY_LICENSES.txt](THIRD_PARTY_LICENSES.txt)。
