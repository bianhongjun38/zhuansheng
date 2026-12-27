<div align="center">
  <img src="pages/media/app-icon.png" width="88" alt="专升本 App 图标">
  <h1>专升本 · 学习工作台</h1>
  <p>把每日计划、知识复习和词汇挑战，放进同一个原生 Android 应用。</p>
  <p>
    <a href="https://github.com/bianhongjun38/zhuansheng/releases/latest"><img alt="正式版 v1.5.59" src="https://img.shields.io/badge/Release-v1.5.59-70D8BC?style=flat-square&labelColor=142D32"></a>
    <img alt="Android 6+" src="https://img.shields.io/badge/Android-6%2B-83C4A7?style=flat-square&logo=android&labelColor=142D32">
    <img alt="Native Java" src="https://img.shields.io/badge/Native-Java-F5B782?style=flat-square&labelColor=142D32">
    <a href="docs/release-verification-v1.5.59.md"><img alt="综合校验 73 项" src="https://img.shields.io/badge/Verification-73%2F73-70D8BC?style=flat-square&labelColor=142D32"></a>
  </p>
  <p><a href="https://github.com/bianhongjun38/zhuansheng/releases/download/v1.5.59/zhuansheng-v1.5.59.apk"><strong>⬇ 下载正式 APK</strong></a>　·　<a href="https://github.com/bianhongjun38/zhuansheng/releases/tag/v1.5.59">更新说明</a>　·　<a href="pages/index.html">下载页源码</a>　·　<a href="docs/release-verification-v1.5.59.md">验证记录</a></p>
  <p><sub>v1.5.59 · versionCode 82 · 464.13 MiB · 2026-12-27</sub></p>
</div>

---

## 一套连贯的学习体验

<table>
<tr>
<td align="center"><img src="pages/media/v1.5.59-study.png" width="245" alt="学习日程实际界面"></td>
<td align="center"><img src="pages/media/v1.5.59-tower.png" width="245" alt="词汇塔成功出牌实际界面"></td>
<td align="center"><img src="pages/media/v1.5.59-atlas.png" width="245" alt="离线雅思词图目录实际界面"></td>
</tr>
<tr>
<td align="center"><strong>01　今日学习</strong><br><sub>日程、必背和当前进度</sub></td>
<td align="center"><strong>02　词汇塔</strong><br><sub>手牌、出牌反馈、伤害和回合</sub></td>
<td align="center"><strong>03　雅思词图</strong><br><sub>7,298 词目录、筛选和释义</sub></td>
</tr>
</table>

截图来自正式 v1.5.59 的 GitHub 托管 Android 34 模拟器，使用合成学习记录；不是界面效果图。

### 功能一览

| 模块 | 你可以做什么 |
| :--- | :--- |
| **学习日程** | 按日期查看任务、计时、标记完成、学习日确认和撤销；待补做与回到今日。 |
| **复习与错题** | 使用到期复习自评，集中重练真题错答与英语错词，巩固易错内容。 |
| **词汇塔** | 选牌、取消选择、长按拖拽出牌、释义挑战、查看战报、管理能量与结束回合；敌人、路线及战斗结算相互联动。 |
| **离线雅思词图** | 7,298 词目录、按等级和主题筛选；保留原有词库、插画和发音资源。 |
| **学习工具** | 计算机、英语、数学教材，公式与数学图像工具；原有紫微斗数入口。 |
| **我的** | 学习统计、导入导出进度、账号与更新检查。基础学习、词汇塔与词图本地资源可离线使用；联网服务仍需网络。 |

## 安装与更新

- **已有正式版：** 在应用「我的」中检查更新，或者下载上方正式 APK 后直接覆盖安装。请不要先卸载旧版；如有重要学习记录，建议先导出进度备份。
- **首次安装：** 下载正式 APK 并在 Android 手机打开。应用支持 Android 6.0（API 23）及以上版本；若系统提示安装授权，请仅允许可信来源的本次安装。
- **版本与签名：** `com.zsb.plan`，v1.5.59 / code 82，沿用 v1.5.58 的正式签名和完整离线词图资源。

| 正式安装包 | 信息 |
| :--- | :--- |
| 文件 | [`zhuansheng-v1.5.59.apk`](https://github.com/bianhongjun38/zhuansheng/releases/download/v1.5.59/zhuansheng-v1.5.59.apk) |
| 大小 | 486,674,165 B（464.13 MiB） |
| SHA-256 | `9ce65d750f562186342dce4d3f229146f8f62f43ef8baf8a77bc576c881b6a6c` |
| 正式源码 | [`v1.5.59`](https://github.com/bianhongjun38/zhuansheng/tree/v1.5.59)，提交 `df410cf` |

## v1.5.59 有哪些变化？

- 卡牌交互、释义题与回合控制更明确；显示能量、伤害、弃牌、战报和敌人意图。
- 战斗结算改进与路线恢复，保留原有学习数据和存档。
- 正式签名与上一版本相同；完整离线词图 37,640 个资源逐字节一致，不提供缺少词图的空壳正式包。

**验证方式：** 统一在 GitHub 托管电脑构建。APK 综合校验 73/73，包括词汇塔 36,821 和战斗交互 646 项断言。Android 34 模拟器完成实际覆盖升级、任务及错题保留、新版恢复旧遭遇并真实出牌等 15 项自动检查。词图目录 OCR 误判，独立视觉复核确认实际 7,298 词目录及双语词条。本轮没有逐项验证插画与音频播放，也没有在实体手机上测试。

[查看完整验证记录与限制](docs/release-verification-v1.5.59.md) · [GitHub Actions 原始执行记录](https://github.com/bianhongjun38/zhuansheng/actions/runs/52065352776)

## 源码与开发

原生 Android 应用，Java + Android SDK（构建使用 SDK/Build Tools 34、JDK 17 与 Python 3）。外部 WebView 词图和教材资源按现有授权及打包约定集成。

| 路径 | 用途 |
| :--- | :--- |
| `src/com/zsb/plan/` | 原生学习、存储、数学和词汇塔业务逻辑与界面 |
| `assets/` · `res/` | 学习内容、原生图表与应用资源 |
| `test/` · `test/game/` | 逻辑回归、界面约束、词汇塔测试和托管设备验收 |
| `build_apk.py` · `verify.py` | 正式候选构建与严格验证 |
| `build_preview.py` · `verify_preview.py` | 独立的预览包工具（`com.zsb.plan.preview`），可与正式版并存；不会走正式更新。快速预览可能不含离线词图。 |
| `pages/` | 下载页与机器可读更新清单，指向 GitHub Release，不在 Pages 托管大型 APK |

正式发布以 GitHub Release 为准。稳定 `main` 同步已公开版本源码和发布资料；开发中的独立分支及预览不会直接进入手机更新通道。历史自动发版工作流已停用，避免旧流程覆盖已发布 APK；发布候选须经过正式资源、签名与升级验证。

## 第三方内容

雅思词图（词光）来自 [Word Atlas contributors](https://github.com/designfuchen/word-atlas)，代码按 [MIT](https://github.com/designfuchen/word-atlas/blob/main/LICENSE)，词库内容、插画及已完成录音按 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)（限维护者有权授予的范围）。本版保留此前正式版素材，未改动词图内容；历史适配包括 Android WebView 集成与录音压缩。依赖保留各自许可，详见[第三方许可声明](assets/word-atlas-third-party-notices.txt)。词图并非官方 IELTS 词表，也不表示考试主办方背书。
