# Android System Intelligence 的通知复制建议

2026-12-19，Pixel 11 Pro XL，Android 17（API 37）。检查对象为 Android System Intelligence（ASI），包名 `com.google.android.as`，版本 `C.10.playstore.pixel11.1033435992`，版本号 17013181。

**后续的[完整链路复核](asi-routing.md)支持 ASI 承担本机通知复制建议的主要判断。** 下文保留初步对照和当时的证据范围。检查没有修改作用域、系统服务、手机现有应用的权限或已安装的模块。

## 设备上由谁提供建议

系统同时安装了 ASI 和 ExtServices。通知管理器显示 ASI 是当前用户获准并绑定的通知助理。文本分类管理器将 ASI 列为系统文本分类服务，ExtServices 列为默认分类服务。设备没有配置额外的分类服务覆盖项。ASI 安装包中提供了通知复制验证码的英文、简体中文和繁体中文文案。按钮的翻译无法证明能识别相应语言的短信。

[Google 的 Pixel 帮助](https://support.google.com/pixelphone/answer/12112173?hl=zh-Hans)将为通知添加操作按钮列为 ASI 的功能。[Android 的通知 API](https://developer.android.com/reference/android/app/Notification.Builder#setAllowSystemGeneratedContextualActions(boolean))允许应用决定是否接受系统提供的上下文操作。

## 两组隔离对照

第一组仅使用无权限测试应用调用公开的文本分类接口，指定通知场景，没有发布通知。三种英文模板（`Verification code`、`Your verification code is`、`OTP:`）均返回 `copy` 类型。两种中文模板和一条中英文混排样例均未返回 `copy`。返回值中没有附带可执行复制动作的创建者信息，所以不能仅用这一组认定哪个包生成了最终按钮。

第二组仅发布本地、静默、自动过期的会话样式通知。测试包只申请了发布通知的权限，没有自带复制按钮，也没有调用分类接口。使用虚构文本和不同的六位示例数字，顺序观察归属 ASI 的复制验证码待执行操作数量。

| 通知内容概述 | 是否允许系统操作 | 数量变化 |
|---|---|---|
| 英文验证码句子，对照组 | 否 | 3 → 4 |
| 中文“验证码”加半角冒号 | 是 | 4 → 4 |
| 英文“Verification code”加半角冒号 | 是 | 4 → 5 |
| 中文签名、验证码及有效期 | 是 | 5 → 5 |
| 英文完整验证码句子 | 是 | 5 → 6 |

这是 ASI 名下待执行操作数量的变化，属于间接证据。系统可能回收、复用这些对象，其他通知也可能影响计数。包括关闭系统操作的英文对照在内，英文通知期间都出现了新增记录，中文期间没有。**动作的创建和通知栏最终显示是两件事**，表中计数不能用作用户看到按钮的证明。没有读取或点击任何真实验证码。

早期较长的测试被设备后台管理终止，表格只采用完整跑完的分离测试。临时测试包和通知均已移除。

## 中文检测和复制建议的区别

这台 Pixel 的系统语言列表包含英语（美国）和简体中文（中国）。ASI 的安装清单没有声明 `android:localeConfig`，系统查询也没有返回动态覆盖的语言列表或单独设置的 ASI 语言。Android 的[按应用语言设置](https://developer.android.com/guide/topics/resources/app-languages?hl=zh-cn)控制应用语言。Google 的[通知设置说明](https://support.google.com/pixelphone/answer/16691280?hl=zh-Hans)介绍了增强型通知、摘要和整理工具，未找到向 ASI 导入验证码规则或安装专用中文验证码语言包的公开入口。

用一个无权限的临时测试应用，在同一个通知分类会话中分别调用 [detectLanguage 和 suggestConversationActions](https://developer.android.com/reference/android/view/textclassifier/TextClassifier)。7 条虚构文本分别在英语、简体中文、简体中文加中文 LocaleSpan 三种条件下测试，共 21 次。这里只切换了临时进程的语言，未更改手机、Google 信息或 ASI 的语言设置。测试没有发布通知。

| 输入类型 | 语言检测结果 | 获得复制建议的次数 |
|---|---|---:|
| 两条英文验证码，长句及短句 | 英文 | 6 / 6 |
| 四条中文验证码，含简繁体、签名和半角冒号 | 中文 | 0 / 12 |
| 一条中文订单号 | 中文 | 0 / 3 |

这些样本中，语言检测成功和生成复制建议是两个不同的结果。给文本附加语言信息仍然没有触发中文复制建议。这些对照无法判定 ASI 内部究竟使用模型、固定模板还是其他条件，也不等于改变了系统服务自身的语言。

## 对当前模块的影响

当前模块只在 Google 信息的主进程和同包 RCS 进程生效。对照 ASI 安装包的 5 个 DEX 文件，没有找到 Google 信息的验证码规则配置键，当前规则加载器用到的 6 个字符串特征也均未匹配。现有引擎无法直接复用到 ASI。这一结果不排除 ASI 有自己的模型或其他内部实现。

这项匹配结果仅能说明两套实现的差别。后续另用公开的分类接口和静默测试通知，直接核对了建议返回值及[展开通知里显示的按钮](asi-routing.md#从系统建议到实际按钮)。
