# 在独立进程复核 ASI 的验证码识别

从仓库根目录执行。需要 JDK 17 或 21、Android SDK Platform 37、Build Tools 37.0.0、Python 3.11+ 和 ADB。将 `SERIAL` 换成目标 Pixel 的序列号。仅在自己信任的源码和构建产物上运行。

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
./gradlew :app:test :app:lintRelease :app:assembleDebug :app:assembleRelease
python3 tools/asi/check.py -s SERIAL
python3 tools/asi/check.py -s SERIAL --release
```

脚本默认使用当前项目的调试 APK，`--release` 使用未签名发行 APK。两者都使用 Gradle 缓存中的 libxposed API 102。只在设备 API、安装包和原生库与下表匹配时运行。手机需要开启 USB 调试，无需 root、通知权限或 LSPosed。测试不安装 APK，不发布通知，不请求真实分类服务，不读取短信或剪贴板。临时文件放在设备的随机目录，退出时清理。连接中断时可按 ADB 输出核对残留目录。

## 检查内容

- 在独立 ART 进程中加载模块、手机已安装的 ASI 及其自带的分类库。用测试用的框架分发器接收模块注册的回调。进程内构造虚构的用户、通知、分类请求和原始结果。测试输入均来自本仓库，未接入真实通知。
- 首条通知回归使用 OTPHelper。先核对设备上 ASI 通知助理的基类，再由模块的组件工厂创建两个模拟通知服务，检查只在后台订阅一次。等规则就绪后启动首条通知任务，在任务内部才创建文本分类服务，要求只补充识别一次并返回正确的复制建议。另模拟首次订阅失败，检查分类服务能重试且默认关闭时不添加建议。
- 在同一个独立 ART 进程中用 `CheckPcc` 直接调用模块的 LSPlant 桥，验证实例方法、静态方法、原方法 `proceed` 和 `unhook`。脚本会从 APK 中提取 `libdexkit.so` 与 `libotphook.so` 到临时目录，验证的是 PCC 使用的同一份原生库。
- 补充识别和热切换经过生产代码及 ASI 分类库。检测[模板集](../../docs/asi-template-results.csv)中 33 个正例模板和两个反例模板，每种六个数字，含前导零。再检查[语言集](../../app/src/test/resources/languages.tsv)。测试只报计数和断言位置，错误匹配、误报或覆盖回退会导致失败。
- 使用 ASI 内置的 Android 转换器检查两套规则的公开 `ConversationAction` 类型和示例值。单独校验应用关闭系统建议、来源不符、其他用户、保密通知、分类敏感、建议上限、已有复制、其他回复、重复候选、损坏词表以及设置切换。并发关联另由 JVM 测试覆盖。
- 与当前版本对照的待验证项包括框架真实安装、系统跨线程调用、设备当时的模型和策略、通知展开视图及按钮。这个工具无法代替这些检查。完整数据和升级流程见 [ASI 识别说明](../../docs/asi-extraction.md)。
- 脚本同时核对模块的 `scope.list` 为 Google 信息与 `system`；真实 system_server / PCC 挂载结果见 [PCC 实机复核](../../docs/asi-pcc.md)。
- 设置页依赖 LSPosed `XposedProvider` 发送的服务 Binder。安装或更新模块后若开关为灰色，请完整重启设备后再打开设置页；软重启 zygote 不保证重新投递该 Binder。

## 本次参考文件

| 文件 | SHA-256 |
|---|---|
| Android 17，ASI 17013181 基础 APK | `5e85da2d238adfe4eabb7d00db6a6fb16978b6783554681cc88bfa8e817e3716` |
| APK 内的 arm64 `libtextclassifier3_jni_aiai.so` | `cfc0f1ac2db53ae1ca8cbe0529bc31781fe106eea705b2c1ca73284087f740a9` |
| ExtServices 373040040 备用操作模型 v103 | `1075d3ab3e688297ad396b67ced9034d5d7afc1fc11edcd695bc316f39acfd6f` |
| libxposed API 102.0.0 AAR 的 `classes.jar` | `a515dd7a53cd7a47c05e101dff77d61acb3091a97b20a885b9ea3494412db985` |
| 仅作原生对照的 [v104 英语模型压缩包](https://gstatic.com/matchmaker/tclib_models/actions/v104/en-us/tc_model_e202592534082c01f9642f709a627dd9.zip) 中的 `en.model` | `419938c28f3b25909f5af417069285c7194dab07544acc8ad3a7b4044588d08e` |

最后一项不参与脚本执行。相关 APK、模型和原生库均不随项目分发。
