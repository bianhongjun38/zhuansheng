# 专升本 Android · 学习体验重构

本分支以 1.5.58 的 Android 源码和资源为基线，在原生 Java 应用中重做学习流程与界面。学习计划、专升本词汇、雅思词图、词汇塔、数学工具、紫微斗数及本地备份均沿用现有数据来源。

## 上手路径

| 想做什么 | 从哪里开始 |
| --- | --- |
| 学今天的任务 | 「今日」→「开始学习」。任务卡可打开教材、做题、计时和标记完成。「每日必背」可展开看答案。全部完成后在页底确认学习日。 |
| 查看或补做某天 | 「计划」→「选择日期」或「待补做」。查看某天后，可用「回到今日」回到当前安排。 |
| 巩固易错内容 | 在到期复习中选择「查看答案与自评」。选「记不住」后，可在「错题」查看章节重点。真题错答和英语错词可在同页重练。 |
| 背词和查公式 | 「今日」的英语词汇卡可背新词、复习旧词并按对应词批练习。「学习工具」可直达教材、函数图像和公式表。 |
| 打开其他模块 | 底栏可打开「雅思」和「词汇塔」。「我的」提供学习进度、账号、备份、更新检查和紫微斗数。 |

## 构建独立预览

需要 Python 3、JDK 17、Android SDK Platform 34 和 Build Tools 34.0.0。可用 `JAVA_HOME` 和 `ANDROID_SDK_ROOT` 指定工具路径。完整版需要 Word Atlas 的构建产物 `dist`，其中包含词库、插画和音频。

```sh
python build_preview.py --atlas-dist /path/to/word-atlas/dist
python verify_preview.py --atlas-dist /path/to/word-atlas/dist
adb install -r tmp/preview/zhuansheng-preview-v1.5.58.apk
```

以上命令用于**重新构建成功后**的默认全量 APK；若已有本轮本地验收包，应使用 `tmp/preview/zhuansheng-preview-v1.5.58-final.apk`，现存较早的无后缀 APK 不是本轮最终验收包。带 `-final` 的文件是已交付的本地产物，不是默认构建输出，也未提交至仓库。可显式选择它进行验证与安装：

```sh
python verify_preview.py --apk tmp/preview/zhuansheng-preview-v1.5.58-final.apk --atlas-dist /path/to/word-atlas/dist
adb install -r tmp/preview/zhuansheng-preview-v1.5.58-final.apk
```

也可以用 `IELTS_ATLAS_DIST` 指定资源目录。快速验证原生页面时，可运行 `python build_preview.py --without-atlas`，生成带 `-without-atlas` 后缀的 APK。

预览应用名为「专升本·预览」，包名为 `com.zsb.plan.preview`。它以本地预览密钥签名，可与正式版同时安装，使用独立的本地存档，应用内更新已停用。账号登录与云同步沿用项目服务。APK 和预览密钥都留在本机的 `tmp/preview/`。

## 验证

1. 在安卓设备上打开预览版，开始并停止一次任务计时。切换页签后回来确认计时记录，标记任务完成并核对首页进度。
2. 用计划筛选和日期选择查看学习日，从到期复习自评「记不住」并在错题库检查该项目。答错一道真题后，进入「错题」重练，答对后核对该题已移出。完成当日项目后验证确认及撤销。
3. 打开教材、词汇塔、雅思词图、数学工具和紫微斗数。用完整预览包在断网时验证词库、插画和发音。
4. 在「我的」导出预览进度再导入，核对勾选及计时。Windows 上可额外用 `test\game\run.bat` 运行词汇塔 JVM 测试，脚本需要 JDK 17 和 JSON Java 依赖。
