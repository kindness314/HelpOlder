# 家人助手 · HelpOlder

一款给长辈使用的 Android 应用。家人可以提前设置好联系人、声音和广告防护。长辈在原来的手机桌面点头像，就能拨打电话、微信语音或微信视频。

[下载最新 APK](https://github.com/kindness314/HelpOlder/releases/latest) · [查看更新记录](https://github.com/kindness314/HelpOlder/releases) · [反馈问题](https://github.com/kindness314/HelpOlder/issues)

## 第一次使用

1. 从发布页下载 `HelpOlder-版本号.apk`，在手机上确认安装。请从本仓库下载，不要安装陌生人发来的同名文件。
2. 打开家人助手，点 **一键配置权限 → 一键检查**。检查会列出缺少的项目，可以稍后处理。点 **一键允许** 才会发起授权引导。按需选择，系统授权由本人确认。
3. 点 **添加家人**，填写称呼，选择普通电话、微信语音或微信视频。微信请填写在本机微信里能搜到的唯一好友备注，避免重名。
4. 点 **保存并添加到桌面**，在系统里确认。第一次使用时请和家人一起核对头像、联系人及通话方式。旧入口提示失效时，在助手里重新添加。

支持 Android 8.0 及以上。小米权限导航针对中文系统界面，其他品牌或系统版本可能需要手动设置。微信界面、字体、显示比例及第三方应用更新都会影响识别。无法确认目标时，请手动操作。

## 常用功能

| 需要做什么 | 在哪里设置 | 注意事项 |
| --- | --- | --- |
| 让对白更清楚 | 声音辅助 → 媒体声音辅助、突出人声 | 先调低系统音量再试听。Android 9 起可用动态处理，具体效果取决于机型和播放应用。最高 +20 dB 是信号增益上限，实际声压受硬件限制。 |
| 通话时开免提 | 声音辅助 → 通话时使用免提 | 提高通话音量单独设置。连接耳机或助听设备时请核对实际输出。 |
| 跳过广告 | 广告防护 | 覆盖运动世界、抖音、快手、爱奇艺、哔哩哔哩、小红书、知乎、番茄小说和网易云音乐的部分界面。横幅关闭仍属试用，可能误触。 |
| 减少广告跳转 | 广告防护 → 广告跳转后 → 自动返回 | 可能尝试暂停下载、取消安装或返回原应用。按需关闭后台窗口清理。 |
| 让家人看屏幕 | 找家人帮忙 → 开始共享屏幕 | 双方需连接可互访的 Wi-Fi 或私人 VPN。查看屏幕和远程操作分别确认。 |

## 权限和隐私

- **无障碍服务**可读取界面、执行点击和滑动。微信拨号会输入好友备注，广告防护和微信识别在部分设备上会截取目标窗口，在本机处理。仅在了解并接受这些能力时开启。系统关闭服务后需本人重新开启。
- **电话和通知**分别用于直接拨号、识别通话状态和显示守护或协助通知。只用微信通话时可跳过普通电话拨号权限。通知渠道被关闭时，可在应用通知设置中恢复。
- **联系人**的照片、称呼、号码和微信备注保存在应用私有存储中。固定到桌面后，桌面程序能看到头像和名称。卸载或清除应用数据可能丢失配置。
- **远程协助**会将屏幕画面传给已确认的浏览器。请先通过电话核实家人身份，私下分享临时链接，对照手机与浏览器显示的证书 SHA-256 指纹。指纹不一致时立即退出。不要公开链接、转发端口或在共享期间打开支付、密码及隐私页面。用完点 **结束协助**。异地协助入口使用的 RustDesk 是独立应用。

提交问题时请写明系统版本、应用版本、触发步骤与预期结果。请先遮挡截图中的联系人、头像、手机号、设备标识和协助链接。

## 校验与更新

发布页同时提供 `.apk.sha256`。在 Windows PowerShell 中运行 `Get-FileHash .\HelpOlder-0.6.0.apk -Algorithm SHA256`，将结果与同版本校验文件对照。

应用包名为 `cn.helpolder.family`。官方 APK 沿用早期安装包的项目专属证书，证书名称含 `Local Debug`。请以证书 SHA-256 指纹核对签名身份。

```text
38f3658732b1bd8825c5bd807c7636a5b31b2191bd32618f47979f5b99a75289
```

如果系统提示签名冲突，请先确认旧版来源，避免为安装新版而直接卸载并丢失联系人。

## 从源码构建

在 Windows 上准备 Python 3、JDK 17 或更高版本，将 `python`、`java`、`javac`、`jar` 和 `keytool` 加入 PATH。在项目根目录运行以下命令。

```powershell
python build.py
```

首次构建会下载并校验 Android SDK 35 的平台与构建工具，输出 `build/HelpOlder-debug.apk`。已有对应 SDK 时可以运行 `python build.py --sdk "D:\Android\Sdk"`。本地调试签名只保存在本机。自行构建的 APK 通常不能覆盖安装官方版。

维护者使用 `python build.py --release` 生成版本化 APK 和校验文件。此命令要求原签名密钥并核对证书。请勿提交 `.private/`、`.android-build/`、密钥、截图或构建缓存。

## 运行本地测试

```powershell
python -B test_build.py
$tests = Get-ChildItem app/src/test/java/cn/helpolder/family/*Test.java
New-Item -ItemType Directory -Force build/rule-tests | Out-Null
javac -encoding UTF-8 -sourcepath app/src/main/java -d build/rule-tests $tests.FullName
if ($LASTEXITCODE) { throw '测试编译失败' }
foreach ($test in $tests) {
    java -ea -cp build/rule-tests "cn.helpolder.family.$($test.BaseName)"
    if ($LASTEXITCODE) { throw $test.Name }
}
```

`tests/` 还包含设备验证脚本，部分脚本会安装测试应用、调整设备设置或采集画面。请先阅读对应脚本的要求，只在专用测试环境中运行。

`tools/train_close.py` 和 `tools/CloseBenchmark.java` 用于离线评估关闭按钮识别，模型权重不随 APK 分发。训练脚本标明了 [Material Design Icons](https://github.com/google/material-design-icons) 和 [vlm-bench](https://github.com/madeye/vlm-bench) 的来源与版本。
