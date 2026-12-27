# v1.5.59 · 正式版本验证记录

## 发布身份

| 项目 | 记录 |
| --- | --- |
| 版本 | 1.5.59 / versionCode 82 |
| 正式包名 | `com.zsb.plan` |
| 正式源码提交 | [`df410cf33091dba3f75c2be3b11533d5406764b7`](https://github.com/bianhongjun38/zhuansheng/commit/df410cf33091dba3f75c2be3b11533d5406764b7) |
| Release | [v1.5.59](https://github.com/bianhongjun38/zhuansheng/releases/tag/v1.5.59)，ID 499237044 |
| APK | [`zhuansheng-v1.5.59.apk`](https://github.com/bianhongjun38/zhuansheng/releases/download/v1.5.59/zhuansheng-v1.5.59.apk)，asset ID 950645670 |
| 字节数 | 486,674,165 |
| SHA-256 | `9ce65d750f562186342dce4d3f229146f8f62f43ef8baf8a77bc576c881b6a6c` |
| 签名证书 SHA-256 | `05246ed947732bcd96b706f8ede900b1db28e523e7902c750570f5f402db122d` |
| 构建 / 发布 | 2026-12-27 05:54:15 UTC / 06:11:24 UTC |

## 已验证的范围

- 所有编译、正式签名和 Android 34 模拟器测试在 GitHub 托管电脑执行。正式 v1.5.58 基线 APK 与候选包均验证包名、递增版本、不可调试和 v1/v2/v3 签名，证书保持一致。
- `verify.py --candidate` 的 **73/73** 项综合检查通过，其中词汇塔回归 **36,821/36,821**、战斗交互与原子结算 **646/646** 项断言。两个依赖正式发布的在线兜底项在候选阶段明确延后；GitHub latest 与发布资产在公开后另行核验。
- 基线公开 APK 中 `assets/atlas/` 的全部 **37,640** 个文件逐字节一致（解压合计 478,336,532 字节；UK、US、ex 各 7,298，ex2 1,011）。34 个基线原生资源仍保留，候选 37 个原生资源含新增许可文件。
- 从正式 1.5.58 实际 `adb install -r` 覆盖升级至正式 1.5.59，应用 UID 与合成任务勾选、错题、词汇塔地图/节点/路线/学习计数保留，恢复旧未完成遭遇并出牌造成 12 点伤害。升级前后实际安装的 APK 文件 SHA-256 与输入一致。
- 含以上原地升级、词图欢迎流程及 Android Back 返回原生界面的 **15 项实际检查通过**。托管脚本因图鉴标题 OCR 无法确认而返回 `visual_review_required`，并非整次自动流水线全绿。独立视觉复核确认离线图鉴存在 `7,298 词` 和 `7,298 个结果`、分类筛选，实际 `library` / `Thursday` 词条及中文释义；截图保留于 [pages/media](../pages/media/)。
- **未验证范围：** 该次验收未逐项点开词图插画或播放发音，截取时部分词卡插画区域为空白；文件完整不等同播放/渲染验证。未测试用户实体手机、真实账号或生产联网服务。

## 原始证据

[GitHub Actions 完整运行](https://github.com/bianhongjun38/zhuansheng/actions/runs/52065352776) 包含：候选 APK 及签名/资源验证报告（artifact 17958795209）、原地升级 JSON 与 12 张实际界面证据（artifact 17958247891）。Actions 附件可能随保留期过期；本仓库保留公开截图与可核对的发布摘要。正式 Release 附件仍为最新手机更新来源。

公开后通过 GitHub Release API、公开 latest 网页和 APK 直链核对：`v1.5.59` 是正式 latest，唯一 APK 大小与 GitHub 服务器 SHA-256 一致。旧 v1.5.58 Release 与附件保留。
