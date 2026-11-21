# 架构说明

## 合约与记录

`PactRepository` 通过 SQLite 保存承诺、责任和历史事件。判定与相关责任在事务内提交，界面通过数据变化刷新。桌面组件从同一个仓库读取待处理项。

历史记录受数据库触发器保护。允许的误操作撤回通过明确的业务规则执行；失信记录不能在日常操作中撤回。不要直接绕过仓库修改数据库。

## 每日核对

外部数据先由数据源读取并转换为 `ReviewEvent`，再交给 `ReviewStore` 保存快照和人工判定，最后由 `DailyReviewScreen` 展示。

- `TimeBricksApiDataSource`：读取时间积木本地 ContentProvider，处理 API 版本与权限。
- `ReviewBackupSource` / `ReviewBackupParsers`：读取授权文件夹中的备份并转换外部格式。
- `ReviewSnapshotStore`：保存每日快照、来源状态和人工判定，保护已结算日期。
- `ReviewSourceMode` / `ReviewSourceSettings`：统一读取方式设置。
- `ReviewDailyScheduler`：根据配置安排每日读取；分钟间隔读取由核对页前台流程处理。

读取失败与成功的空日程必须区分，不能用空列表覆盖失败前的有效快照。重复导入和事件变化时，应沿用现有身份匹配与人工判定保留规则。

## 导航和外观

`NavigationSettings` 单独保存核对页入口可见性，不删除核对数据，也不取消已有读取计划。`PactPageHeader` 统一需要返回的页面标题栏。`AppearanceStore` 提供应用外观状态，桌面组件有独立的外观配置。

## 小组件

所有主动更新进入单线程队列，并在实际执行时读取数据。Android 12 及以上用同一份待处理列表生成标题数量和集合内容；旧版 Android 使用 RemoteViewsService，并在列表重载后单独刷新标题数量。

集合中的行操作携带事项 ID 与动作，交给主界面确认或处理。读取失败时保留旧内容，避免把失败显示成清空。
