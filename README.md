# 中葡离线翻译 Android V1.1
Android 12+。Vosk 本地语音识别（巴西葡语与普通话小型模型随 APK 打包），不再使用 Android 系统 SpeechRecognizer。首次联网准备 ML Kit 文字翻译模型；之后可断网使用。轻量葡语模型识别精度有限，需真机验证。无 API Key。Actions 构建 APK。暂不含 OCR、语音播报或持久化历史。Vosk 语音模型来自 https://alphacephei.com/vosk/models ，Apache-2.0。

## V1.2 应用内更新
启动时自动检查正式 GitHub Release，并可手动检查；下载后验证包名、版本和签名，再调用安卓安装界面。正式发布需在 GitHub Actions Secrets 配置 APK_KEYSTORE_BASE64、APK_KEYSTORE_PASSWORD、APK_KEY_ALIAS、APK_KEY_PASSWORD，长期保存同一签名密钥，不得提交私钥。无密钥时仅产出调试 APK，不会发布正式更新。此前临时调试签名无法保证与正式签名一致，首次迁移可能需要卸载旧版；后续同签名可覆盖安装。正式发布使用重新签名的测试构建，尚未真机验证。

## V1.3 低延迟字幕
语音临时识别结果可直接触发本地预译（350ms 最短请求间隔），仅保留最新预译任务，最终语句优先，精确重复文本缓存，长会话记录限制。预译会变化，最终句以完整识别结果为准。延迟需真机测量，未承诺固定速度。
