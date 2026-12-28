# 1.5.60 发布验证

- 正式包：[`zhuansheng-v1.5.60.apk`](https://github.com/bianhongjun38/zhuansheng/releases/download/v1.5.60/zhuansheng-v1.5.60.apk)，499,081,164 B；SHA-256 `31f6d26196deb8a146b6aed00aea9cffbdce70aef455f6daa549dab457a2eb36`。
- 版本：`com.zsb.plan` / 1.5.60 / 83。公开标签 [v1.5.60](https://github.com/bianhongjun38/zhuansheng/tree/v1.5.60) 对应 [`f260e5a5ddc3a41dfe4967e4ec0b4815c0183f8d`](https://github.com/bianhongjun38/zhuansheng/commit/f260e5a5ddc3a41dfe4967e4ec0b4815c0183f8d)。
- [本次正式签名、构建和升级检查](https://github.com/bianhongjun38/zhuansheng/actions/runs/52100876007)：正式签名包通过 79 项校验。GitHub 托管 Android 34 从正式 1.5.59（82）覆盖安装至 1.5.60（83），UID 不变，已安装 APK 哈希一致；计划、错题和旧战局保留，迁移后直接出牌并重启恢复，离线教材翻页前后渲染不同。37,640 项图谱资源及三册 PDF 均经字节核对。
- 发布前的 UI 验收在独立预览包上完成，不能代替对正式包签名和覆盖升级的检查。托管运行 [52091113161](https://github.com/bianhongjun38/zhuansheng/actions/runs/52091113161) 对应 [d3d448f](https://github.com/bianhongjun38/zhuansheng/tree/d3d448f6ff6ba53264fc96cd99a6dc70ec21d906)。牌桌覆盖 20 项交互，原生学习界面覆盖 35 项；23 个应用内窗口包含 47 项实际操作，并对 390dp / 1.3 倍字体的关键弹窗留存原图。
- 仓库三张展示图是同一次已验收 UI 预览的原始 PNG，不把它们标为正式包手机实拍；安装权限与分享选择器由 Android 提供。
- 设备验证使用 GitHub 托管 Android 模拟器；没有在用户的实体手机上验证手感、振动、帧率、账号登录或同步，也未逐张检查词图插画及逐词试听。资源一致性不代表每项内容都做过展示/播放测试。
- [上一正式版的独立记录](release-verification-v1.5.59.md)保留；旧 APK 和历史哈希不变。
