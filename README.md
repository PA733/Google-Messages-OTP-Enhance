# Messages OTP Enhance · 信息验证码增强

为 Google 信息增加多语言验证码规则。1.1.0 加入实验性的通知验证码识别。应用内按钮由 Google 信息提供，通知按钮由 Android 提供。模块不会自动复制、填充或转发验证码。

## 使用

1. 安装主模块，在 LSPosed 中为 **Google 信息** 启用模块。首次启用或升级模块后重新启动 Google 信息。只需应用内识别时，保留这一个作用域即可。
2. 打开“信息验证码增强”，或通过 LSPosed 的模块设置进入。选择一种识别方式。切换从下一次识别开始生效，无需重启，不会重新扫描旧短信。
3. 如需 OTPHelper，再安装 `OTPHelperPlugin.apk`，返回设置页选择 **OTPHelper**。插件没有独立启动器，不需要 LSPosed 作用域。更新插件后再次点选它，即可刷新规则。

| 选项 | Google 信息应用内的行为 |
|---|---|
| **2FHey**（默认） | 优先使用按 2FHey 词表适配的规则和扩展的中文、多语言模板。没有命中时继续尝试 Google 原有规则。 |
| **Google 信息** | 只使用应用原本的验证码规则，原始配置不作任何改动。 |
| **OTPHelper** | 使用独立插件提供的词表和匹配方向，再回退到 Google 原有规则。插件只在用户选择它时提供词表。 |

## 可选的通知复制建议

**默认关闭。** 在 LSPosed 中额外勾选 **系统框架 / System Framework**（作用域名 `system`），重启手机。在模块设置中选择 **2FHey** 或 **OTPHelper**，打开 **在 Google 信息通知中补充复制建议**。无需勾选 SystemUI、ExtServices 或 ASI（`com.google.android.as`）。

系统先照常识别。没有复制建议且仍有位置时，才会尝试所选规则。关闭开关不影响应用内识别。选择 **Google 信息** 会暂停补充识别，切回扩展规则时恢复此前的开关选择。若只为系统框架启用模块，应用内仍使用原有规则，设置页将原生选项显示为 **仅使用系统原有建议**。通知助理启动时，模块会在后台提前加载规则。准备期间收到的通知仍沿用系统结果。安装、更新模块或更换签名后请**完整重启手机**。仅重启 zygote 时 LSPosed 设置服务可能尚未绑定，通知增强开关会暂时不可用。

通知增强需要 Android 17（API 37）主用户环境和 Android System Intelligence（ASI）。**开关不限定 ASI 版本号。** 每次 ASI 的 PCC 进程启动时，模块使用 DexKit 查找所需的类和方法。如果找不到唯一匹配、运行时类型不符或模型加载失败，通知仍使用系统原有建议。增强只面向 Google 信息发出的合格消息通知，同包的 RCS 消息也可能符合条件。

[独立测试](tools/asi/README.md)中，ASI `17013181` 和出厂版 `16912473` 均通过结构检查。完整的虚构样本测试使用 `17013181` 和 ExtServices 内置的 v103 模型。2026-12-20 的并排测试包已在 Pixel 11 Pro XL / Android 17 / LSPosed 2.2.3 上完成 system_server → PCC 挂载、LSPlant 初始化、4 个方法 Hook 和规则模型加载（日志见 [PCC 实机复核](docs/asi-pcc.md)）。真实来信在通知栏的按钮显示仍需另行确认。

Google 信息会话列表中的快捷按钮另有未读和最近两小时等条件。参见[两条实际来信复核](docs/notification-diagnosis.md)、[设备分析](Google-Messages-OTP.md)及 [Google 信息帮助](https://support.google.com/messages/answer/6089066?hl=zh-Hans)。

## 设计与隐私

- 主模块包名为 `com.ypemc.messagesotpenhance`。静态作用域包含 Google 信息（`com.google.android.apps.messaging`，主进程及同包 RCS 进程）和系统框架（`system`）；ASI 的 PCC 进程由 system_server 在绑定时挂载模块，不再直接勾选 ASI 作用域。插件包名为 `com.ypemc.messagesotpenhance.otphelper`。
- [DexKit](https://github.com/LuckyPray/DexKit) 通过配置方法签名、规则刷新日志和解析标识定位加载器。启动时缓存一次定位结果，安装路径、文件信息或 DEX 校验值改变时重新查找。找不到唯一匹配时保留原生行为。
- Google 信息的唯一拦截点接收语言规则配置。模块在内存中把新增规则放在原始表之前，不写 Google 信息的偏好设置或消息数据库。遇到空配置、无法识别的结构或异常的插件选项时保留原生配置。模块会在目标应用的代码缓存中保存方法定位信息。
- ASI 仍使用原来的通知和分类服务。system_server 在 ASI PCC 进程绑定时用 `splitSourceDirs` 挂载模块，PCC 进程从模块 APK 原地加载独立的 LSPlant 完成方法拦截；配置和编译好的规则模型由 system_server 的匿名 Binder 提供。模块在处理期间核对通知来源、用户、允许的操作和请求标识，只把附加规则交给 ASI 自身的文本分类库。模块不读取通知正文、发件人或建议中的验证码值，不创建复制操作，不变更敏感内容标记、锁屏策略和模型文件。
- [libxposed API 102](https://github.com/libxposed/api) 与 [RemotePreferences](https://github.com/libxposed/service) 传递用户选择的规则。外部插件使用 Android Messenger 通信。插件接收的请求仅含协议版本和回复地址，模块验证回复 UID、长度与词表结构。插件不能发送任意正则或可执行代码。4 秒内没有有效回复时保留此前选择。
- 两个 APK 的清单都未申请权限。模块代码会运行在获授权的宿主进程中，安装时仍应信任提供方。发布代码不读取短信库或剪贴板，不记录验证码，不访问网络。选择插件后保存一份静态词表，卸载插件也能继续用这份词表。若要停用，请切换回内置选项。
- 主模块和插件各有 21 套界面语言资源，简、繁中文分别提供。界面语言跟随系统，在 Android 13 或更新版本上可单独设置主模块语言。识别语言由所选规则决定。

## 适配范围

默认引擎参考 [2FHey](https://github.com/SoFriendly/2fhey/tree/7a340a2280ae787a40ed95f225c6b1761223d860/TwoFHey/OTPKeywords) 的固定版本，离线转换七份语言数据中的高置信词条及两条服务模板。额外覆盖中文全角分隔符、品牌名、数字在前、繁体字，以及日、韩、阿拉伯文等格式。为减少误判，没有移植会挑选任意独立数字的通用回退。未移植 Swift 客户端本身、网络更新或自动粘贴功能。

[OTPHelper 插件](otphelper-plugin/README.md) 由 [jd1378/otphelper](https://github.com/jd1378/otphelper) 的识别词表与过滤思路适配，采用 AGPL-3.0-only。它是独立 Gradle 项目，通过公开的声明式协议提供规则。没有运行上游整套 Kotlin 解析器，数字字形、邮件清洗等行为与原应用可能不同。想开发其他插件可参考[协议](otphelper-plugin/README.md#ipc-约定)。

## 构建

需要 JDK 17 或 21、Android SDK Platform 37、Build Tools 37.0.0 和 Python 3.11+。两个项目的 `minSdk` 均为 32，`targetSdk` 和 `compileSdk` 均为 37，对齐此次实测的 Google 信息。使用项目自带的 Gradle Wrapper。

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
python3 tools/import_2fhey.py --check
./gradlew test lintRelease assembleRelease
(cd otphelper-plugin && ./gradlew test lintRelease assembleRelease)
```

两个项目各自生成 `app/build/outputs/apk/release/app-release-unsigned.apk`。需要本地开发包时可执行 `./gradlew assembleDebug`。标准 Android 的[应用更新机制](https://developer.android.com/studio/publish/app-signing)会检查签名身份，本项目的正式发行包沿用原有签名。

签名后的主模块和插件分别写入 `dist/MessagesOTPEnhance.apk` 和 `dist/OTPHelperPlugin.apk`。本次主模块已更新到 1.1.0，插件仍为 1.0.0。项目签名工具使用 Build Tools 37 的 [apksigner](https://developer.android.com/tools/apksigner) 和 JDK 25。API 32–36 验证 v3，API 37 验证 v3.2 混合签名（EC 与 ML-DSA）。构建源码包不含密钥、口令或密钥谱系。

```sh
# 仅在已有匹配的签名身份时运行，口令在终端内输入。
python3 tools/hybrid_sign.py
python3 tools/hybrid_sign.py --verify
```

可用 `SIGNING_JAVA_HOME` 指定 JDK 25。基础密钥库、别名及混合密钥目录可分别用 `KEYGUARD_BASE_KEYSTORE`、`KEYGUARD_BASE_ALIAS`、`KEYGUARD_HYBRID_DIR` 指定。脚本要求混合目录下已有 `hybrid.p12`（别名 `classical`、`pqc`）以及匹配的 `classical.lineage` 和 `pqc.lineage`。脚本不会创建或替换已有密钥。

## 验证与来源

- [1.1.0 的 ASI 识别适配与实测结果](docs/asi-extraction.md)、[Android 17 PCC/LSPlant 加载链](docs/asi-pcc.md)和[独立 ART 复核工具](tools/asi/README.md)
- [1.1.0 签名与安装验证及 1.0.0 发行记录](docs/validation.md)
- [Pixel 上的通知复制建议由谁决定](docs/asi-routing.md)
- [Gboard 上的短信验证码从哪里来，为什么有复制按钮却没有填充建议](docs/gboard-autofill.md)
- [ASI 与 1.0.0 模块的兼容性评估](docs/asi-module-review.md)
- [Android System Intelligence 的初步对照及语言设置](docs/asi-check.md)
- [八版本 DexKit 定位记录、复核脚本和归档出处](tools/compat/README.md)
- [主模块的测试样本](app/src/test/resources/languages.tsv)和[此前的 48 条虚构样本](otp-test-cases.csv)
- [第三方来源](NOTICE.md)和[独立插件的许可说明](otphelper-plugin/NOTICE.md)
