<div align="center">
  <img src="pages/media/app-icon.png" width="72" alt="">
  <h1>专升本 · 学习工作台</h1>
  <p>安排今日学习，离线查阅教材，在词汇塔里打完一局真正的牌。</p>
  <p><strong><a href="https://github.com/bianhongjun38/zhuansheng/releases/download/v1.5.60/zhuansheng-v1.5.60.apk">下载 Android 正式版 1.5.60</a></strong> · <a href="https://github.com/bianhongjun38/zhuansheng/releases/tag/v1.5.60">版本说明</a> · <a href="docs/release-verification-v1.5.60.md">验证记录</a></p>
  <p><sub>Android 6.0+ · versionCode 83 · 475.96 MiB · 原应用覆盖升级</sub></p>
</div>

## 先看实际界面

| 今日学习 | 抽牌与出牌 | 回合决策 |
| :---: | :---: | :---: |
| <img src="pages/media/v1.5.60-study.png" width="230" alt="今日学习日程和任务"> | <img src="pages/media/v1.5.60-deck.png" width="230" alt="带敌方意图、能量和实体手牌的牌桌"> | <img src="pages/media/v1.5.60-turn.png" width="230" alt="显示剩余手牌与敌方行动的回合确认"> |

原图来自 [GitHub 托管 Android 模拟器的已验收 UI 预览](https://github.com/bianhongjun38/zhuansheng/actions/runs/52091113161)，不是效果图；正式 APK 的升级验证单独列在[发布记录](docs/release-verification-v1.5.60.md)。

## 1.5.60 有什么不同

- **手里有牌，牌堆有数。** 查看敌方意图，再用有限的能量攻击、格挡或施放技能。你打出的牌进入相应牌堆；当抽牌堆用完，弃牌重新洗入。出牌不要求先答一道题，战后词汇练习可选。
- **结束回合前看清代价。** 确认窗列出尚未打出的牌与即将发生的敌方行动。日期、导入备份、跳页、战报等应用内窗口采用与词图协调的纸色界面。Android 安装权限和分享选择器仍是系统窗口。
- **原有学习工具保留。** 每日计划、计时、错题重练、数学工具、三本离线教材和 7,298 词的离线雅思词图目录仍可使用。账号同步与检查更新需要网络。

## 手机安装与更新

已有正式版 **1.5.59**：点 **我的 → 版本与说明 → 检查更新**；也可以直接[下载新版 APK](https://github.com/bianhongjun38/zhuansheng/releases/download/v1.5.60/zhuansheng-v1.5.60.apk)并覆盖安装。**不要先卸载旧版**；重要学习记录可先导出备份。下载的是 `com.zsb.plan` 正式包，不是另装的 `com.zsb.plan.preview` 预览包。

| 核对项目 | 正式发布值 |
| :--- | :--- |
| 安装包 | [zhuansheng-v1.5.60.apk](https://github.com/bianhongjun38/zhuansheng/releases/download/v1.5.60/zhuansheng-v1.5.60.apk)，499,081,164 B |
| SHA-256 | `31f6d26196deb8a146b6aed00aea9cffbdce70aef455f6daa549dab457a2eb36` |
| 版本源码 | [v1.5.60](https://github.com/bianhongjun38/zhuansheng/tree/v1.5.60)，提交 [`f260e5a`](https://github.com/bianhongjun38/zhuansheng/commit/f260e5a5ddc3a41dfe4967e4ec0b4815c0183f8d) |
| 验证 | [正式构建/升级](https://github.com/bianhongjun38/zhuansheng/actions/runs/52100876007) · [验证范围与限制](docs/release-verification-v1.5.60.md) |

## 源码和资源

- `src/com/zsb/plan/`：原生 Java 学习界面、存储、数学和牌组战斗。
- `assets/`、`res/`、`pages/books/`：内容、Android 资源及离线教材。
- `test/`：逻辑回归、原生界面和托管设备验收；编译与模拟器测试在 GitHub Actions 执行。
- `pages/`：[下载页源码](pages/index.html)及机器可读的 [update.json](pages/update.json)、[version.json](pages/version.json)。安装包以 GitHub Release 为准。
- 正式包须通过原签名和资源验证；预览包和未发布分支不会推送到正式版手机。

雅思词图来自 [Word Atlas contributors](https://github.com/designfuchen/word-atlas)。代码按 MIT，词库、插画及已完成录音在作者有权许可的范围内按 CC BY 4.0；保留[第三方许可与变更说明](assets/word-atlas-third-party-notices.txt)。词图并非官方 IELTS 词表。
