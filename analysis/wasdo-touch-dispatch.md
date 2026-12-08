# Wasdo 2.0.2 触摸注入

分析对象是原版 APK 中的无障碍触摸注入。以下来自 REA 方法反编译与本地 JADX 交叉检查，未测量原版的实际派发频率和游戏视角延迟。

- `g8.e` 的帧循环在上一次派发结束后才采集下一帧的触点状态，然后将当前触点合并进一个 `GestureDescription`。派发之前标记占用并递增序列号。`g8.d` 将完成或取消结果传回 `g8.e.i`，只有当前派发的结果能释放占用。另有 1000 毫秒的独立回调看门狗。[回调 REA 证据](wasdo-dispatch-result-rea.json) · [帧循环反编译](jadx/sources/g8/e.java)
- `g8.e.p` 以最近一次派发的时间为基准安排下一帧，构造器限制注入间隔为 2 至 33 毫秒。使用单独事件循环时，调度还会考虑上一次空帧的时间。这个派发间隔与输入层每隔 8 毫秒读取输入是两个不同环节。[调度 REA 证据](wasdo-dispatch-schedule-rea.json)
- `g8.e.r` 每帧创建新的 `Path`。常规分支使用 `StrokeDescription` 和 `continueStroke` 把同一个触点跨帧延续。SDK 37 及以下且开关开启时，原版另有自定义笔划标识分支。Wasdo Plus 继续使用 Android 的公开笔划接口。[轨迹 REA 证据](wasdo-dispatch-stroke-rea.json) · [原版自定义笔划类](jadx/sources/com/dylan/kbm/pro/engine/PinnedStrokeDescription.java)

Android 的触点带着原坐标进入续接帧，首个采样点须匹配所有应延续的触点。原理上，同一个手势可先结束视角触点，再在稍后的时间点从区域中部重新落下，其余触点可贯穿整个手势。视角触点仍会真实产生抬起和按下事件。这里没有在游戏内验证该行为。[Android 触摸注入源码](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/accessibility/java/com/android/server/accessibility/MotionEventInjector.java)
