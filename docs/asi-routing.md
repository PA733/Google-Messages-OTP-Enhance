# Pixel 上的通知复制建议由谁决定

2026-12-19 在 Pixel 11 Pro XL 上复核。系统为 Android 17（API 37），构建号 `CP4A.261205.008.B2`。Android System Intelligence（ASI）版本为 `C.10.playstore.pixel11.1033435992`（17013181），ExtServices 为 `aml_373040040`，Google 信息为 `331393100`。

**这台设备上，通知栏复制建议的主要判断发生在 ASI 负责的会话操作分类环节。** ASI 同时担任通知助理和系统文本分类器。单独请求会话操作就能重现中文样本缺少复制建议的现象，测试通知在 SystemUI 中也缺少相应的操作。

以下记录为未增强时的基线（以及旧作用域 1.1.0 的复核）。后续复核发现，八条虚构样本的系统结果标识均报告 `en_v104;en_v903;*_v0`。同一份语言配置既可能给出复制建议，也可能遗漏中文。1.1.0 在[独立进程测试](asi-extraction.md)中能生成 Android 复制建议。常驻 ASI 的通知助理和分类器运行在 PCC 进程；旧作用域未观察到模块生效，新的系统框架 / LSPlant 方案已在实机确认加载与规则就绪，详见 [PCC 实机复核与社区报告](asi-pcc.md)。

## 从来信到按钮

1. Google 信息发出通知。此前核对的[两条实际来信](notification-diagnosis.md)均已在应用内保存正确的验证码。此版本在 Android 17 上允许系统提供上下文操作。应用内部的识别结果和系统的通知建议是两次判断。
2. 系统通知管理器把通知交给获准的通知助理。实机上该角色属于 ASI。Google 的 [Pixel 帮助](https://support.google.com/pixelphone/answer/12112173?hl=zh-Hans)也将为通知添加操作按钮列为 ASI 的功能。
3. Android 17 的[参考实现](https://android.googlesource.com/platform/external/libtextclassifier/+/refs/heads/android17-release/notification/src/com/android/textclassifier/notification/SmartSuggestionsHelper.java#266)会为通知创建文本分类会话，请求建议操作。分类器可只返回 `copy` 类型及相关数据，随后由[通知助理组装可执行的操作](https://android.googlesource.com/platform/external/libtextclassifier/+/refs/heads/android17-release/notification/src/com/android/textclassifier/notification/SmartSuggestionsHelper.java#195)。这说明仅看可执行操作的创建者无法确定识别算法在哪里运行。
4. [通知管理器记录建议](https://android.googlesource.com/platform/frameworks/base/+/android17-release/services/core/java/com/android/server/notification/NotificationRecord.java#938)，把它作为[通知排名信息中的智能操作](https://developer.android.com/reference/android/service/notification/NotificationListenerService.Ranking#getSmartActions())交给 SystemUI。[SystemUI 筛选建议](https://android.googlesource.com/platform/frameworks/base/+/android17-release/packages/SystemUI/src/com/android/systemui/statusbar/policy/SmartReplyStateInflater.kt#275)时会检查应用自带的建议及是否允许系统操作，随后才生成按钮。

公开源码说明 Android 的接口、路由和参考实现。Pixel 上的服务归属、进程负载、返回结果和按钮状态由下列实测确认。没有假设 ASI 的私有实现与 AOSP 完全相同。

## 两个分类服务如何区分

实机已启用系统文本分类，服务覆盖项为空。系统指定的分类器为 `com.google.android.as`，平台默认分类器为 `com.google.android.ext.services`。两者均处于绑定状态，驻留在不同进程。ASI 的通知助理与系统文本分类器共用同一进程。两套服务都报告了动作建议模型资源，仅凭资源清单无法确定使用了哪个模型。

在没有自定义分类器的应用中，[正常创建会话](https://android.googlesource.com/platform/frameworks/base/+/android17-release/core/java/android/view/textclassifier/TextClassificationManager.java#83)使用设备的系统分类器。按 [Android 17 的服务选择规则](https://android.googlesource.com/platform/frameworks/base/+/android17-release/services/core/java/com/android/server/textclassifier/TextClassificationManagerService.java#856)，本机请求先到 ASI。指定 Android 平台默认实现会选择 ExtServices，系统分类器也有[显式委托给平台默认实现](https://android.googlesource.com/platform/frameworks/base/+/android17-release/core/java/android/service/textclassifier/TextClassifierService.java#403)的能力。

用无权限测试包仅调用公开的 [suggestConversationActions](https://developer.android.com/reference/android/view/textclassifier/TextClassifier#suggestConversationActions(android.view.textclassifier.ConversationActions.Request)) 接口，指定通知场景。每批用 96 个虚构六位数，另做了只构建请求的对照。预热后中英文交换顺序各跑两批，期间没有发布通知。

| 输入模板 | 返回复制建议 | ASI 进程累计 CPU 增量 | ExtServices 进程累计 CPU 增量 |
|---|---:|---:|---:|
| 英文 Verification code | 192 / 192 | 6.94 秒 | 0.00 秒 |
| 中文“验证码” | 0 / 192 | 0.58 秒 | 0.01 秒 |
| 英文 Order number | 0 / 96 | 2.95 秒 | 0.00 秒 |
| 只构建请求，三批合计 | 未请求分类 | 0.17 秒 | 0.00 秒 |

中英文各 192 次都有结果标识，中文的操作列表全部为空。进程 CPU 时间分辨率为 0.01 秒，包含后台活动，不能当成每次请求耗时。结果支持主要计算在 ASI 进程发生。没有证据表明这些请求主要由 ExtServices 代算，也不能排除少量委托或共享代码。

## 用同一组虚构数字控制变量

单独选取六个相同的示例数字逐项比较，交替正序与逆序。每次分别调用语言检测和操作建议接口。表中 `N` 代表六位数字。

| 文本模板 | 语言检测首选 | 复制建议 |
|---|---|---:|
| `Verification code: N` | 英文 | 6 / 6 |
| `Verification code： N` | 英文 | 0 / 6 |
| `验证码: N` | 中文 | 0 / 6 |
| `验证码： N` | 中文 | 0 / 6 |
| `【演示】Verification code: N` | 中文 | 6 / 6 |
| `【演示】验证码: N` | 中文 | 0 / 6 |
| `【演示】Verification code: N。有效期为五分钟。` | 中文 | 0 / 6 |
| `验证码: N. This is a demo message. Do not share this number with anyone.` | 英文 | 0 / 6 |

每行六次的首选语言一致。被识别为中文的文本也能获得复制建议，英文文本也可能没有。半角和全角冒号在纯英文模板上的差异没有普遍适用于所有混排模板。公开语言检测和生成建议可能采用不同的语言判断，无法据此断定有固定的中文禁用开关。

## 从系统建议到实际按钮

另一临时包只申请发布通知权限。它不直接请求分类，不附带任何应用操作。每条静默通知单独发布、自动过期。按测试包及通知编号检查 SystemUI 展开视图，每条在两个时间点的操作数一致。另在屏幕点亮后核对测试通知的可见按钮。

| 通知 | 允许系统操作 | 展开视图中的智能操作 | 亮屏时看到以示例数字为标题的按钮 |
|---|---|---:|---|
| 英文短句 | 是 | 1 | 是 |
| 中文短句，使用同样的数字和半角冒号 | 是 | 0 | 否 |
| 相同英文短句 | 否 | 0 | 否 |
| 英文完整句子 | 是 | 1 | 是 |
| 带签名和有效期的中文句子 | 是 | 0 | 未单独核对屏幕 |

亮屏对照中四条测试通知的正文都可见。两条英文正例各有一个可点击按钮，标题就是示例数字。测试未点击按钮，未验证剪贴板写入。以上测试验证的是新发的虚构会话通知，不能还原两条历史短信当时的屏幕。

## 含敏感内容和建议复制是两种信号

[Android 17 参考通知助理](https://android.googlesource.com/platform/packages/modules/ExtServices/+/refs/heads/android17-release/java/src/android/ext/services/notification/Assistant.java#174)把 OTP 敏感内容检测和操作建议分开处理。前者在相应条件下选用平台默认分类器，结果用于[保护敏感内容](https://android.googlesource.com/platform/frameworks/base/+/android17-release/core/java/android/service/notification/Adjustment.java#161)。后者产生智能操作。上述五条通知在采样时的敏感标记均为假，英文正例仍产生了按钮。测试包并非默认短信应用，这个对照无法确定真实来信会如何被标记。

本轮未读取实际短信，没有修改系统分类器、ASI、Google 信息、GMS、GSF 或 LSPosed 作用域。临时包及其通知已移除。早期服务和语言设置对照见 [ASI 初步核对](asi-check.md)。
