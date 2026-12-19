# Google 信息语言规则兼容性检查

此工具只检查规则加载器。它用固定的单条规则 `(x)` 作为输入，验证模块能否唯一定位加载器、复用定位缓存、保留原始配置，以及让 Google 信息接受扩展和重复加载。没有短信或发件人输入。

## 使用方式

从主项目根目录运行。需要 Python 3.11+、JDK 17 或以上、Android SDK Platform 37 和 Build Tools 37.0.0，先设置 `ANDROID_HOME`。混合签名验签请将 `SIGNING_JAVA_HOME` 指向 JDK 25。未设置时依次查找 `~/.jdks/*25*`、`JAVA_HOME` 和 PATH 中的 Java。选取完整 APK 或带有全部 DEX 的基础 APK。不要传入 APKM、XAPK 外壳或单独的语言包。工具不下载任何文件。

离线核对 Google 信息安装包，无需 ADB 或模块构建产物。

```sh
python3 tools/compat/check.py --verify-only /path/to/messages/*.apk
```

如需验证模块，请先构建同版本的 `:app:assembleRelease`，保留其 Java 编译输出，并备好自己信任的已签名模块 APK。可在上面的命令中加 `--module dist/MessagesOTPEnhance.apk`，离线验证模块包名、签名有效性并编译探针。

在指定的测试设备上实际加载规则还需将 ADB 加入 PATH。将 `SERIAL` 替换为目标设备序列号，设备 API 等级应满足模块和样本的最低要求。

```sh
python3 tools/compat/check.py -s SERIAL \
  --module dist/MessagesOTPEnhance.apk /path/to/messages/*.apk
```

- 主机先用 `apksigner verify` 验签，要求 Google 信息的包名为 `com.google.android.apps.messaging`，同时匹配实机预装版与在用版共有的 V3.0 签名证书 SHA-256。该指纹为 `cc75526d6c0f80ac3b3a84eb44838440dbbe6b124443a7c7d7bd19182ac022c9`。V3.1 证书可随版本变化。来源戳不参与匹配。如果新版不再提供这个 V3.0 签名，工具会拒绝加载，需先独立核对证书。
- 模块必须是自建、可信的 `com.ypemc.messagesotpenhance`。工具仅检查模块签名有效性与包名，不为其担保来源。编译探针时引用主项目 release 类，设备运行时使用模块 APK 内的生产代码和对应 ABI 的 DexKit 库。
- 每份样本在独立的 ART 进程中检查。无需 root，工具不安装 APK、不重启应用、不操作用户配置。它会执行指定模块及已验签样本的配置代码，适合在专用测试设备上运行。手机只需同时容纳一份样本与模块。
- 正常退出、失败或中断时都会尝试清理本次随机创建的临时目录。USB 断开等情况可能需要重新连接后手动核对输出中的目录。校验失败、候选不唯一、缓存未命中或加载器拒绝规则都会返回非零状态。

## 八个版本的实测记录

2026-12-19，Pixel 11 Pro XL，Android 17，DexKit 2.3.1。实测模块为 Messages OTP Enhance 1.0.0，混合签名 APK 的 SHA-256 为 `87c6d2a1f61da6c0ef955f47038cf06254caac693c0958afa3bc163997fd1fab`。

每个方法都接受单个 `byte[]` 并返回 `boolean`。这八个版本均只找到一个配置加载器，冷定位和缓存路径返回同一方法。原始配置和扩展配置分别在新实例上加载，均通过，重复加载也通过。时间是单次测量，用于说明缓存效果。此项测试不覆盖来信、通知、插件或界面功能。

| Google 信息版本（省略 `messages.android_`） | versionCode | min / target SDK | 配置加载器 | 冷 / 缓存 (ms) | 来源 |
|---|---:|---|---|---:|---|
| `20221208_01_RC02_alldpi.arm64-v8a.phone` | 163204840 | 33 / 33 | `arpy.b` | 511.6 / 6.1 | [PixelExperience 归档](https://github.com/PixelExperience-LEGACY-edition/vendor_partner-gms/blob/2eaf059f3ce3726667c1ce5b161dcda30381bbaa/gms/proprietary/product/priv-app/PrebuiltBugle/PrebuiltBugle.apk) |
| `20241018_01_RC04.phone_dynamic` | 258620063 | 26 / 35 | `ccwt.c` | 614.7 / 1.5 | [APK.gold 3016851](https://apk.gold/download?file_id=3016851/android-messages) |
| `20250319_02_RC07.phone_dynamic` | 273726063 | 26 / 36 | `csmo.c` | 702.5 / 6.8 | [NikGApps 730090734](https://api.github.com/repos/nikgapps/nikgapps-packages/releases/assets/730090734) |
| `20251121_00_RC02.phone_dynamic` | 293261063 | 26 / 35 | `cxla.c` | 405.6 / 2.7 | [APK.gold 3414250](https://apk.gold/download?file_id=3414250/android-messages) |
| `20260331_00_RC04.phone_dynamic` | 304819063 | 26 / 36 | `defm.c` | 697.3 / 5.4 | [NikGApps 730115481](https://api.github.com/repos/nikgapps/nikgapps-packages/releases/assets/730115481) |
| `20260417_00_RC10.phone_dynamic` | 307085063 | 26 / 37 | `dfkq.c` | 639.8 / 6.1 | [NikGApps 768868538](https://api.github.com/repos/nikgapps/nikgapps-packages/releases/assets/768868538) |
| `20260702_05_RC10.phone_dynamic` | 315664063 | 26 / 37 | `dkyr.c` | 472.8 / 2.3 | Pixel 预装版 |
| `20261211_00_RC00.phone.openbeta_dynamic` | 331393100 | 32 / 37 | `ejqt.b` | 763.8 / 3.8 | Pixel 在用版基础 APK |

表中混淆名称仅用于复核。早期版本缺少新版跟踪字符串，定位时还检查旧版的规则刷新日志、配置错误标识和方法签名。工具不依赖表中类名。归档样本只取 APK 本体，未运行安装脚本。[样本 SHA-256 清单](./samples.sha256) 对应上表，文件名按版本日期命名。若要比对同一批样本，在样本目录执行 `sha256sum -c /path/to/tools/compat/samples.sha256`。
