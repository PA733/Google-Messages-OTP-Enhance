# Messages OTP Enhance（信息验证码增强）

中文 | [English](README.en.md)

面向 Android（LSPosed）用户的 Google 信息（Google Messages）验证码识别规则扩展模块，用于解决原生规则无法处理中文等其他语言的验证码短信的问题。

<p align="center">
  <img src="./docs/assets/screenshot-hypergryph.jpg" width="48%" align="top" alt="鹰角网络短信通知中的验证码复制按钮">
  <img src="./docs/assets/screenshot-bochk.jpg" width="48%" align="top" alt="中银香港短信通知中用于复制最新验证码的按钮">
</p>

## 目录

- [项目简介](#项目简介)
- [核心特性](#核心特性)
- [快速开始](#快速开始)
  - [环境要求](#环境要求)
  - [构建与安装](#构建与安装)
  - [最小可运行示例](#最小可运行示例)
- [项目结构](#项目结构)
- [常用配置 / 命令](#常用配置--命令)
  - [构建与测试命令](#构建与测试命令)
  - [工具脚本与 CLI 参数](#工具脚本与-cli-参数)
  - [环境变量](#环境变量)
  - [模块作用域与规则模式](#模块作用域与规则模式)
- [技术文档索引](#技术文档索引)
- [贡献与协议](#贡献与协议)

## 项目简介

**Messages OTP Enhance**（`com.ypemc.messagesotpenhance`）是一个基于 `libxposed API 102` 的 Android 模块，面向使用 Google 信息且已部署 LSPosed 框架的设备，为其补充中文及多语言短信验证码匹配规则；仓库同时包含一个可选的独立词表插件 **OTPHelperPlugin**（`com.ypemc.messagesotpenhance.otphelper`）。

模块仅扩展验证码文本识别规则：应用内复制入口由 Google 信息自身提供，通知栏复制建议由 Android 系统与 Android System Intelligence（ASI）提供；模块识别过程离线进行。

## 核心特性

- **Google 信息应用内与通知栏多语言规则扩展**：应用内通过 DexKit 动态定位宿主规则加载器并缓存结果，在内存中前置多语言规则，未命中时回退至原生规则；通知栏支持 Android 12L–16（ExtServices 及独立运行的 ASI）与 Android 17（`system_server` + ASI PCC），支持简/繁体中文与最多 8 位验证码（保留前导零），避免重复建议与多验证码误选。
- **可插拔词表与免重启切换**：内置 `2FHey`（默认，基于固定版本 2FHey 词表扩展中文全角分隔符、繁体、数字在前及日/韩/阿语等模板）和 `Google 信息`（仅原生规则）两种选项，并支持通过 Android `Messenger` IPC 从独立的 `OTPHelper` 插件加载静态词表（`otp-language/1` 协议）。
- **零权限声明**：主模块与插件均不申请任何 Android 权限，不访问网络。

## 快速开始

### 环境要求

**设备运行环境：**

- Android 12L 至 Android 17（API 32–37，`minSdk 32`，`targetSdk 37`）
- 支持 `libxposed API 102`（含静态作用域与 `RemotePreferences`）的 LSPosed 框架
- Google 信息（`com.google.android.apps.messaging`）
- 若需启用“通知复制建议”功能（需主用户环境）：
  - **Android 12L–16（API 32–36）**：支持 ExtServices（`android.ext.services` / `com.google.android.ext.services`）及独立运行的 Android System Intelligence（`com.google.android.as`）
  - **Android 17（API 37）**：通过 `system_server` 挂载至 ASI 的 PCC 进程，不限定 ASI 版本号；每次 PCC 启动时由 DexKit 动态定位目标结构，未命中或类型不符时自动回退至系统原有建议（详见 [docs/asi-extraction.md](docs/asi-extraction.md) 与 [docs/asi-pcc.md](docs/asi-pcc.md)）

**本地构建环境：**

- JDK 17 或 21（仓库自带 Gradle Wrapper `9.5.0`，使用 Android Gradle Plugin `9.2.1`）
- Android SDK Platform `37`、Build-Tools `37.0.0`
- Android NDK `29.0.14206865`、CMake `3.31.6`（`CMakeLists.txt` 最低要求 `3.28`）
- Python `3.11+`（用于词表生成校验、签名与设备验证脚本）
- JDK 25（可选，仅在使用 `tools/hybrid_sign.py` 执行 API 37 v3.2 混合签名或验签时需要）

### 构建与安装

若使用预编译发行包，请从 [GitHub Releases](https://github.com/PA733/Google-Messages-OTP-Enhance/releases) 获取已签名的 `MessagesOTPEnhance.apk`（及可选的 `OTPHelperPlugin.apk`）。

从源码构建：

```sh
# 1. 克隆仓库并进入目录
git clone https://github.com/PA733/Google-Messages-OTP-Enhance.git
cd Google-Messages-OTP-Enhance

# 2. 指定 Android SDK 路径
export ANDROID_HOME="$HOME/Android/Sdk"

# 3. 校验离线生成的 2FHey 规则常量是否与词表一致
python3 tools/import_2fhey.py --check

# 4. 运行单元测试、Lint 并构建未签名 Release APK
./gradlew test lintRelease assembleRelease
(cd otphelper-plugin && ./gradlew test lintRelease assembleRelease)
```

构建完成后，未签名产物分别位于：

- 主模块：`app/build/outputs/apk/release/app-release-unsigned.apk`
- 可选插件：`otphelper-plugin/app/build/outputs/apk/release/app-release-unsigned.apk`

### 最小可运行示例

以下命令可在不配置正式发布密钥的情况下，完成主模块本地编译并通过 ADB 安装到已连接设备：

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
./gradlew :app:test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

设备端启用步骤：

1. 在 LSPosed 管理器中启用 **信息验证码增强（Messages OTP Enhance）**，勾选 **Google 信息**（`com.google.android.apps.messaging`）作用域。若仅需应用内识别，保留这一个作用域即可。
2. 强制停止并重新打开 Google 信息（首次启用或更新模块后需重启宿主进程）。
3. 从桌面或 LSPosed 模块设置页打开 **信息验证码增强**，确认识别方式为 **2FHey**（默认）。此后新收到的受支持短信即可触发扩展规则。
4. *（可选）启用 OTPHelper 插件*：构建并安装 `otphelper-plugin`（例如 `(cd otphelper-plugin && ./gradlew assembleDebug) && adb install -r otphelper-plugin/app/build/outputs/apk/debug/app-debug.apk`），无需为其勾选 LSPosed 作用域；回到主模块设置页点选 **OTPHelper** 即可加载并缓存词表。
5. *（可选）启用通知复制建议*：
   - **Android 12L–16（API 32–36）**：在 LSPosed 中额外勾选设备当前使用的通知助理作用域——ExtServices（`android.ext.services` 或 `com.google.android.ext.services`）或独立运行的 ASI（`com.google.android.as`），无需勾选 `system`；重启对应进程或重启手机。
   - **Android 17（API 37）**：在 LSPosed 中额外勾选 **系统框架 / System Framework**（`system`，无需勾选 SystemUI、ExtServices 或 ASI），**完整重启手机**（安装、更新或更换签名后均需完整重启，仅软重启 zygote 可能导致 LSPosed 设置服务未绑定）。
   - 满足运行环境要求且当前规则为 `2FHey` 或 `OTPHelper` 时自动生效（支持热切换），无需单独开启开关；若仅勾选通知相关作用域，应用内仍保留 Google 信息原有规则。

## 项目结构

```text
.
├── app/                          # 主模块工程（com.ypemc.messagesotpenhance）
│   ├── build.gradle              # 主模块构建与依赖配置（libxposed、DexKit、Dobby、FlatBuffers）
│   └── src/
│       ├── main/java/...         # Google 信息规则注入、设置界面、插件客户端、ExtServices 与 ASI PCC 通知适配
│       ├── main/cpp/             # libotphook.so 原生层（封装静态链接的 LSPlant、xDL 与 Dobby）
│       ├── main/res/             # 界面样式与 21 套本地化字符串资源
│       ├── main/resources/META-INF/xposed/ # libxposed API 102 模块声明与静态作用域（scope.list）
│       └── test/                 # JVM 单元测试与多语言测试样本（languages.tsv）
├── otphelper-plugin/             # 独立词表插件工程（com.ypemc.messagesotpenhance.otphelper，AGPL-3.0-only）
│   ├── app/src/main/java/...     # RulesService（基于 Android Messenger 的只读词表服务）
│   ├── app/src/main/res/raw/     # otphelper.txt（otp-language/1 格式静态词表）
│   └── README.md                 # 插件构建说明与 IPC 协议规范
├── third_party/                  # 随仓保留的第三方源码与词表副本
│   ├── 2fhey/                    # SoFriendly/2fhey 固定版本词表（CC0 1.0）
│   ├── lsplant/                  # LSPosed/LSPlant 源码副本（LGPL-3.0，含 NDK 29 / CMake 构建适配）
│   └── xdl/                      # hexhacking/xDL 源码副本（MIT）
├── tools/                        # 离线生成、混合签名、源码打包与设备独立进程复核工具
│   ├── import_2fhey.py           # 从 third_party/2fhey 离线生成 TwoFHeyData.java
│   ├── hybrid_sign.py            # 使用已有密钥执行 API 32–36 v3 与 API 37 v3.2 混合签名及验签
│   ├── package_sources.py        # 按白名单打包主模块与插件源码归档并生成 SHA256SUMS
│   ├── compat/                   # Google 信息多版本 APK 规则加载器兼容性独立 ART 检查工具
│   └── asi/                      # Android 12L–17 设备端 ASI / ExtServices 分类与 LSPlant 原生桥接独立 ART 检查工具
├── docs/                         # ASI 路由与提取分析、PCC 挂载实测、Gboard 自动填充边界与验证记录
├── Google-Messages-OTP.md        # Google 信息原生中文验证码漏识别原因的设备侧分析
├── otp-test-cases.csv            # 48 条虚构验证码与反例对照样本
├── LICENSE                       # 主模块及仓库其余原创内容的 MIT 许可证
└── NOTICE.md                     # 第三方组件、词表与上游项目许可声明
```

## 常用配置 / 命令

### 构建与测试命令

| 命令 | 说明 |
|---|---|
| `./gradlew test` | 运行主模块 JVM 单元测试（规则扩展、ASI 模型组合、请求守卫、定位器等） |
| `./gradlew lintRelease` | 运行主模块 Android Lint 检查 |
| `./gradlew assembleDebug` | 构建主模块调试包 `app/build/outputs/apk/debug/app-debug.apk` |
| `./gradlew assembleRelease` | 构建主模块未签名发行包 `app/build/outputs/apk/release/app-release-unsigned.apk` |
| `(cd otphelper-plugin && ./gradlew test lintRelease assembleRelease)` | 运行独立插件协议测试、Lint 检查并构建插件未签名发行包 |

### 工具脚本与 CLI 参数

```sh
# 离线重新生成 app/.../TwoFHeyData.java；加 --check 时仅校验文件是否为最新
python3 tools/import_2fhey.py [--check]

# 使用本地已有的混合签名身份为两个 Release APK 签名并输出至 dist/（交互式终端输入口令）
# --verify：仅校验 dist/MessagesOTPEnhance.apk 与 dist/OTPHelperPlugin.apk 的 v3 / v3.2 签名与谱系
# --interactive-wait：先校验密钥库口令，等待构建完成后再按回车执行签名
python3 tools/hybrid_sign.py [--verify | --interactive-wait]

# 按白名单打包 dist/MessagesOTPEnhance-source.zip 与 dist/OTPHelperPlugin-source.zip，并生成 dist/SHA256SUMS
python3 tools/package_sources.py

# 校验本地 Google 信息基础 APK 签名（--verify-only），或在指定设备独立 ART 进程中测试规则加载器（无需 root）
python3 tools/compat/check.py (--verify-only | -s SERIAL) [--module dist/MessagesOTPEnhance.apk] /path/to/messages/*.apk

# 在已开启 USB 调试的 Android 12L–17 设备独立 ART 进程中复核 ASI / ExtServices 分类补充与 LSPlant Hook
# 默认测 Debug 包，--release 测未签名 Release 包
# --scan-only [installed|factory]：仅用 DexKit 对当前安装版或系统预装版 ASI APK 做结构检查，不执行 ASI 代码
# --ext：针对 ExtServices 通知助理适配器运行虚构请求回归测试（与 --scan-only 互斥）
python3 tools/asi/check.py -s SERIAL [--release] [--scan-only [installed|factory] | --ext]
```

### 环境变量

| 变量名 | 适用范围 | 默认值 / 回退逻辑 | 说明 |
|---|---|---|---|
| `ANDROID_HOME` | Gradle、`tools/hybrid_sign.py`、`tools/compat/check.py`、`tools/asi/check.py` | `hybrid_sign.py` 默认 `~/Android/Sdk`；其余脚本需显式设置 | Android SDK 根目录（需包含 `platforms/android-37` 与 `build-tools/37.0.0`） |
| `JAVA_HOME` | Gradle、各 Python 脚本 | 系统 `PATH` 中的 `java` | 构建所用的 JDK 17 / 21 路径 |
| `GRADLE_USER_HOME` | Gradle、`tools/asi/check.py` | `~/.gradle` | Gradle 缓存目录（`asi/check.py` 从中读取 `libxposed:api:102.0.0`） |
| `SIGNING_JAVA_HOME` | `tools/hybrid_sign.py`、`tools/compat/check.py` | 依次查找 `~/.jdks/*25*`、`JAVA_HOME` | 支持 ML-DSA 的 JDK 25 路径，用于 v3.2 混合签名与验签 |
| `KEYGUARD_BASE_KEYSTORE` | `tools/hybrid_sign.py` | `~/.android/keystores/keyguard-shortcuts.p12` | v3 基础签名 PKCS#12 密钥库路径 |
| `KEYGUARD_BASE_ALIAS` | `tools/hybrid_sign.py` | `keyguard-shortcuts` | 基础签名密钥别名 |
| `KEYGUARD_HYBRID_DIR` | `tools/hybrid_sign.py` | `~/.android/keystores/keyguard-shortcuts-hybrid` | 混合签名目录（需包含含 `classical`/`pqc` 别名的 `hybrid.p12` 及对应的 `.lineage` 文件） |

### 模块作用域与规则模式

**LSPosed 静态作用域（`app/src/main/resources/META-INF/xposed/scope.list`）：**

- `com.google.android.apps.messaging`：作用于 Google 信息主进程及 `:rcs` 进程，负责应用内验证码识别增强。
- `system`：可选（仅 Android 17 / API 37），作用于 `system_server`，用于在 ASI PCC 进程启动时挂载模块并通过匿名 Binder 下发编译后的规则模型。
- `android.ext.services` / `com.google.android.ext.services`：可选（Android 12L–16 / API 32–36），作用于 AOSP / Google ExtServices 通知助理。
- `com.google.android.as`：可选（Android 12L–16 / API 32–36），作用于独立运行的 ASI 通知助理。

**可选识别规则模式：**

| 模式 | 应用内行为（Google 信息） | 通知栏行为（启用对应通知作用域后） |
|---|---|---|
| **2FHey**（默认） | 优先匹配扩展后的多语言规则，未命中时回退至 Google 原生规则 | 系统未生成复制建议且仍有槽位时，使用 2FHey 扩展规则尝试补充 |
| **Google 信息**（仅启用通知作用域时显示为 **仅使用原有规则**） | 仅使用宿主原有规则，原始配置不做改动 | 不补充扩展规则，仅保留系统原有建议 |
| **OTPHelper**（外部插件） | 优先使用插件提供的词表与排除项（如排除“发票验证码”），未命中时回退至原生规则 | 系统未生成复制建议且仍有槽位时，使用已缓存的插件词表尝试补充 |

> 开发第三方词表插件可参考 [otphelper-plugin/README.md](otphelper-plugin/README.md#ipc-约定) 中的 `com.ypemc.messagesotpenhance.action.LANGUAGE_RULES` 服务协议说明。

## 技术文档索引

- Google 信息原生识别机制与兼容性：[Google-Messages-OTP.md](Google-Messages-OTP.md)、[tools/compat/README.md](tools/compat/README.md)
- ASI 通知复制建议机制、PCC/LSPlant 加载链与独立进程复核：[docs/asi-routing.md](docs/asi-routing.md)、[docs/asi-extraction.md](docs/asi-extraction.md)、[docs/asi-pcc.md](docs/asi-pcc.md)、[tools/asi/README.md](tools/asi/README.md)
- 通知栏按钮触发条件与 Gboard 自动填充边界：[docs/notification-diagnosis.md](docs/notification-diagnosis.md)、[docs/gboard-autofill.md](docs/gboard-autofill.md)
- 版本验证记录与历史兼容性评估：[docs/validation.md](docs/validation.md)、[docs/asi-check.md](docs/asi-check.md)、[docs/asi-module-review.md](docs/asi-module-review.md)

## 贡献与协议

### 贡献

- 贡献指南：请在 PR 正文及标题中 **手写** 描述，这是对一个项目最基本的尊重。
- 提交更改前，建议在本地通过以下命令确认构建、静态检查与单元测试均正常通过：

```sh
python3 tools/import_2fhey.py --check
./gradlew test lintRelease
(cd otphelper-plugin && ./gradlew test lintRelease)
```

### 协议

- **主模块（`app/`）及仓库其余原创内容**：采用 [MIT](LICENSE) 协议分发
- **OTPHelper 插件（`otphelper-plugin/`）**：采用 [AGPL-3.0-only](otphelper-plugin/LICENSE) 协议分发，改编说明见 [otphelper-plugin/NOTICE.md](otphelper-plugin/NOTICE.md)
- **第三方组件与数据（`third_party/` 及其他上游依赖）**：保持各自原始协议（包括 `third_party/2fhey` 的 [CC0 1.0](third_party/2fhey/LICENSE)、`third_party/lsplant` 的 [LGPL-3.0](third_party/lsplant/LICENSE)、`third_party/xdl` 的 [MIT](third_party/xdl/LICENSE) 等），完整来源与归属声明见 [NOTICE.md](NOTICE.md)
