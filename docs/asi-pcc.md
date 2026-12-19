# Android 17 上 ASI 的 PCC 进程与模块加载

2026-12-19 复核。**本机的 1.1.0 能在独立进程生成正确的复制建议，但尚未在提供通知建议的常驻 ASI 进程观察到模块生效。** 框架对 Private Compute Core（PCC）进程的兼容性是首要排查方向。现有证据不足以断言是哪一层拒绝了加载。

## 本机证据

Pixel 11 Pro XL，Android 17（API 37），构建号 `CP4A.261205.008.B2`。ASI `17013181`、Google 信息 `331393100`、主模块 `1.1.0`。LSPosed `2.2.3 (7982)`、Zygisk Next `1.5.2 (864)`。后两项与检查当日的 [LSPosed 更新清单](https://lsposed.zip/update.json)和 [Zygisk Next 更新清单](https://lsposed.zip/zygisk-next/update.json)一致。

| 观察点 | 实测结果 | 能说明什么 |
|---|---|---|
| 用户设置 | 两个宿主均已勾选，通知增强已开启，选中 OTPHelper | 已授权且选择了规则 |
| Google 信息 | 主进程和 RCS 进程均报告插件规则就绪。与通知时间精确匹配的来信有 OTP 标记 | 应用内识别已触发。只确认标记存在，未检查验证码值 |
| ASI 身份 | 包管理器登记 UID 为 10167。通知助理和文本分类器在同一个主进程，运行 UID 为 30167，系统标为 `ISOLATED`，安全域为 `pcc_component` | 处理通知的进程使用 PCC 身份 |
| 模块运行状态 | 未发现本模块在该进程的适配器加载、规则就绪或失败记录，也没观察到补充模型的内存文件 | 没有证据表明补充模型在该进程生效。缺少日志无法区分框架未加载和模块提前返回 |
| 系统界面 | 通知可见，应用自带三个操作，展开视图没有智能操作或智能回复 | 此条通知未显示复制建议。仅凭按钮缺失无法判断分类器具体返回了什么 |

Google 将[通知操作按钮](https://support.google.com/pixelphone/answer/12112173?hl=zh-Hans)列为 ASI 的功能。Android 17 的 [Process 定义](https://android.googlesource.com/platform/prebuilts/fullsdk/sources/+/refs/heads/androidx-main/android-37.0/android/os/Process.java#329)为 PCC 预留了单独的 UID 范围。包名相同、进程名相同，仍可能具有不同的运行身份。其他同包进程的日志不能证明服务所在进程已加载模块。

## 社区与稳定版

- [Vector #1071 的讨论](https://github.com/JingMatrix/Vector/pull/1071)记录了 Pixel 10 Pro 在 Android 17 上的同类现象，涉及同一 ASI 包的主进程和迁移进程。作者报告在实验环境中用旧式模块观察到了主进程加载记录，系统设置也出现了通知整理功能。这是作者对另一项功能的验证，尚不能证明本项目所用的现代 API 102、规则加载和复制建议能一起工作。
- 该提案于 2026-11-08 提交，12-19 由作者关闭，GitHub 显示未合并。查到的 [Vector 稳定版 v2.2](https://github.com/JingMatrix/Vector/releases/tag/v2.2) 发布于 08-04，早于该提案。
- [Aevix #11](https://github.com/pingranQi/Aevix/pull/11)也涉及 PCC 进程与作用域，引用了同一个 Vector 提案，11-19 关闭且未合并。[PublicComputeServices #47](https://github.com/KieronQuinn/PublicComputeServices/pull/47) 和 [#48](https://github.com/KieronQuinn/PublicComputeServices/pull/48)同样引用该提案。不能把这些引用算成多次独立复现。
- 本机运行的是 LSPosed。[2.2.3 发布记录](https://github.com/LSPosed/LSPosed/releases/tag/v2.2.3)及[变更日志](https://github.com/LSPosed/LSPosed/blob/docs/CHANGELOG.md)没有明确说明支持本场景。在上述项目公开的 issue、PR 和提交标题中，未找到可确认已发布此项支持的记录。其他项目的提案不能证明 LSPosed 的内部行为。未合并也不能排除以其他方式实现。

## 如何判断是否生效

1. **已选择作用域**。当前[设置页](../app/src/main/java/com/ypemc/messagesotpenhance/SettingsActivity.java)检查版本、作用域和用户选择。开关只能表示设置意图。
2. **框架报告已加载**。[libxposed service 102 的运行目标查询](https://github.com/libxposed/service/blob/102.0.0/service/src/main/java/io/github/libxposed/service/XposedService.java#L255-L278)可用于区分当前模块的已加载进程和[已选作用域](https://github.com/libxposed/service/blob/102.0.0/service/src/main/java/io/github/libxposed/service/XposedService.java#L213-L225)。1.1.0 没有调用这一查询。框架不支持或服务不可用时，状态应记为未知。
3. **适配器与规则已就绪**。还需要对应服务进程中的模块初始化和模型就绪证据。[入口](../app/src/main/java/com/ypemc/messagesotpenhance/MessagesModule.java)中有早于首次状态日志的返回条件，所以不能用“没有日志”单独判定框架故障。
4. **界面结果**。[独立 ART 测试](../tools/asi/README.md)证明给定模型与分类库可配合工作。它模拟框架分发，无法检验 PCC 内的模块加载。实际按钮还受系统筛选和显示条件影响。

未发现允许普通第三方模块向 ASI 注册规则的公开接口。[PccSandboxManager](https://developer.android.com/reference/android/app/privatecompute/PccSandboxManager)中与迁移有关的接口服务于调用应用自身的数据迁移，没有提供向 ASI 安装插件的能力。当前不宜把增加关键词、切换引擎或重复勾选作用域当作解决加载问题的方法。

如需向维护者反馈，可只提供系统和框架版本、两个服务是否共用 PCC 进程、作用域和运行目标是否一致，以及初始化状态。无需附带短信正文、验证码、号码、通知标识或完整设备日志。
