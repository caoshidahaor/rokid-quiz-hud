# Rokid Quiz HUD（随身搜题）

运行在 Rokid 眼镜上的拍照问答 HUD，包名 `com.zrd.quizhud`。应用用眼镜相机拍下题目或文字，把图片与所选提示词发送到 DeepSeek 多模态接口，并将回答直接排版到绿色单色 HUD 上。

> 状态：真机实验项目。源码已适配单色 HUD 和公式绘制，但界面、按键与系统权限行为仍可能随眼镜固件变化。

## 界面截图

![随身搜题初始界面：提示词 1/6「解题」、WiFi 状态与取景框](docs/screenshots/quiz-home.png)

实机截图（480×380）：初始界面显示当前提示词、WiFi 准备度与取景框；左右滑动切换六种提示词，单击触摸板拍照提问。截图不包含 API Key 或用户问答内容。

## 功能

- 触摸板单击拍照；结果页再次单击可直接拍下一题。
- 六种提示词模式：解题、解析、答案、快速、翻译、概括；左右滑动切换。
- “答案”模式可开启思考模式；“快速”模式关闭思考、优先返回简短结果。
- 对解题类回答先显示【读到的题】，便于判断是否拍错或读错。
- 内置 `MathText` 轻量公式排版：支持 `\frac`、`\sqrt` 与常用 Unicode 数学符号。
- 显示 WiFi 是否可用；拍摄前等待无线网络就绪，失败时自动重试。
- 处理中双击可断开当前 HTTP 请求，立即返回初始界面。
- 每次回答写入应用私有目录，并可同步保存到 `/sdcard/Android/data/com.zrd.quizhud/files/records.txt`，最多保留最近 10 条；不保存题目照片。

## 仓库内容

```text
.
├─ AndroidManifest.xml
├─ build.ps1
├─ res/                          # 图标与字符串资源
└─ src/com/zrd/quizhud/
   ├─ MainActivity.java          # 界面、相机流程、设置与记录
   ├─ Cam2.java                  # Camera2 拍照
   ├─ DeepSeekApi.java           # OpenAI 兼容的 Chat Completions 请求
   ├─ HudView.java               # 单色 HUD 绘制
   └─ MathText.java              # 公式排版
```

仓库不包含 API Key、预编译 APK、调试签名密钥或用户问答记录。

## 构建

要求 Windows PowerShell、JDK 17、Android SDK（platform + build-tools）。脚本无需 Gradle，会自动探测 `ANDROID_HOME` / `ANDROID_SDK_ROOT` / `JAVA_HOME`。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
# 输出：.\QuizHUD.apk
```

与其它仓库相同：设置 `ANDROID_KEYSTORE` 等环境变量可使用自己的签名；未设置时只在 `build\debug.keystore` 生成临时调试密钥。

## 安装与配置

```powershell
adb install -r .\QuizHUD.apk
adb shell pm grant com.zrd.quizhud android.permission.CAMERA
```

应用不内置任何 API 凭据。首次使用需配置自己的 DeepSeek API Key：

```powershell
adb shell am start -n com.zrd.quizhud/.MainActivity --es apikey "<YOUR_DEEPSEEK_API_KEY>"
```

配置会写入应用私有 `SharedPreferences`。注意：通过命令行参数传递密钥可能留在终端历史或 shell 日志中，建议使用临时测试 Key、定期轮换，并避免在共享电脑上执行。

## 隐私与网络

- 题目图片、文字提示词和所选模式会发送到 `https://api.deepseek.com/chat/completions`；是否允许上传由使用者自行判断。
- 拍照上传使用的临时图片在请求结束后删除；应用只在本地保存回答文本记录。
- 源码中的 `usesCleartextTraffic="true"` 是历史调试配置；当前问答接口使用 HTTPS。若二次开发，请勿通过明文 HTTP 发送密钥或图片。
- 模型名称、接口字段与可用性由 DeepSeek 决定，可能随服务端更新而变化。

## 已知限制

- 定焦镜头在过近（约小于 25cm）时容易失焦；不同固件的最佳拍摄距离可能不同。
- 一次问答通常需要数秒，取决于网络、模型和当前模式。
- 任务型或长推导可能超过输出上限，应用会显示错误提示而非完整答案。
- 识别结果只用于学习辅助，不保证正确；请自行核对关键步骤和答案。
- 目标 SDK 较旧（28），在新 Android 版本上可能遇到存储或权限兼容问题。

## 许可

本项目自行编写的源码与资源采用 [MIT License](LICENSE)。“DeepSeek”“Rokid”等名称归各自权利人所有；API 使用受 DeepSeek 服务条款约束。
