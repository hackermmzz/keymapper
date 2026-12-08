# Wasdo 2.0.2 鼠标视角分析

本次用 REA 的 JADX 0.7.1 提供器静态检查 Wasdo 2.0.2 的 `base.apk`，SHA-256 为 `fcfddbf79442d7e8aed834b9a586dc4dbcf39e790ebe663b6895ff8423cc54fc`。包结构和其余映射见 [REA-analysis.md](REA-analysis.md)。

[鼠标视角与键鼠并发审计](REA-input-audit.md)用 DEX 指令补核了回中判断，并对照 Plus 1.2.3 的运行轨迹。

## 相对输入和调度

- `u8.j1.c` 在可获得焦点的 1×1 无障碍悬浮窗上安装系统指针捕获监听。显示光标时，事件进入显示路径 `u8.i`。隐藏光标时，映射引擎 `g8.c0.d` 会接收相对移动和对应设备的校准倍率。监听器把事件历史和当前采样一起计数，累计至少 128 个采样后估计设备上报速率。超过约 1500 次每秒时会在支持的 Android 版本上回到缓冲分发。[捕获证据](analysis/mouse-look-pointer-rea.json)
- `g8.c0.d` 读取同一 `MotionEvent` 的历史和当前相对 X/Y，以浮点累计，应用设备倍率和各轴倍率，并安排一个 8 毫秒的输入合并任务。`ab.g1.run` 读取累计位移后，保留采样时间并将双轴位移一起送往映射层。鼠标事件还可能唤醒可选的注入调度路径。[采样与合并证据](analysis/mouse-look-capture-rea.json)
- `n7.i.g` 将位移送给当前匹配的视角。普通视角由 `s7.j.b` 发送到 `s7.m.h`，按住接管经 `s7.j.e` 后也进入 `s7.m.h`。各映射各自累计双轴位移，`s7.m.a` 保证最多一个待执行的 8 毫秒计算任务。`s7.m.k` 一次取出累计量，按需续排。这里的 8 毫秒是静态代码中的调度间隔，实际触摸间隔取决于 Android 调度和注入。[计算证据](analysis/mouse-look-cycle-rea.json) [接管证据](analysis/mouse-look-held-rea.json)

## 灵敏度和边缘处理

- 引擎模型 `r7.g` 的字段包括独立 X/Y 灵敏度、线性或加速曲线、反转 Y、ADS 键与倍率、0 至 3 级平滑。布局模型 `Control$MouseLook` 的默认值为线性、两轴倍率 `1.0`、平滑 `0`，默认右键 ADS 倍率 `0.6`。`n7.i.g` 在 ADS 键按下和松开时维护 ADS 状态。`s7.j.g` 更新普通视角与按住接管态的 ADS 状态。[计算证据](analysis/mouse-look-cycle-rea.json)
- `s7.m.k` 分别持有待处理的浮点位移、平滑残留和边缘积压。开启平滑时，取累计位移的一部分发送，把余量留到后续计算。可选的加速分支使用指数 `0.4` 的速度曲线。路径另保留浮点触点坐标，直到需要写入注入端坐标时才作转换。引擎构造阶段暂用关闭 `pump` 的配置。实际开始映射时，打包缺省启用 `pump`，亚像素注入仍为关闭。[计算证据](analysis/mouse-look-cycle-rea.json) · [配置缺省值](analysis/look-tuning-defaults-rea.json)
- `s7.m.f` 的普通区域按锚点和半径生成矩形，再与屏幕安全范围求交。`s7.m.q` 可按设置直接使用安全屏幕矩形。`s7.m.l` 的安全边距取 `24` 像素和屏幕高度 `4%` 中较大者。`s7.m.k` 检查预测触点。保护期内越界会抵达边缘并保存超出部分，期外可结束旧触点并积压整段位移。`s7.m.j` 再从锚点开始触摸，后续计算继续消费积压。预测回中缺省比例为 `0.15`，空闲抬起缺省为 `125` 个计算周期。按键接管的积压上限为 `400`，普通视角缺省按方向和可用区域算上限。提前回中还检查最近三段方向。[计算证据](analysis/mouse-look-cycle-rea.json) · [回中指令](analysis/work/look-smali/s7/m.smali#L3301)

## 按住接管

`s7.j.e` 检查配置和按住状态，以按键触点为锚为接管创建独立状态。`KEY_ONLY` 使用按键自己的触点，`LEND_LOOK` 还可以在适当时机交接正在使用的普通视角触点。`s7.m.k` 对按键接管状态使用扩展到安全屏幕范围的矩形，同时保证按键锚点在范围内。该范围与普通视角配置的半径无关。接管期间的触点回中与松键退出由不同状态控制。[接管证据](analysis/mouse-look-held-rea.json) [计算证据](analysis/mouse-look-cycle-rea.json)

## 多触点和手势续接

无障碍注入器 `g8.e` 在同一批手势中组合触点，调度时检查是否已有任务在排队或已有手势在等待结果。结果处理按本次提交的序列号匹配，匹配后解除在途标记，并在还有工作时安排下一批。启用相应注入路径时，构建手势前的 `preFrame` 可先吸收新输入。`g8.e.r` 创建新触点时采用 `StrokeDescription`，已有触点的公开 API 路径使用 `continueStroke` 接上此前轨迹。原版还包含独立的 `PinnedStrokeDescription` 分支。[调度证据](analysis/wasdo-dispatch-schedule-rea.json) [结果回调证据](analysis/wasdo-dispatch-result-rea.json) [触点续接证据](analysis/wasdo-dispatch-stroke-rea.json)

## 对加强版的实现启发

合并当前采样和历史采样，在固定的短窗口内一起计算双轴位移，能保留高频输入和慢速微调。用浮点跟踪位置、保存边缘余量并在重新落点后恢复移动，可以让长距离转动跨过多个触点。把按键接管的归属与单个触点分开，并从按键位置使用更大的安全活动范围，可以减少同一按键持续拖动时的中断。

## 证据与范围

| 方法 | REA Evidence ID |
| --- | --- |
| [`u8.j1.c`](analysis/mouse-look-pointer-rea.json) | `ev_6453150fb53b1f5e992af94491641ebd5a1b619f30eb8cac642d16dadac4e835` |
| [`g8.c0.d`](analysis/mouse-look-capture-rea.json) | `ev_67d250761562c06688333e320d50c7549c16d901732eebb5ccebee063dc14c4a` |
| [`s7.m.k`](analysis/mouse-look-cycle-rea.json) | `ev_9c60501beb73e0ffa7dc6e6b692f6f1d9b4870d712d66c7bc7873a550f65ad41` |
| [`s7.j.e`](analysis/mouse-look-held-rea.json) | `ev_c69ee3e438bae50c9eca4f91fd72cb916ea535df247802c2d6a152e421c1d1e4` |
| [`g8.e.p`](analysis/wasdo-dispatch-schedule-rea.json) | `ev_80fae6afd94af968554b623c645efebfa8468daf111ada57f7802bc90be07b5d` |
| [`g8.e.i`](analysis/wasdo-dispatch-result-rea.json) | `ev_078a83dac06205c57eef9af96fff3300835f0bbbb7864b9d8fb200b515b0441d` |
| [`g8.e.r`](analysis/wasdo-dispatch-stroke-rea.json) | `ev_ca8c1de4cceb1b563385a8eb076a055563d13f5566f684bf3c16d95e7cdfecad` |

配置默认值和辅助方法由同一主包的本地 JADX 结果交叉核对。`s7.m.k` 的 Java 反编译结果含有重复分支和不一致的条件，具体分支顺序和曲线绑定仍需指令级验证。原版 APK 未运行，真实端到端延迟和游戏内手感仍需通过设备测量确认。
