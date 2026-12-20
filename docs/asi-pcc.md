# Android 17 上 ASI 的 PCC 进程与模块加载

2026-12-20 更新。PCC 方案不再让 LSPosed 直接注入 `com.google.android.as`：模块只声明 Google 信息和 **系统框架（`system`）** 两个静态作用域。`system_server` 在绑定 ASI 主用户 PCC 进程（本机 UID 30167）时，把模块 APK 作为 `splitSourceDirs` 挂入 ASI 的 `PathClassLoader`，随后由模块内的 `PccEntryFactory` 在 `AiaiApplication.onCreate()` 和任何 Service 创建前初始化 LSPlant，接管原来的 4 个方法拦截点。

## 加载链路

1. **作用域**  
   [scope.list](../app/src/main/resources/META-INF/xposed/scope.list) 只包含 `com.google.android.apps.messaging` 和 `system`。设置页按 `system` 判断通知增强是否已被 LSPosed 授权，旧版框架返回 `android` 时也兼容。

2. **system_server 侧定位目标**  
   [SystemServerPcc.java](../app/src/main/java/com/ypemc/messagesotpenhance/SystemServerPcc.java) 在 `onSystemServerStarting()` 中 Hook 两个点：
   - `ActivityManagerService.attachApplication(IApplicationThread, long)`：在目标进程调用 attach 的 Binder 线程上记录 `Binder.getCallingUid()`，仅当主用户且 `Process.isPrivateComputeCoreUid(uid)` 为真时设置线程局部目标；
   - `IApplicationThread$Stub$Proxy.bindApplication(...)`：同一线程内、同一代理对象调用时，额外核对 `arg[0] == "com.google.android.as"`、包名一致、UID 与 `ApplicationInfo.pccUid` / `Process.getPrivateComputeCoreUidForAppUid()` 一致。其他进程直接 `proceed()`，不进入改写。

3. **克隆与挂载**  
   只有通过过滤的目标进程会拿到 `new ApplicationInfo(orig)` 克隆：
   - 不修改 `sharedLibraryFiles`。Android 17 的 `LoadedApk.makePaths` 会跳过其中以 `.apk` 结尾的项（本机 framework.jar 已复核）。
   - 确认 `!requestsIsolatedSplitLoading()` 后，把模块 APK 追加到 `splitSourceDirs`。`makePaths` 会把模块 DEX 加入 ASI 同一个 `PathClassLoader`，并把 `module.apk!/lib/<abi>` 加入 Native 搜索路径。
   - 设置 `appComponentFactory = com.ypemc.messagesotpenhance.PccEntryFactory`；若 ASI 将来已有自定义工厂，原类名随引导参数传入并由 `PccEntryFactory` 委托所有工厂方法。
   - 克隆 `arg[19]`（`coreSettings`）并写入匿名 Binder 与路径字符串；同时在克隆的 `ApplicationInfo.metaData` 中写入同一组引导值。`PccEntryFactory` 通过公开的 `ApplicationInfo.metaData` 读取，因为 Android 17 上反射访问 `ActivityThread.mCoreSettings` 会被 `SoonBlockedPrivateApi` 限制。`arg[19]` 仍保留完整的 `putBinder` 引导通道。

4. **PCC 入口与 LSPlant**  
   [PccEntryFactory.java](../app/src/main/java/com/ypemc/messagesotpenhance/PccEntryFactory.java) 的 `instantiateApplication()` 在创建 `AiaiApplication` 之前调用 [PccBootstrap.java](../app/src/main/java/com/ypemc/messagesotpenhance/PccBootstrap.java)：
   - `PccAsiRuntime` 实现 `AsiHooks.Runtime`，把 `hook` 委托给 [PccHooker.java](../app/src/main/java/com/ypemc/messagesotpenhance/PccHooker.java)；
   - `PccHooker` 通过 `System.loadLibrary("otphook")` 从模块 APK 内原地加载 `libotphook.so`，不向 `dataDir` 解压 `.so` 或 `.dex`；
   - `JNI_OnLoad` 用 xDL 解析 `libart.so` 的 `dynsym` / `symtab`，初始化 [LSPlant](../third_party/lsplant/ORIGIN)，静态链接 DexBuilder，使用 Dobby 做内联 Hook，并按 16 KiB 页对齐构建；
   - 4 个拦截点仍由 [AsiLocator.java](../app/src/main/java/com/ypemc/messagesotpenhance/AsiLocator.java) 定位，[AsiHost.java](../app/src/main/java/com/ypemc/messagesotpenhance/AsiHost.java)、[AsiHooks.java](../app/src/main/java/com/ypemc/messagesotpenhance/AsiHooks.java)、[AsiRequestGuard.java](../app/src/main/java/com/ypemc/messagesotpenhance/AsiRequestGuard.java) 与独立测试体系保持复用；模块仍不读取短信正文、发件人或验证码值。

5. **配置与模型跨进程通道**  
   [PccModelBridge.java](../app/src/main/java/com/ypemc/messagesotpenhance/PccModelBridge.java) 是驻留在 `system_server` 的匿名 Binder：
   - 第一次由 PCC 请求时才读取 LSPosed `RemotePreferences` 并注册监听，避免 `onSystemServerStarting` 过早读取到默认值；
   - 在 `system_server` 内读取 ExtServices 的 `textclassifier/actions_suggestions.universal.model`，调用 [AsiModel.java](../app/src/main/java/com/ypemc/messagesotpenhance/AsiModel.java) 生成模型；
   - 每次请求校验 `Binder.getCallingUid() == expectedPccUid`（主用户 PCC UID），通过后以 memfd（`ParcelFileDescriptor`）返回模型字节，并在偏好变化后通知 PCC 拉取新版本；只用匿名 Binder 传递配置与模型，不经过 LSPosed 服务。

6. **异常与回退**  
   找不到唯一 ASI 绑定、宿主开启隔离 split、反射核对失败、LSPlant 初始化失败或配置/模型构建出错时，不发布补充分类器，继续使用系统原有建议。`SharedPreferences` 读取、模型资产读取和模型生成都只记录状态或异常类名，不记录消息内容。

7. **启动稳定性**  
   - `onSystemServerStarting` 可能早于系统上下文就绪，且模块刚覆盖安装时 LSPosed 返回的旧 `ApplicationInfo.sourceDir` 可能已被删除。`SystemServerPcc` 会从 `/proc/self/maps` 找出当前已加载的模块 APK，并回退到 `PackageManager` 查询；若仍不可用，则在主线程队列中有限重试安装 Hook。实机日志可见先记录 `PCC mount deferred. Module APK unavailable.`，约 13 秒后在重试中记录 `PCC system hook ready.`，随后首个 ASI PCC 进程绑定时正常执行 `PCC app factory prepared.`。
   - ASI 的通知助理和通知监听服务都继承 `NotificationListenerService`。`PccEntryFactory.instantiateService()` 创建它们时，用先前保存的宿主 `Application` 触发预加载。此时新建的服务还没有可用的上下文。订阅和加载模型均在后台执行，两个服务共用一次订阅。若通知早于模型就绪，仍沿用系统建议，不阻塞通知或补扫旧消息。
   - `PccBootstrap` 在首次安装失败后会通过主线程消息队列有限重试（最多 5 次，间隔约 0.3–2 秒），重试成功即补做预加载。未触发预加载或订阅失败时，文本分类服务的 `onCreate` 和 `onSuggestConversationActions` 仍可启动订阅。
   - `PccModelBridge` 不在 `onSystemServerStarting` 读取偏好，而是在 PCC 首次请求时读取并注册监听，避免开机早期拿到空默认值。
   - **安装/更新模块或更换签名后必须完整重启手机**。实测旧模块被替换后，仅软重启 zygote 时 LSPosed 的 `XposedProvider` 尚未向模块设置页发送服务 Binder，设置开关会保持灰色；完整重启后服务绑定恢复，开关即可使用。

## 构建与来源

LSPlant 源码以 `35510e11ff50af206ff11d53fc6504318fe47d5a` 为基线，为当前 Android NDK 29 / CMake 工具链移除了 `import std` 并扁平化 JNI 目录；保留上游 Android 17 的 ART 兼容处理。来源与许可见 [lsplant/ORIGIN](../third_party/lsplant/ORIGIN)、[lsplant/LICENSE](../third_party/lsplant/LICENSE)、[xdl/ORIGIN](../third_party/xdl/ORIGIN) 和 [NOTICE.md](../NOTICE.md)。

## 首条通知预加载验证（2026-12-20）

旧版在文本分类服务创建时才订阅。设备上一次 Google 信息通知入队 32 毫秒后系统才开始绑定该服务，补充模型的写入时间比通知入队晚 79 毫秒。按此顺序独立重放时，通知任务开始时模型尚不可用，没有建立请求关联，即使分类前模型已就绪也不会补充识别。

在同一台 Pixel 11 Pro XL 上用本地测试证书覆盖安装主模块并完整重启。08:14:40.195 通知适配器就绪，08:14:41.904 记录 `Notification language rules ready.`。随后核对两项通知服务均已启动，文本分类服务尚未创建，开机以来还没有 Google 信息通知。常驻进程中的模型与 OTPHelper 模型摘要一致。Google 信息的主进程和 RCS 进程均已加载插件。此验证覆盖预加载时机，实际通知按钮仍需新来信确认。

[独立进程测试](../tools/asi/README.md)用虚构短信验证了首次通知、重复创建服务和订阅失败回退。另用相同签名测试包，在手机上将四条已识别来信的数字替换为测试数字，分别作为每次新建适配器的首条通知重放。四次都在通知任务开始后才创建模拟分类服务，均执行一次补充分类并返回正确的测试复制建议。未发布通知或改写历史消息。

## 并排测试包实机验证（2026-12-20）

设备为 Pixel 11 Pro XL，Android 17（API 37，`CP4A.261205.008.B2`），ASI `17013181`，LSPosed `2.2.3`。为避免覆盖已安装的发布签名模块，使用并排安装的测试包 `com.ypemc.messagesotpenhance.pcctest`（只勾选 `system` 作用域并打开通知增强开关）：

- LSPosed 模块日志出现 `PCC system hook starting.`、`PCC system hook ready.`、`PCC app factory prepared.`；
- ASI PCC 进程日志出现 `LSPlant init ready` 与 `PCC notification adapter ready.`，`nativeloader` 从模块 APK 直接加载 `libdexkit.so` 与 `libotphook.so`；
- LSPlant 日志确认 4 个目标方法已 Hook：`qsf.run`、`QAiaiTextClassifierService.onSuggestConversationActions`、`TextClassifierLibImpl.c`、`QAiaiTextClassifierService.onCreate`；
- PCC 内日志出现 `PCC notification adapter ready.`、`Model request ready.` 和 `Notification language rules ready.`，说明 system_server 的 RemotePreferences → ExtServices 资产 → `AsiModel.build` → memfd → PCC 分类器配置链路已在真实 PCC 进程跑通；
- `python3 tools/asi/check.py -s 192.168.137.49:38989` 通过：2FHey 198 正例 / 120 中文混排 / 12 负例，语言集 57/57，OTPHelper 198 正例 / 120 中文混排 / 12 负例、语言集 41/57；并新增 LSPlant 独立实例/静态方法 Hook、proceed 与 unhook 验证。

本次验证的是模块加载、LSPlant Hook、模型分发和分类器初始化。测试包之外的公开探测调用因调用包不是 Google 信息而被来源校验按设计拒绝；尚未在这台设备上重新确认真实 Google 信息来信的通知展开视图按钮，也尚未用发布签名覆盖安装正式 APK。
