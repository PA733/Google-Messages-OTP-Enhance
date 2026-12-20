# Messages OTP Enhance 验证记录

## 2026-12-20 设置页与通知规则回归

- 主模块 106 项单元测试通过，调试包和未签名发行包构建成功。两份 APK 均未包含旧通知偏好键、开关或配套提示，LSPosed 作用域保持不变。
- 在 Android 17 独立进程中用未签名发行包离屏渲染设置选项。21 套语言共检查 168 种组合和 84 次模拟切换，覆盖等待连接、未授权、仅系统框架、Google 信息及不同规则。渲染不写入偏好，选择内置规则只保存识别方式。
- 使用内存偏好直接检查 `PccModelBridge.rebuild`。空偏好加载 2FHey，旧通知偏好不影响所选规则，原生模式、未知选项及损坏词表均保留系统建议。[虚构通知回归](../tools/asi/README.md)通过，包含 OTPHelper 首条通知和订阅失败后的重试。

本次没有安装 APK、修改手机设置或使用真实短信。以下旧版本的开关记录只描述当时的测试包。

## 2026-12-20 PCC / LSPlant 集成验证

在 Pixel 11 Pro XL（Android 17，API 37，`CP4A.261205.008.B2`，LSPosed 2.2.3）上，使用并排安装的测试包 `com.ypemc.messagesotpenhance.pcctest` 验证了新的系统框架加载链，未覆盖正式签名 APK：

- LSPosed 作用域为 `system`，模块在 `system_server` 成功安装 attach/bind 观察点，并在 ASI PCC 进程绑定时输出 `PCC app factory prepared.`；
- PCC 进程日志确认 `PccEntryFactory` 先于 `AiaiApplication.onCreate()` 运行，`libdexkit.so`、`libotphook.so` 均直接从模块 APK 加载，LSPlant 初始化成功并 Hook 了 `AsiHooks` 的 4 个方法；
- 系统侧匿名 Binder 的模型通道成功返回模型，PCC 输出 `Model request ready.` 与 `Notification language rules ready.`；进程在手工结束 ASI 主进程后可重复完成挂载与初始化；
- `tools/asi/check.py` 通过：2FHey 198 个正例、120 个中文/混排、12 个负例；语言集 57/57；OTPHelper 198 个正例、120 个中文/混排、12 个负例、语言集 41/57；新增的 LSPlant 实例/静态 Hook、proceed 和 unhook 检查通过。

尚未在本次验证中重新确认 Google 信息真实来信的通知展开视图按钮，也未用新的发布签名覆盖设备上的 1.1.0 正式包。详细链路和日志依据见 [Android 17 上 ASI 的 PCC 进程与模块加载](asi-pcc.md)。

## 1.1.0 构建、签名与安装验证

2026-12-19，主模块 versionCode 2。下表三份 APK 分别运行了 [ASI 独立进程检查](../tools/asi/README.md)，包含两套词表、切换、负例与 Android 操作对象转换。正式包复用同一探针，运行前替换临时目录里的未签名 APK 并验签。详见[分组数据和未验证范围](asi-extraction.md)。三份 APK 都通过 16 KiB 对齐检查，权限清单为空，作用域只有 Google 信息和 ASI。

| 产物 | SHA-256 |
|---|---|
| 已安装的正式签名 APK | `b15a19d41c57a98094914c84c55587e235db6ebc8195dc8088e09d503f5495da` |
| 调试签名 APK | `1a9b460add82a4996cf660a3707f1f0377cbd3b90822b8e4871b2698631fb30f` |
| 未签名发行 APK | `6de6b97ece87c55d4d7153b65590b619c8c85f46ea2874acecc12506232b3fc0` |

- 主模块 103 项测试、独立插件 4 项测试均通过，两项发行版 lint 均无问题。插件版本未变。
- 用调试 APK 和 Pixel 上 Google 信息 `331393100` 的基础 APK 复跑[规则兼容性工具](../tools/compat/README.md)。原表、扩展表、重复加载和定位缓存均通过。
- 在 Android 17 独立进程中离屏渲染设置选项，检查 21 套语言的开关文字、可用状态和模拟保存，覆盖仅启用 ASI、未授权、原生规则等组合。没有更改手机的界面语言。
- 已在 Pixel 11 Pro XL 的主用户下从 1.0.0 覆盖更新到 1.1.0。包管理器报告 versionCode 2，首次安装时间保持不变，设备端基础 APK 的 SHA-256 与正式包一致。v3、v3.2 验签通过，发行证书与 1.0.0 一致。没有测试不同签名的更新。
- OTPHelper 的程序和资源逐项相同，保留手机上已安装的 1.0.0。本次重新签名的插件文件 SHA-256 为 `e7f75be81604d40ddffbc3709f94cef258ba9d03a251195884cb1761a04c4103`，设备上仍为下表中的旧签名文件。
- 安装时没有调整 LSPosed 作用域、通知增强开关或系统进程。重启后的[常驻 ASI 复核](asi-pcc.md)发现，两个作用域和通知增强均已开启，但未观察到补充规则在 PCC 进程生效。实测来信没有出现通知复制建议。

## 1.0.0 验证记录

2026-12-19，Pixel 11 Pro XL，Android 17，LSPosed 2.2.3（API 102）。默认短信应用是 Google 信息 `messages.android_20261211_00_RC00.phone.openbeta_dynamic`，版本号 331393100。实测结果只对应本次 APK 和这台手机的配置。

### 已安装版本

| 文件 | 包名 | APK SHA-256 |
|---|---|---|
| MessagesOTPEnhance.apk | `com.ypemc.messagesotpenhance` | `87c6d2a1f61da6c0ef955f47038cf06254caac693c0958afa3bc163997fd1fab` |
| OTPHelperPlugin.apk | `com.ypemc.messagesotpenhance.otphelper` | `3e671d40f7167bfca35e0035c3d04b939dae5d48c4487dad12d91dd6766600f1` |

- 主模块和插件分别通过 95、4 项本地测试。两份发布版 lint 都无问题。两份清单都没有申请 Android 权限。
- 两个 APK 使用相同的既有发布身份。Build Tools 37.0.0 与 JDK 25 分别验证了 API 32–36 的 APK v3 和 API 37 的 v3.2 混合签名。两条签名谱系都指向同一基础证书。Pixel 包管理器显示的现行签名证书与 ML-DSA 证书匹配。安装后的 APK 文件摘要与表格一致。
- LSPosed 静态作用域只勾选 Google 信息。插件没有加入 LSPosed。设置页测试按 2FHey → Google 信息 → OTPHelper → 2FHey 切换。主进程在整个切换过程中未重启，主进程和 RCS 进程都收到三次切换事件。最终选项为 2FHey。
- 主模块有 21 套完整界面资源。实机检查英文、简体中文、繁体中文和阿拉伯语页面后，已恢复跟随系统。插件的译名和描述也有 21 套。
- [8 个历史及当前版本](../tools/compat/README.md)都在独立 ART 进程内通过签名核对、唯一定位、缓存复用、原始规则加载、扩展规则加载及重复加载。未安装历史版本。完整界面行为没有在全部历史版本上逐一测试。

### 识别与复制建议

独立测试进程使用当前 Google 信息安装包、本机原有 21 条规则及最终签名的模块。向识别器提供普通收到短信的虚构数据和空联系人。调用 Google 信息的两条复制建议构造路径，要求均返回预期操作和完整的示例数字或字母。没有触发实际复制。OTPHelper 测试使用插件随包提供的同一份词表，插件绑定及热切换另在已安装应用中实测。

测试集组合了 [87 个语言用例](../app/src/test/resources/languages.tsv)和[48 个历史对照用例](../otp-test-cases.csv)。其中 102 个为正例，33 个为反例，包含部分相近或重复的模板。此集合有意包含针对扩展规则设计的用例，不能作为各引擎在通用短信上的准确率排名。

| 模式 | 正例返回正确的复制建议 | 反例不产生复制建议 | 反例误判 |
|---|---:|---:|---:|
| Google 信息原生 | 22 / 102 | 29 / 33 | 4 |
| 2FHey 适配规则加原生回退 | 102 / 102 | 29 / 33 | 4 |
| OTPHelper 插件规则加原生回退 | 87 / 102 | 29 / 33 | 4 |

- 三种模式都误判了相同的四个反例，涉及 code reference、促销码、hOTP 及分段长数字。原生回退会保留这些行为。
- 对芬兰语虚构用例 `Vahvistuskoodi on 314159.`，只有 OTPHelper 产生正确建议。对 `【示例】您的验证码为271828，5分钟内有效。`，两种扩展都产生正确建议，原生没有。切回原生，再切回 2FHey 后结果可重复。
- 按[先前的筛选方法](../Google-Messages-OTP.md)在设备端把历史短信里的半角、全角数字替换成同宽的零，检查模板能否命中。2FHey 扩展规则命中 520 / 521 条中文候选，原有标记为 0 / 521。其中“验证码”337 / 338，“驗證碼”3 / 3，“动态密码”180 / 180。剩余 1 条的数字离关键词较远，可能只是提醒。这只说明模板是否匹配，不能验证历史短信中实际提取的数字是否正确。没有批量修改旧短信。

### 已知限制

- Google 信息 Debug Menu V2 的 Incoming Message Notification 在本机使用旧版模拟来信逻辑。点击 Create 后，Google 信息的后台任务在获取会话 ID 时抛出 `BCM is used, but legacy access to telephony was performed`，进程退出后自动恢复。异常发生在写入测试短信之前，也早于规则加载。检查了系统和应用两份短信库，均无此测试记录。另一个自定义来信入口调用相同的实现，没有重复触发。
- 打包阶段的验证覆盖最终签名 APK 的启用状态、IPC、设置变更、识别器与复制建议对象。没有发送真实短信，未修改 BCM 配置，未写入伪造短信或访问剪贴板。之后在两条实际来信上另行核对了识别结果及通知行为，见[来信复核](notification-diagnosis.md)。
- 回退到原生模式仅影响今后的识别。Google 信息已保存的旧标记、用户自己的自动删除或通知设置均未重写。界面支持的语言和规则支持的短信措辞是两回事。
