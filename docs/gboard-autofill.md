# Gboard 上的短信验证码从哪里来

**Gboard 可以在键盘上显示短信验证码填充建议。当前模块只增强 Google 信息应用内和通知中的复制建议，没有接入自动填充。** 本机的 Google Play 服务能提供“自动填充动态密码 / 来自短信”这类候选。它的通用短信候选规则也能匹配中文短信。

2026-12-20 在 Pixel 11 Pro XL（Android 17，`CP4A.261205.008.B2`，主用户）上只读核对。默认输入法是 Gboard 18.8.4 beta（176125102），默认自动填充服务是 **Keyguard 3.11.0**。其他版本为 Google Play 服务 26.46.33、Android System Intelligence（ASI）17013181、Google 信息 331393100 和本模块 1.1.0。

## 先看候选出现前做了什么

| 看到的现象 | 对应的处理路径 | 本模块的作用 |
|---|---|---|
| 在 Google 信息会话或通知里看到“复制” | Google 信息生成消息标记，或系统为通知生成操作 | 分别由应用内规则和可选的通知增强覆盖 |
| 点过“复制”，键盘上方出现一串数字 | Gboard 的剪贴板粘贴建议 | 可以让前一步更容易复制，模块不会自动复制 |
| 没有复制，点进验证码输入框后出现“来自短信” | 自动填充服务可提供候选，Android 可将它显示在键盘上或输入框附近 | 未参与 |
| 登录应用自行填好验证码，或弹窗请求读取一条短信 | 应用可能使用 [SMS Retriever 或 SMS User Consent](https://developers.google.com/identity/sms-retriever/choose-an-api) | 未参与 |

## 键盘和自动填充服务各做什么

**Gboard** 的 `LatinIME` 声明了 `supportsInlineSuggestions=true`，系统的 `ime list` 也报告 `mInlineSuggestionsEnabled=true`。键盘通过 `ihw.onCreateInlineSuggestionsRequest` 提交展示要求，通过 `afak.onInlineSuggestionsResponse` 接收结果，`mmg.z` 最终调用 `InlineSuggestion.inflate` 展示建议。这符合 [Android 内嵌自动填充流程](https://developer.android.com/identity/autofill/ime-autofill?hl=zh-cn)。

Gboard 另有 `AutoPasteSuggestionHelper` 处理剪贴板。检查主包及四个已安装分包，未发现读取或接收短信的权限声明、向 Google 请求短信验证码的调用或英文短信专用开关。主包代码中出现的 `READ_SMS` 只是权限名映射。

**Google Play 服务** 的 `bbkw.a` 使用 `autofill_sms_prompt` 和 `autofill_sms_subtext` 生成 “Autofill code / from messages” 提示，同时有普通视图和键盘内嵌视图两种形式。`SmsOtpCodeAutofill__inline_presentation_support_enabled` 控制该提示能否使用内嵌形式。安装包中这项配置的回退值为关，实际下发值未核实。它与用户授权自动填充服务获取短信验证码的开关是两件事。

**本机的 Keyguard** 支持内嵌建议。`e02.a` 将 [`smsOTPCode` 输入框提示](https://developer.android.com/reference/androidx/autofill/HintConstants#AUTOFILL_HINT_SMS_OTP)归入 `OTP`，`w.c` 又将这个类别映射成 `APP_OTP`。在这个版本的安装包中未发现 `SmsCodeAutofill` 客户端或 `SMS_CODE_RETRIEVED` 结果处理。识别出验证码输入框，不能证明它会从短信取码。Google 的 [SMS Code Autofill 接口](https://developers.google.com/android/reference/com/google/android/gms/auth/api/phone/SmsCodeAutofillClient)要求当前用户指定的自动填充服务发起请求。即使允许短信取码，仍需要该服务主动调用接口。

## 英文与中文的差别

在该版本 Google Play 服务中，通用自动填充的 `AutofillRequestHandler` 使用 `OtpMessageDetector`（`arxa.a`）查找候选。它处理短信正文，无需 Google 信息的 OTP 标记。匹配依据是字符、长度和边界，未要求英文关键词。默认浏览器另有 `WebOtpMessageDetector`，不能用通用检测器的结果预测网页表现。

从安装包读取通用检测器的正则，按原方法的 `find()` 和第 2 捕获组，在本地 JDK 21 上对[仓库的 48 条虚构短信](../otp-test-cases.csv)复算。`en_US` 和 `zh_CN` 结果逐条相同。下表的 Google 信息列来自[此前在同机测试的原生缓存规则](../Google-Messages-OTP.md)，不含模块扩展。

| 虚构短信 | Google 信息原生标记 | Google Play 服务的首个候选 |
|---|---|---|
| `Verification code: 314159` | 有 | `314159` |
| `验证码: 314159` | 无 | `314159` |
| `验证码：314159` | 无 | `314159` |
| `【示例】您的登录验证码为314159，5分钟内有效，请勿泄露。` | 无 | `314159` |
| `Your verification code is ３１４１５９.` | 无 | 无 |
| `Your order number is 314159.` | 无 | `314159` |

48 条中有 47 条产生候选，包括裸数字和两条订单号。第 25 条还把 `is314159` 整体当成了候选。这个计数只反映单条规则的匹配范围。输入框识别、服务授权、短信到达时间、专用验证流程和显示策略都会影响实际填充。

## 对当前项目的结论

[MessagesModule](../app/src/main/java/com/ypemc/messagesotpenhance/MessagesModule.java) 只在 Google 信息中扩展识别规则，并从系统框架加载通知增强。[AsiHost](../app/src/main/java/com/ypemc/messagesotpenhance/AsiHost.java) 核对通知来源和复制操作，[AsiRequestGuard](../app/src/main/java/com/ypemc/messagesotpenhance/AsiRequestGuard.java) 要求请求的唯一场景为 `notification`。虽然 ASI 也注册了 `AiAiAugmentedAutofillService`，该服务的填充请求不在上述范围内。仅给模块增加 Gboard 作用域不会启用短信填充。

若希望保留 Keyguard 并在**未复制**时看到短信候选，优先评估自动填充服务的短信支持和目标应用的输入框识别。给 Google 信息追加英文或中文词表都不会让 Keyguard 发起取码请求。

Google 的[设置说明](https://support.google.com/chrome/answer/142893?co=GENIE.Platform%3DAndroid&hl=zh-Hans)列出的入口是 **设置 → Google 账号 → 所有服务 → 自动填充与密码 → 通过短信发送的验证码**。其中有“在应用和网站中自动填充验证码”和“在默认浏览器中自动填充验证码”两个开关。只在网页遇到问题时，还要区分网站是否使用 [WebOTP](https://developer.chrome.com/docs/identity/web-apis/web-otp)。

本次确认了设置入口、提供方和已安装版本的代码。未读取真实短信、剪贴板或密码库，未修改设备设置，未核实两个开关的当前状态，也未用真实来信测试键盘展示。以上类名随版本可能变化，无法仅凭本次结果还原过去某次提示的来源。
