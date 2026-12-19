# OTPHelper 验证码插件

本项目为 **Messages OTP Enhance** 提供可选的 OTPHelper 识别规则。它是独立的 Android 应用，可单独构建、更新和卸载，采用 [AGPL-3.0-only](LICENSE) 许可。

## 使用

1. 安装插件和 Messages OTP Enhance。只需为 Google 信息启用主模块。
2. 在主模块的验证码设置页选择 **OTPHelper**。首次选择时，主模块向插件请求词表。选择其他方式即可切换回来。
3. 更新插件后，重新选择 **OTPHelper** 可获取新版规则。主模块保留上次选择的规则副本。如果准备卸载插件并停用这些规则，先切换到其他选项。

插件不显示单独的启动图标，不需要加入 LSPosed 作用域，也不申请任何 Android 权限。它只提供随 APK 打包的公开词表，不接收短信、号码或验证码，不访问通知、剪贴板和网络。

## 与上游的关系

规则源自 [jd1378/otphelper 1.20.7](https://github.com/jd1378/otphelper/tree/a40b8af8adf6cef7d5c53a3279d9e23757f5083e) 的多语言短语、忽略项和货币标识。详见 [来源和修改记录](NOTICE.md)。实现选取了适合主模块的规则，补充了中文、波斯语、波兰语、芬兰语等模板，并排除“发票验证码”和“發票驗證碼”。主模块保留 Google 信息的原生回退逻辑，插件排除项只作用于插件提供的规则。

本项目没有引入上游的整套 Kotlin 解析器或自动复制行为。对于电子邮箱、混合字母数字、货币和本地数字字符等输入，两者结果可能不同。应用名和服务说明提供 21 种语言版本，各语言环境使用相同的多语言词表。

## 构建与检查

使用 JDK 17 或 21、Android SDK 37 和项目自带的 Gradle Wrapper。支持的最低 Android API 为 32，目标 API 为 37。

```sh
./gradlew test lintRelease assembleRelease
```

发布构建产物为 `app/build/outputs/apk/release/app-release-unsigned.apk`，安装前需要签名。测试检查词表格式、关键词、排除项和权限声明。构建会把完整的 `LICENSE` 和 `NOTICE.md` 复制到 APK 的 `assets/` 目录。

## IPC 约定

| 项目 | 值 |
|---|---|
| 包名 | `com.ypemc.messagesotpenhance.otphelper` |
| 绑定服务 | `com.ypemc.messagesotpenhance.otphelper/.RulesService` |
| Action | `com.ypemc.messagesotpenhance.action.LANGUAGE_RULES` |
| 请求 | Android Messenger，`what=1`，`arg1=1`，`replyTo` 为客户端的 Messenger |
| 响应 | `what=2`，`arg1=1`，`Bundle` 的 `profile` 字符串为整份词表 |

服务允许任何客户端显式绑定。对格式有效的请求，它总是返回同一份公开配置。请求不含待识别文本。服务忽略未知版本、未知请求类型以及缺少回信地址的请求。

[词表文件](app/src/main/res/raw/otphelper.txt) 使用 UTF-8、LF 换行。首行为 `otp-language/1`，后续每行用一个制表符分隔字段名和字面量。协议上限是 128 条记录、8192 个字符，每个短语最长 48 个字符。此版本已用满 128 条，新增短语时需相应替换或合并已有条目。主模块负责把这些字面量转换成可供 Google 信息使用的规则。

| 字段 | 作用 |
|---|---|
| `word` | 要求词边界的关键词 |
| `inline` | 允许紧贴其他文字的关键词，适用于中文等 |
| `join` | 关键词和后续数字之间可出现的连接词 |
| `reverse` | 数字在前时可出现的连接词 |
| `ignore` | 跳过包含相应短语的候选内容 |
| `currency` | 排除数字后带指定货币单位的候选项 |
