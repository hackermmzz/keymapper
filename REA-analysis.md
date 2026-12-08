# Wasdo 2.0.2 逆向分析

分析对象是用户提供的 `Wasdo_2.0.2.apk`。外层文件是分包容器，内含 `base.apk`、`split_config.arm64_v8a.apk`、`split_config.xxxhdpi.apk` 和 `split_config.zh.apk`。主包的 application ID 是 `com.dapplebyte.wasdo`，版本名 `2.0.2`，版本号 `202`，最低 SDK 28，目标 SDK 36。

| 文件 | SHA-256 |
| --- | --- |
| `Wasdo_2.0.2.apk` | `3c1a5e164068a60d28c156c29cf119168a77f3920408fd86076067adecaac49d` |
| `base.apk` | `fcfddbf79442d7e8aed834b9a586dc4dbcf39e790ebe663b6895ff8423cc54fc` |

## 界面与操作

| 区域 | 原版观察 |
| --- | --- |
| 首页与配置 | 引导连接 USB 或蓝牙键鼠、启用无障碍服务。首页显示键盘与映射状态，以及游戏配置的创建、检查和启动入口。游戏支持多个布局，可从游戏预设、类型模板或空白布局开始。 |
| 按键编辑 | 全屏编辑，记录键盘按键、组合键、鼠标按键或滚轮，拖动布局中的按键调整触摸位置，轻点标记可编辑。支持背景截图或示意图、删除后撤销和保存后应用。 |
| 控件与触发 | 模型包括普通按住、连点、滑动、滚动、逐点序列、宏、智能施法、布局切换、WASD 摇杆和鼠标视角。普通绑定可选按下、释放、长按或双击时机。宏另有释放时运行额外步骤或仅在释放时执行的设置。 |
| 游戏内 | 有悬浮面板、按键提示及光标、视角、输入三种模式。全局快捷键切换光标和视角，输入模式暂停映射以便打字。另有兼容输入法、快捷设置磁贴、设备测试和鼠标校准。 |
| 预设与备份 | 主包内含七个游戏的预设和四类通用模板。真实用户备份的导出和导入逻辑可定位，设置另有主题、隐私和购买等入口。 |

静态位置包括主包 `AndroidManifest.xml`、`res/xml/wasdo_accessibility_service.xml`、`res/values/strings.xml` 的 `editor_*`、`kbm_*`、`home_*` 字符串以及 `assets/presets/manifest.json`。编辑入口为 `com.dylan.kbm.pro.editor.LayoutEditorActivity`。

## 输入路径与三项改动

### 释放后追加点击

`WasdoAccessibilityService.onKeyEvent` 把按下状态、重复计数、修饰状态和事件时间交给 `u8.b1.E(...)`。普通绑定的 `Binding` 序列化模型只有一个 `timing` 字段，`r7.p1` 枚举值是 `PRESS`、`RELEASE`、`LONG_PRESS`、`DOUBLE_PRESS`。相同坐标上的一次独立释放点击适合用额外的绑定开关表达。按住型动作在松键时先结束原触点，额外点击再单独开始和结束。取消、配置切换和设备断连属于清理路径。

连点原版会先执行一次动作，然后安排后续重复。`g8.f0` 的默认值为首次连点等待 400 毫秒、重复间隔 50 毫秒，`Control$Turbo` 提供单控件 `intervalMs`。执行和取消逻辑位于 `s7.j`，持续触摸通过 `g8.e` 调用 `dispatchGesture`。

### 按下切换鼠标隐藏

光标、视角切换在原版属于全局快捷键。`u8.j1` 创建可聚焦的 1×1 无障碍覆盖层，注册 `setOnCapturedPointerListener`，使用 `requestPointerCapture()` 和 `releasePointerCapture()`。服务的 `onMotionEvent` 本身只有参数检查。游戏内隐藏模式可以沿用系统指针捕获思路，对绑定的首次按下执行一次切换。硬件自动重复应继续沿用初始按下的处理结果。

### W 或 WA／WD 长按进入外圈

`Control$WasdDial` 已保存移动中心、`radius`、四个方向键、4／8 方向设置、`walkRatio`、`sprintRatio` 和可选的单独冲刺键 `sprintKey`。默认步行距离是半径的 60%，冲刺距离是半径的 100%，界面允许设置超过 100% 的冲刺距离。`n7.k.b` 将斜向输入归一化，再根据冲刺状态选择距离。`n7.k.c` 依据单独冲刺键的按下与释放更新冲刺状态。方向相反的按键同时按下时，`n7.k.a` 优先最近按下的方向。

增强版可以在相同摇杆触点上从内圈连续拖到外圈，保留已选方向。W 的持续时间达到用户设定值后可切换距离，加按 A 或 D 时仍可沿当前斜向进入外圈。释放 W 或映射停用时清理待执行的计时。

## 备份格式

原版导出 ZIP，包含 UTF-8 `data.json`。读取入口也支持直接提供 UTF-8 JSON。备份与内置预设都是版本 2，但用途和坐标结构各自独立。备份字段可在 `BackupFile$$serializer`、`BackupLayout$$serializer`、`Binding$$serializer` 和各 `Control` 序列化器内核对。

| 结构 | 字段 |
| --- | --- |
| 备份根对象 | `app` 为 `wasdo`，`format` 为 `2`，还有 `appVersion`、`screen`、`settings`、`layouts`。 |
| 尺寸与设置 | `screen` 可含 `longEdge`、`shortEdge`。`settings` 可含 `repeatStartDelayMs`、`repeatIntervalMs`。 |
| 布局 | `game`、`name`、`enabled`、`landscape`、`bindings`、`hintAlpha`、`source`、`sceneTargets`。 |
| 绑定 | `uid`、`keys`、`control`、`timing`、`longPressMs`、`doublePressMs`、`toggle`、`scale`。`keys` 元素可含 `keyCode`、`deviceClass`、`modifiers`。 |
| 控件 | 使用 `type` 判别类型。`hold`、`turbo` 等可含 `point`，触点带整数 `x`、`y`。`wasd` 和 `look` 使用整数 `centerX`、`centerY`、`radius`。`w7.v.g` 在换设备恢复时参考方向和备份尺寸调整坐标。 |
| 内置预设 | 根对象含 `format`、`orientation`、`clamp`、`bindings`。预设控件的 `spot` 支持 `fx`、`fy`、`dx`、`dy` 锚点及偏移，摇杆和视角区域可含 `radiusRatio`。 |

## REA 证据与覆盖范围

| 观察 | Evidence ID |
| --- | --- |
| 外层分包文件 | `ev_c2c1e9c62765d3db26fc9168ed13c65043eb672f77dcc8612b81a0511540509c` |
| 主包清单、组件和 SDK | `ev_0781abe93a9b7ba05f1ba7f5e8f9ced57a61b52d3b8c669146650736a95e392d` |
| 应用命名空间类搜索 | `ev_e83c1aa67b87d44ccf6a52d1fb24c79e5be2a34c83d28cbb87bef94de0c9a211` |
| `n7.k.b` 计算移动方向与内外圈距离 | `ev_f7cfca591e3e960693bd58f41312e089776f2019ad76798c558427b452b617ec` |
| `n7.k.c` 更新方向和单独冲刺键状态 | `ev_601cf450690b88b1c086c1fc844210abe013e5a7d1572d02a1d040210107f365` |
| `s7.j.i` 安排连点间隔 | `ev_fea746507bed647fc3538a08ae8d1bfbf626c5e00e40396792ec9625c787ac6d` |
| `com.dylan.kbm.pro.backup.a.d` 写入备份 ZIP | `ev_fc472628853aa7ddda726a4139354c5d10ae7bf4772b8b2a763293fb2c04c1b1` |

结论来自 REA 对包和重点方法的静态检查，并用 Android `aapt`、现有 JADX CLI、部分资源和序列化声明补充。整包 JADX 运行报告 183 个错误，判定只覆盖表中列出的路径。原版的真实屏幕效果、具体游戏中的触摸与捕获表现、兼容输入法行为及联网服务未作运行验证。
