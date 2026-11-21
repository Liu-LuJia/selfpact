# 测试与验证

## 本地检查

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

1.6.6 已完成上述检查：66 项单元测试通过，0 失败、0 跳过；lint 为 0 错误、76 项警告和 18 项提示。警告主要涉及代码写法、资源和兼容性建议，检查通过不等于全机型兼容。

## 设备测试配置

已有授权测试引用 `src/apiTest` 中的辅助 Activity，因此编译设备测试时需要启用工程已有的独立包名配置：

```powershell
.\gradlew.bat :app:compileDebugAndroidTestKotlin "-Pselfpact.testApplicationId=com.vera.selfpact.apitest"
```

普通 App 构建不需要此参数。不同 API 集成测试还需要相应的时间积木测试 Provider 和授权环境；不要把整套设备测试直接运行在个人日常使用的数据环境中。

本轮新增 `WidgetRenderingTest`，验证桌面复用视图时待处理数量在 3、4、2、0、1 之间变化，以及第二个组件实例的数量。需要 Android 12 及以上，仅在已准备好的测试设备或模拟器上运行：

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest "-Pselfpact.testApplicationId=com.vera.selfpact.apitest" "-Pandroid.testInstrumentationRunnerArguments.class=com.vera.selfpact.WidgetRenderingTest"
```

该设备测试代码已编译通过，但未由自动化执行。使用者已反馈 1.6.6 本轮修改成功，不能据此推断所有 Android 版本和桌面都已测试。

## 手动回归

1. 新增短期承诺、履约、撤回，以及结清责任后，检查桌面数字和列表一致；检查刷新按钮及多个组件实例。
2. 列表为空时显示“已清空”，新增事项后恢复数字。长期合约登记一次履约后仍生效，数字不应因此减少。
3. 关闭“显示核对页”，重启后仍隐藏；重新开启后历史快照与人工判定保留。
4. 检查设置内页及修约页的返回位置、返回层级，并检查放大字号和明暗主题。

## 构建环境提示

如果本机 Kotlin 编译守护进程无法启动，可按实际情况临时添加 `"-Pkotlin.compiler.execution.strategy=in-process"`。这只是本机编译方式的调整，不必修改项目代码或提交机器专用路径。
