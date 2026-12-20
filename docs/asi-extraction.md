# ASI 中的验证码识别

2026-12-19，Messages OTP Enhance 1.1.0。测试设备为 Pixel 11 Pro XL，Android 17（API 37），ASI `C.10.playstore.pixel11.1033435992`（17013181），ExtServices `aml_373040040`。

**设计上保留 Pixel 原有的通知路径，只补充会话分类器中的验证码识别。** 原有模型未覆盖一些常见的中文模板。适配器和规则就绪后，系统继续先行判断。只在缺少复制建议且允许添加时，使用所选词表进行第二次识别。2026-12-20 的[常驻进程复核](asi-pcc.md)已在实测 PCC 进程确认 system_server 挂载、LSPlant 4 个 Hook、模型通道和规则加载；真实来信通知按钮仍需单独验收。

## 为什么添加规则能解决问题

[Android 文本分类器说明](https://source.android.com/docs/core/display/textclassifier)将语言检测与会话建议分为两项能力。下面是对[早期对照](asi-routing.md)的补充。

1. **在用模型。** 一个无权限、无界面的临时测试包使用公开的通知场景会话接口，发送 8 个虚构文本。所有返回标识中的模型段均为 `en_v104;en_v903;*_v0`，分别对应本版 ASI 记录的操作模型、标注模型、语言模型。只有两条半角冒号英文短句或自然英文句子返回了复制建议。中文、全角冒号、长混排和订单号对照均没有。临时包已卸载。标识格式属于此版实现，Android 没有承诺它会保持稳定。
2. **资源来源。** 设备的分类服务列出了 [v104/en-us 资源清单](https://www.gstatic.com/matchmaker/tclib_models/actions/v104/en-us/superpacks_manifest.zip)。按清单取得的 `en.model` 标记语言为 `en`。ExtServices 的 APK 还自带 `textclassifier/actions_suggestions.universal.model`，版本 103，语言为 `*`。ASI 有读取后者作为备用资源的代码。两份模型都是标识为 `TC3A` 的 FlatBuffer。模块运行时只读取设备已有的 v103 资源，不下载或替换系统模型。
3. **提取逻辑。** [ActionsModel 的定义](https://android.googlesource.com/platform/external/libtextclassifier/+/refs/heads/android17-release/native/actions/actions_model.fbs#539)同时支持实体标注、语法、模型和正则。两份样本都有 `otp_code` 到 `copy` 的映射，也都含有三条提供该建议的正则，使用第一捕获组。检查这三条规则没有发现中文关键词。仅凭字符串不能确定某次命中来自哪一条规则。
4. **语言条件。** Android 17 的[参考实现](https://android.googlesource.com/platform/external/libtextclassifier/+/refs/heads/android17-release/native/actions/actions-suggestions.cc#1340)先处理标注和语法，再检查语言等条件，之后才运行部分推断和[末条消息正则](https://android.googlesource.com/platform/external/libtextclassifier/+/refs/heads/android17-release/native/actions/regex-actions.cc#193)。这解释了为什么“识别为中文”和“产生复制建议”不能直接画等号。

在独立 ART 进程中，只加载 ASI 本机分类库和指定的操作模型，分别固定传入英语、中文标签。没有加载标注模型，未更改设备语言。下表仅比较是否存在正确的复制建议。每格按英语标签、中文标签的顺序记录。N 是同一组虚构数字。

| 测试输入 | v104 英语模型 | v103 通用模型 | 1.1.0 的 2FHey 补充规则 |
|---|---|---|---|
| `Verification code: N` | 有 / 无 | 有 / 有 | 有 |
| `Verification code：N` | 无 / 无 | 无 / 无 | 有 |
| `验证码：N` | 无 / 无 | 无 / 无 | 有 |
| `订单号：N` | 无 / 无 | 无 / 无 | 无 |

补充规则使用自己的固定语言标签，表中只列该设置的结果。**把语言标成英语仍不能使中文关键词命中。** v103 的通用语言范围也不足以填补这个缺口。上述实验隔离了操作模型的行为，不能代表完整系统在所有语言下的效果。

## 复用哪些现成实现

- **建议生成**由 ASI 自己的 TC3 分类库完成。没有找到可以直接导入 ASI 的公开中文规则插件。项目使用 [FlatBuffers](https://github.com/google/flatbuffers) 读取已校验的静态资源，复用系统的复制动作定义、实体字段、模型资源和输出格式。Google 信息原来的 protobuf 语法不能直接交给这个加载器。
- **词表**来自项目已有的 [2FHey 适配规则](../app/src/main/java/com/ypemc/messagesotpenhance/Languages.java)或 [OTPHelper 插件](../otphelper-plugin/README.md)保存的静态配置。两个包的选择共用一份偏好。Google 信息把扩展表放在原表之前，ASI 则保留系统优先。ASI 从不绑定插件或把消息交给插件。选择 Google 信息原生模式会暂停通知增强。
- **分段数字和重叠规则**交给 TC3 处理。只有明确的三位加三位模板可以捕获分隔符。[原生归一化](https://android.googlesource.com/platform/external/libtextclassifier/+/refs/heads/android17-release/native/utils/normalization.fbs)去掉空格和连字符，不改变字母大小写。补充模型使用[原生去重](https://android.googlesource.com/platform/external/libtextclassifier/+/refs/heads/android17-release/native/actions/ranker.cc#255)，避免“验证码（OTP）”等模板对同一段数字重复建议。若补充分类结果仍有多个候选，保留系统原样。

## 生效范围与回退

- [AsiHooks](../app/src/main/java/com/ypemc/messagesotpenhance/AsiHooks.java) 限定 Android 17（API 37）主用户，不限定 ASI 版本号。只启用系统框架时，设置页还会检查是否安装了 ASI，再允许选择识别规则。
- [PccModelBridge](../app/src/main/java/com/ypemc/messagesotpenhance/PccModelBridge.java) 直接使用当前识别规则。未保存选择时使用 2FHey，选择原生规则时仅保留系统建议。切回 2FHey 或有效的插件词表后自动恢复。旧版的通知偏好不再参与判断，无需打开设置页。
- 系统框架在 [ASI 的 PCC 进程绑定时](asi-pcc.md)挂载模块。[AsiLocator](../app/src/main/java/com/ypemc/messagesotpenhance/AsiLocator.java) 检查基础 APK 中是否包含分类库，并用 DexKit 根据方法签名、字段类型和字符串特征查找唯一匹配。[AsiHost](../app/src/main/java/com/ypemc/messagesotpenhance/AsiHost.java) 再核对运行时类型。缺少匹配、匹配不唯一或类型不符时，保留系统原有建议。
- [来源检查](../app/src/main/java/com/ypemc/messagesotpenhance/AsiRequestGuard.java)只观察现有调用。主用户的 Google 信息必须同时是通知所属包和实际发出包。要求是允许系统操作的消息通知，排除保密、分组摘要、常驻及自带上下文操作的通知。模块没有读短信数据库来区分 SMS 和 RCS。
- 通知助理和分类服务可能处于不同线程。只在该通知任务执行期间临时关联通知标识和请求附加信息的对象身份。要求系统报告的调用包为 ASI、场景为通知、请求允许复制。未知来源、重叠更新、过期、重复消费或任一校验失败都沿用原结果。通知任务结束时清理关联，不记入日志。
- [AsiHooks](../app/src/main/java/com/ypemc/messagesotpenhance/AsiHooks.java) 原样放行通知任务和系统分类请求。只有会话分类结果可以追加一项建议。已有复制、建议名额已满、没有有效结果标识或分类器报告敏感时跳过。保留原建议对象、顺序和结果标识。通知本身的敏感标记、应用选择、锁屏策略和最终显示仍由原系统处理。
- [AsiModel](../app/src/main/java/com/ypemc/messagesotpenhance/AsiModel.java) 只处理模型数据。后台通过内存文件加载独立的规则模型。切换设置先使旧请求失效，直到新模型准备好才启用。模型校验、加载、设置读取或补充推断失败时保留原结果。原始会话作为不透明参数交回宿主，模块不访问正文、发件人、建议中的验证码值或剪贴板。

## 实测范围

[复核工具](../tools/asi/README.md)在手机的独立进程加载真实 ASI APK、原生库、设备内置模型和本次构建的模块。模拟框架分发及通知来源，构造空的系统建议作为提取对照。另行测试已有操作的情况。只有测试代码比较虚构值。下表两组用例有重叠，不能相加推算真实准确率。

| 虚构样本 | 2FHey 返回预期结果 | OTPHelper 返回预期结果 |
|---|---:|---:|
| [35 种模板](asi-template-results.csv)中的 33 种验证码格式，每种 6 个数字 | 198 / 198 | 198 / 198 |
| 其中首选语言为中文，含混排 | 120 / 120 | 120 / 120 |
| 其中两种订单号格式，无建议 | 12 / 12 | 12 / 12 |
| [项目语言样本](../app/src/test/resources/languages.tsv)中的正例 | 57 / 57 | 41 / 57 |
| 其中简繁中文 | 30 / 30 | 19 / 30 |
| 语言样本中的反例，无建议 | 30 / 30 | 30 / 30 |

另用 ASI 自带的转换器分别检验两套规则。虚构中文请求均返回一个 Android `ConversationAction`，类型为 `copy`，附带的示例值完整。还验证了关闭、切换、损坏词表、已有复制、保留回复、名额限制、敏感结果、错误来源、其他资料及关闭系统操作等情况。**这组隔离测试只覆盖分类结果和模块回调。** 实际通知表现见后续的 [PCC 进程复核](asi-pcc.md)，原系统按钮的历史对照见[通知链路](asi-routing.md)。

## 如何维护

1. **新增短信格式**先在 `languages.tsv` 加虚构正例和相邻反例，再调整所选词表。每条规则只留一个捕获组。用带签名、有效期、金额和订单号的文本核对，既要判断是否出现建议，也要比较完整的示例值。保持原生和插件两种选择的区别。
2. **ASI APK 更新**先用[结构检查](../tools/asi/README.md)复核 DexKit 定位。完整回归测试会直接调用特定版本的混淆类，运行前需核对测试所用的类名、方法、APK 和分类库。另行复核通知来源、请求附加信息能否原样传到分类器、敏感标记、类型及结果构造。
3. **模型更新**分别记录系统结果标识、ASI 下载模型和 ExtServices 备用模型。v104 下载模型独立更新时，先重跑原生对照。备用模型变化时，先复核 TC3A 格式、动作定义、实体映射、归一化和去重，再更新指纹。未知格式保持关闭，不向系统目录写文件。
4. **发布验收**需要另行在授权的测试设备确认真实 LSPosed 加载、Google 信息新来信和亮屏后的按钮。检查未授权来源、关闭系统建议、锁屏和工作资料。即使所有离线测试通过，也不能将其写成已完成界面验收。
