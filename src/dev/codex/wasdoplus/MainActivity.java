package dev.codex.wasdoplus;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int IMPORT = 1;
    private static final int EXPORT = 2;
    private static final int OVERLAY_REQUEST = 3;
    private static final int SHIZUKU_MANAGER_REQUEST = 4;
    private static final int SHIZUKU_PERMISSION_REQUEST = 5;
    private static final long SERVICE_CONNECT_TIMEOUT_MS = 10_000;
    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    private static final String EXTRA_TILE_REQUEST = "dev.codex.wasdoplus.extra.TILE_REQUEST";
    private static String tileRequest;
    private UiPalette palette;
    private Profiles store;
    private Profiles.Profile editing;
    private Profiles.Profile exporting;
    private LinearLayout page;
    private Preview preview;
    private boolean enteringGameEditor;
    private boolean activityResumed;
    private boolean askingShizukuPermission;
    private boolean inSetupActivity;
    private PendingLaunch pendingLaunch;
    private long serviceStartDeadline;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable retryLaunch = this::continueLaunch;
    private final Shizuku.OnBinderReceivedListener onShizukuStarted = () -> {
        refreshConnectionCard();
        continueLaunch();
    };
    private final Shizuku.OnBinderDeadListener onShizukuStopped = () -> {
        askingShizukuPermission = false;
        refreshConnectionCard();
        if (!inSetupActivity && pendingLaunch != null) cancelLaunch("Shizuku 已断开，请重新启动后再试");
    };
    private final Shizuku.OnRequestPermissionResultListener onShizukuPermission = (request, result) -> {
        if (request != SHIZUKU_PERMISSION_REQUEST) return;
        askingShizukuPermission = false;
        if (result == PackageManager.PERMISSION_GRANTED) continueLaunch();
        else cancelLaunch("未获得 Shizuku 授权");
        refreshConnectionCard();
    };

    private static final class PendingLaunch {
        final Profiles.Profile profile;
        final boolean editInGame;

        PendingLaunch(Profiles.Profile profile, boolean editInGame) {
            this.profile = profile;
            this.editInGame = editInGame;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        palette = new UiPalette(this);
        store = new Profiles(this);
        if (state != null) {
            editing = restore(state.getString("editing"));
            exporting = restore(state.getString("exporting"));
            enteringGameEditor = state.getBoolean("gameEditor");
            Profiles.Profile queued = findStoredProfile(state.getString("pendingProfile"));
            if (queued != null) pendingLaunch = new PendingLaunch(queued, state.getBoolean("pendingEdit"));
            inSetupActivity = state.getBoolean("inSetupActivity");
        }
        acceptAction(getIntent());
        Shizuku.addBinderReceivedListener(onShizukuStarted);
        Shizuku.addBinderDeadListener(onShizukuStopped);
        Shizuku.addRequestPermissionResultListener(onShizukuPermission);
        if (editing == null) home(); else editor();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (editing != null) state.putString("editing", Profiles.write(editing).toString());
        if (exporting != null) state.putString("exporting", Profiles.write(exporting).toString());
        state.putBoolean("gameEditor", enteringGameEditor);
        if (pendingLaunch != null) {
            state.putString("pendingProfile", pendingLaunch.profile.id);
            state.putBoolean("pendingEdit", pendingLaunch.editInGame);
        }
        state.putBoolean("inSetupActivity", inSetupActivity);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptAction(intent);
        continueLaunch();
    }

    private void acceptAction(Intent intent) {
        if (intent == null || tileRequest == null || !tileRequest.equals(intent.getStringExtra(EXTRA_TILE_REQUEST))) return;
        tileRequest = null;
        intent.removeExtra(EXTRA_TILE_REQUEST);
        Profiles.Profile profile = store.active();
        if (profile != null) {
            pendingLaunch = new PendingLaunch(profile, false);
            serviceStartDeadline = 0;
        }
    }

    static Intent fromTile(Context context, boolean useLastLayout) {
        Intent open = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (useLastLayout) {
            tileRequest = UUID.randomUUID().toString();
            open.putExtra(EXTRA_TILE_REQUEST, tileRequest);
        }
        return open;
    }

    private Profiles.Profile findStoredProfile(String id) {
        if (id != null) for (Profiles.Profile profile : store.all()) if (id.equals(profile.id)) return profile;
        return null;
    }

    private Profiles.Profile restore(String json) {
        if (json == null) return null;
        try { return Profiles.read(new JSONObject(json)); }
        catch (Exception invalid) { return null; }
    }

    @Override protected void onResume() {
        super.onResume();
        activityResumed = true;
        if (enteringGameEditor && editing != null) {
            GameEditor.close(InputBridge.current());
            enteringGameEditor = false;
        }
        if (editing != null) {
            for (Profiles.Profile profile : store.all()) {
                if (editing.id.equals(profile.id) && !Profiles.write(editing).toString().equals(Profiles.write(profile).toString())) {
                    editing = profile;
                    editor();
                    break;
                }
            }
        } else if (preview == null) {
            home();
        }
        continueLaunch();
    }

    @Override protected void onPause() {
        activityResumed = false;
        ui.removeCallbacks(retryLaunch);
        super.onPause();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(retryLaunch);
        Shizuku.removeBinderReceivedListener(onShizukuStarted);
        Shizuku.removeBinderDeadListener(onShizukuStopped);
        Shizuku.removeRequestPermissionResultListener(onShizukuPermission);
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (pendingLaunch != null && !inSetupActivity && !askingShizukuPermission) {
            cancelLaunch(null);
            refreshConnectionCard();
        } else if (preview != null) {
            finishPreview();
        } else if (editing != null) {
            saveEdits();
            editing = null;
            home();
        } else {
            super.onBackPressed();
        }
    }

    private void home() {
        editing = null;
        screen();
        heading("键映 Plus", "键盘和鼠标 → 屏幕触控");
        InputBridge bridge = InputBridge.current();
        LinearLayout status = card();
        if (!InputBridge.isShizukuRunning()) {
            status.addView(label("请启动 Shizuku", 19, palette.text, true));
            status.addView(label("在 Shizuku 中启动服务，再返回键映 Plus。", 14, palette.mutedText, false));
            status.addView(action("打开 Shizuku", true, v -> openShizukuManager()));
        } else if (!InputBridge.hasShizukuPermission()) {
            status.addView(label("Shizuku 授权", 19, palette.text, true));
            status.addView(label("允许键映 Plus 读取键鼠并向游戏发送触控。", 14, palette.mutedText, false));
            status.addView(action("请求 Shizuku 授权", true, v -> askShizukuPermission()));
        } else if (!Settings.canDrawOverlays(this)) {
            status.addView(label("悬浮窗权限", 19, palette.text, true));
            status.addView(label("允许在其他应用上层显示，以便在游戏内打开布局编辑。", 14, palette.mutedText, false));
            status.addView(action("设置悬浮窗权限", true, v -> openOverlaySettings()));
        } else if (serviceStartDeadline != 0 || (bridge != null && bridge.isMapping())) {
            boolean connected = bridge != null && bridge.isBackendReady();
            status.addView(label(connected ? "映射已启动" : "正在连接 Shizuku", 19, palette.text, true));
            status.addView(label(connected ? "点悬浮球可编辑布局或切换鼠标显示。" : "输入服务连接后，映射将在目标应用中生效。", 14, palette.mutedText, false));
        } else {
            status.addView(label("Shizuku 已授权", 19, palette.text, true));
            status.addView(label("选择一个布局启动目标应用，进入后即可使用悬浮球。", 14, palette.mutedText, false));
        }
        if (bridge != null && bridge.isMapping()) status.addView(action("停止映射", false, v -> { bridge.stopMapping(); home(); }));

        section("按键布局");
        LinearLayout toolbar = row();
        addWeighted(toolbar, action("新建布局", true, v -> chooseApplication()));
        addWeighted(toolbar, action("导入布局", false, v -> importLayout()));
        page.addView(toolbar);

        Profiles.Profile active = store.active();
        List<Profiles.Profile> saved = store.all();
        if (saved.isEmpty()) {
            LinearLayout empty = card();
            empty.addView(label("还没有布局", 18, palette.text, true));
            empty.addView(label("为游戏添加映射，把按键拖到对应的屏幕位置。", 14, palette.mutedText, false));
        }
        for (Profiles.Profile profile : saved) {
            LinearLayout item = card();
            item.addView(label(profile.name, 20, palette.text, true));
            String detail = displayTarget(profile) + " · " + profile.rules.size() + " 个按键";
            if (profile.dial != null) detail += " · WASD";
            if (profile.zoomSlider != null) detail += " · 倍率调焦";
            if (!profile.wheelDrags.isEmpty()) detail += " · " + profile.wheelDrags.size() + " 个滚轮拖动";
            if (active != null && active.id.equals(profile.id)) detail += " · 已选布局";
            item.addView(label(detail, 14, palette.mutedText, false));
            LinearLayout controls = row();
            addWeighted(controls, action("编辑", false, v -> { editing = profile; editor(); }));
            addWeighted(controls, action("启动", true, v -> launch(profile, false)));
            item.addView(controls);
        }

        section("输入工具");
        ruleRow("全局鼠标灵敏度", formatted(AppSettings.mouseSensitivity(this)) + "×", v -> mouseSensitivityEditor());
        ruleRow("可见光标速度", formatted(AppSettings.pointerSpeed(this)) + "×", v -> pointerSpeedEditor());
        LinearLayout interpolation = card();
        Switch interpolate = toggle(interpolation, "视角插值", AppSettings.isLookInterpolationEnabled(this));
        interpolate.setOnCheckedChangeListener((view, checked) -> AppSettings.setLookInterpolationEnabled(this, checked));
        interpolation.addView(label("关闭后直接发送鼠标位移，停用平滑和转速上限。", 14, palette.mutedText, false));
        AppSettings.LookRate lookRate = AppSettings.lookRate(this);
        String modeName = lookRate.mode == LookFrameQueue.Mode.CUSTOM ? formatted(lookRate.degreesPerSecond) + "°/秒"
                : lookRate.mode == LookFrameQueue.Mode.SMOOTH ? "平滑优先" : "自动（低延迟）";
        ruleRow("视角插值速度", modeName, v -> lookRateEditor());
        page.addView(action("键鼠测试", false, v -> showPreview(active == null && !saved.isEmpty() ? saved.get(0) : active)));
    }

    private void editor() {
        screen();
        page.addView(action("‹  布局列表", false, v -> onBackPressed()));
        heading(editing.name, displayTarget(editing));

        LinearLayout options = row();
        addWeighted(options, action(editing.landscape ? "横屏画布" : "竖屏画布", false, v -> {
            editing.landscape = !editing.landscape;
            saveEdits();
            editor();
        }));
        addWeighted(options, action("在游戏中定位", true, v -> launch(editing, true)));
        page.addView(options);

        LayoutBoard board = new LayoutBoard(this, editing, false, () -> saveEdits(), item -> openMarker(item));
        Rect display = getWindowManager().getMaximumWindowMetrics().getBounds();
        float landscapeAspect = (float) Math.max(display.width(), display.height()) / Math.min(display.width(), display.height());
        float aspect = editing.landscape ? landscapeAspect : 1 / landscapeAspect;
        int boardWidth = Math.min(getResources().getDisplayMetrics().widthPixels - dp(36), (int) (dp(420) * aspect));
        LinearLayout.LayoutParams boardShape = new LinearLayout.LayoutParams(boardWidth, Math.round(boardWidth / aspect));
        boardShape.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(board, boardShape);
        page.addView(label("拖动标记定位，点按标记打开设置。", 13, palette.mutedText, false));

        section("映射规则");
        LinearLayout toolbar = row();
        addWeighted(toolbar, action("＋ 按键", true, v -> captureKey(KeyEvent.KEYCODE_SPACE, code -> {
            Profiles.Rule rule = new Profiles.Rule(code);
            rule.x = .65f + (editing.rules.size() % 3) * .1f;
            rule.y = .57f + (editing.rules.size() % 4) * .08f;
            ruleEditor(rule, true);
        })));
        addWeighted(toolbar, action("WASD", false, v -> dialEditor()));
        addWeighted(toolbar, action("鼠标视角区域", false, v -> lookEditor()));
        page.addView(toolbar);
        LinearLayout wheelTools = row();
        addWeighted(wheelTools, action("＋ 滚轮拖动", false, v -> mouseMotionEditor(editing.draftWheelDrag(), true)));
        addWeighted(wheelTools, action(editing.zoomSlider == null ? "＋ 调焦" : "倍率调焦", false, v -> zoomSliderEditor()));
        page.addView(wheelTools);
        if (editing.rules.isEmpty() && editing.wheelDrags.isEmpty() && editing.dial == null && editing.look == null && editing.zoomSlider == null) {
            page.addView(action("从模板开始", false, v -> chooseTemplate()));
        }

        if (editing.dial != null) {
            String note = editing.dial.sprint ? Profiles.keyName(editing.dial.up) + " 按住 " + editing.dial.delay + " ms 进入外圈" : "内圈移动";
            ruleRow("WASD 摇杆", note, v -> dialEditor());
        }
        if (editing.look != null) ruleRow("鼠标视角区域", "半径 " + formatted(editing.look.radius * 100) + "% · 可拖动定位", v -> lookEditor());
        if (editing.zoomSlider != null) {
            Profiles.ZoomSlider zoom = editing.zoomSlider;
            ruleRow("倍率调焦", "滚完整条需要 " + zoom.steps + " 格 · 起始 " + zoom.startPercent + "%", v -> zoomSliderEditor());
        }
        for (Profiles.WheelDrag drag : editing.wheelDrags) {
            String detail = editing.zoomSlider == null ? "拖动 · " + drag.durationMs + " ms" : "倍率调焦生效时暂停";
            ruleRow(drag.directionLabel(), detail, v -> mouseMotionEditor(drag, false));
        }
        for (Profiles.Rule rule : editing.rules) {
            String detail = rule.releaseOnly ? "释放点击" : rule.repeatInterval > 0 ? "连点" : rule.tapOnDown ? "按下点击" : "按住触控";
            if (rule.timing == InputEngine.PressTiming.LONG_PRESS) detail += " · 长按触发";
            if (rule.timing == InputEngine.PressTiming.DOUBLE_PRESS) detail += " · 双击触发";
            if (rule.tapOnRelease && !rule.releaseOnly) detail += " · 松开再点";
            if (rule.toggleMouse) detail += " · 切换光标";
            if (rule.mouseLookOnHold != InputEngine.MouseLookOnHold.OFF) detail += " · 按住读取鼠标";
            ruleRow(Profiles.keyName(rule.keyCode), detail, v -> ruleEditor(rule, false));
        }

        section("布局管理");
        LinearLayout more = row();
        addWeighted(more, action("重命名", false, v -> editName(editing)));
        addWeighted(more, action("目标应用", false, v -> chooseTarget(editing)));
        addWeighted(more, action("导出", false, v -> exportLayout(editing)));
        addWeighted(more, action("删除布局", false, v -> new AlertDialog.Builder(this).setMessage("删除这个布局？")
            .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                Profiles.Profile current = store.active();
                if (current != null && current.id.equals(editing.id) && InputBridge.current() != null) InputBridge.current().stopMapping();
                store.remove(editing);
                home();
            }).show()));
        page.addView(more);
    }

    private void openMarker(Object item) {
        if (item instanceof Profiles.Rule) ruleEditor((Profiles.Rule) item, false);
        else if (item instanceof Profiles.Dial) dialEditor();
        else if (item instanceof Profiles.Look) lookEditor();
        else if (item instanceof Profiles.WheelDrag || item instanceof Profiles.ZoomSlider) mouseMotionEditor(item, false);
    }

    private void ruleEditor(Profiles.Rule rule, boolean isNew) {
        LinearLayout fields = dialogFields();
        int[] keyCode = {rule.keyCode};
        Button key = action(Profiles.keyName(keyCode[0]), false, null);
        key.setOnClickListener(v -> captureKey(keyCode[0], code -> { keyCode[0] = code; key.setText(Profiles.keyName(code)); }));
        fields.addView(key);
        RadioGroup mode = new RadioGroup(this);
        RadioButton hold = radio(mode, "按住时保持触控");
        RadioButton tap = radio(mode, "按下时点击一次");
        RadioButton turbo = radio(mode, "按住连点");
        RadioButton releaseOnly = radio(mode, "仅释放时点击");
        mode.check(rule.releaseOnly ? releaseOnly.getId() : rule.repeatInterval > 0 ? turbo.getId() : rule.tapOnDown ? tap.getId() : hold.getId());
        fields.addView(mode);
        LinearLayout repeat = row();
        EditText repeatDelay = numberField(repeat, "开始连点延时（ms）", Long.toString(rule.repeatDelay), false);
        long initialInterval = rule.repeatInterval > 0 ? rule.repeatInterval : InputEngine.Binding.DEFAULT_TURBO_INTERVAL_MS;
        EditText repeatInterval = numberField(repeat, "连点间隔（ms）", Long.toString(initialInterval), false);
        fields.addView(repeat);
        repeat.setVisibility(mode.getCheckedRadioButtonId() == turbo.getId() ? View.VISIBLE : View.GONE);
        LinearLayout press = new LinearLayout(this);
        press.setOrientation(LinearLayout.VERTICAL);
        press.addView(label("按下动作的触发时机", 13, palette.mutedText, false));
        Spinner timing = new Spinner(this);
        ArrayAdapter<String> timings = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new String[] {"立即", "长按", "双击"});
        timings.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        timing.setAdapter(timings);
        timing.setSelection(rule.timing == InputEngine.PressTiming.LONG_PRESS ? 1 : rule.timing == InputEngine.PressTiming.DOUBLE_PRESS ? 2 : 0);
        press.addView(timing);
        LinearLayout delayFields = row();
        EditText longDelay = numberField(delayFields, "长按时间（ms）", Long.toString(rule.longPressDelay), false);
        EditText doubleWindow = numberField(delayFields, "双击间隔上限（ms）", Long.toString(rule.doublePressWindow), false);
        press.addView(delayFields);
        timing.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                ((View) longDelay.getParent()).setVisibility(position == 1 ? View.VISIBLE : View.GONE);
                ((View) doubleWindow.getParent()).setVisibility(position == 2 ? View.VISIBLE : View.GONE);
            }
        });
        press.setVisibility(mode.getCheckedRadioButtonId() == releaseOnly.getId() ? View.GONE : View.VISIBLE);
        fields.addView(press);
        Switch release = toggle(fields, "释放时额外点击一次", rule.tapOnRelease && !rule.releaseOnly);
        release.setEnabled(mode.getCheckedRadioButtonId() != releaseOnly.getId());
        mode.setOnCheckedChangeListener((group, id) -> {
            repeat.setVisibility(id == turbo.getId() ? View.VISIBLE : View.GONE);
            release.setEnabled(id != releaseOnly.getId());
            press.setVisibility(id == releaseOnly.getId() ? View.GONE : View.VISIBLE);
        });
        Switch mouse = toggle(fields, "按下时切换鼠标光标隐藏状态", rule.toggleMouse);
        GameEditorForms.MouseHoldFields mouseHold = new GameEditorForms.MouseHoldFields(this, editing, rule);
        fields.addView(mouseHold.view);
        LinearLayout coordinates = row();
        EditText x = coordinate(coordinates, "横向 %", rule.x);
        EditText y = coordinate(coordinates, "纵向 %", rule.y);
        fields.addView(coordinates);
        EditText touchRadius = number(fields, "触发内圈半径（%）", formatted(rule.touchRadiusFraction * 100), true);
        fields.addView(label("按圆形标记的半径计算，触控在内圈随机取点。设为 0 时固定在圆心。", 13, palette.mutedText, false));

        AlertDialog.Builder dialog = configDialog("按键设置", fields);
        if (!isNew) dialog.setNeutralButton("删除", (d, w) -> { editing.rules.remove(rule); refreshEditor(); });
        showSave(dialog, () -> {
            if (isNew && editing.rules.size() >= 100) throw new IllegalArgumentException("每个布局最多支持 100 条按键规则");
            float newX = ratio(x), newY = ratio(y);
            float touchRadiusFraction = ratio(touchRadius);
            int checked = mode.getCheckedRadioButtonId();
            long newDelay = checked == turbo.getId() ? (long) value(repeatDelay, 0, 10000) : rule.repeatDelay;
            long newInterval = checked == turbo.getId() ? (long) value(repeatInterval, Math.min(initialInterval, 20), 10000) : 0;
            int trigger = checked == releaseOnly.getId() ? 0 : timing.getSelectedItemPosition();
            InputEngine.MouseLookOnHold mouseLookOnHold = mouseHold.read(checked == hold.getId() && trigger == 0);
            long newLongDelay = trigger == 1 ? (long) value(longDelay, 1, 10000) : rule.longPressDelay;
            long newDoubleWindow = trigger == 2 ? (long) value(doubleWindow, 1, 10000) : rule.doublePressWindow;
            rule.keyCode = keyCode[0];
            rule.tapOnDown = checked == tap.getId() || checked == turbo.getId();
            rule.releaseOnly = checked == releaseOnly.getId();
            rule.repeatDelay = newDelay;
            rule.repeatInterval = newInterval;
            rule.timing = trigger == 1 ? InputEngine.PressTiming.LONG_PRESS : trigger == 2 ? InputEngine.PressTiming.DOUBLE_PRESS : InputEngine.PressTiming.IMMEDIATE;
            rule.longPressDelay = newLongDelay;
            rule.doublePressWindow = newDoubleWindow;
            rule.tapOnRelease = rule.releaseOnly || release.isChecked();
            rule.toggleMouse = mouse.isChecked();
            rule.mouseLookOnHold = mouseLookOnHold;
            rule.x = newX;
            rule.y = newY;
            rule.touchRadiusFraction = touchRadiusFraction;
            if (isNew) editing.rules.add(rule);
            editing.ensureMouseLookRegion();
            refreshEditor();
        });
    }

    private void dialEditor() {
        Profiles.Dial dial = editing.dial == null ? new Profiles.Dial() : editing.dial;
        LinearLayout fields = dialogFields();
        fields.addView(label("持续按住前进键时，加按或松开左右方向键不会重计时。", 14, palette.mutedText, false));
        LinearLayout center = row();
        EditText x = coordinate(center, "中心 X %", dial.x);
        EditText y = coordinate(center, "中心 Y %", dial.y);
        fields.addView(center);
        LinearLayout radii = row();
        EditText inner = coordinate(radii, "内圈半径 %", dial.inner);
        EditText outer = coordinate(radii, "外圈半径 %", dial.outer);
        fields.addView(radii);
        fields.addView(label("半径按屏幕短边的百分比计算。", 13, palette.mutedText, false));
        Switch sprint = toggle(fields, "长按前进键自动进入外圈", dial.sprint);
        EditText delay = number(fields, "长按时间（毫秒）", Long.toString(dial.delay), false);
        delay.setEnabled(sprint.isChecked());
        sprint.setOnCheckedChangeListener((view, checked) -> delay.setEnabled(checked));
        int[] sprintKey = {dial.sprintKey};
        Button manual = action(sprintKey[0] < 0 ? "设置手动冲刺键" : "手动冲刺 · " + Profiles.keyName(sprintKey[0]), false, null);
        manual.setOnClickListener(v -> captureKey(sprintKey[0], code -> {
            sprintKey[0] = code;
            manual.setText("手动冲刺 · " + Profiles.keyName(code));
        }));
        LinearLayout sprintRow = row();
        addWeighted(sprintRow, manual);
        sprintRow.addView(action("清除", false, v -> { sprintKey[0] = -1; manual.setText("设置手动冲刺键"); }));
        fields.addView(sprintRow);
        int[] directions = { dial.up, dial.left, dial.down, dial.right };
        String[] names = { "前", "左", "后", "右" };
        LinearLayout directionRow = row();
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            Button binding = action(names[i] + " " + Profiles.keyName(directions[i]), false, null);
            binding.setOnClickListener(v -> captureKey(directions[index], code -> {
                directions[index] = code;
                binding.setText(names[index] + " " + Profiles.keyName(code));
            }));
            addWeighted(directionRow, binding);
        }
        fields.addView(directionRow);

        AlertDialog.Builder dialog = configDialog("WASD 摇杆", fields);
        if (editing.dial != null) dialog.setNeutralButton("删除", (d, w) -> { editing.dial = null; refreshEditor(); });
        showSave(dialog, () -> {
            float newX = ratio(x), newY = ratio(y), newInner = ratio(inner), newOuter = ratio(outer);
            if (newInner < .005f || newOuter < newInner) throw new IllegalArgumentException("内圈半径至少为 0.5%，外圈半径不能小于内圈");
            if ((sprint.isChecked() || sprintKey[0] != InputEngine.Joystick.NO_SPRINT_KEY) && newOuter == newInner) {
                throw new IllegalArgumentException("启用冲刺时，外圈半径必须大于内圈半径");
            }
            HashSet<Integer> selected = new HashSet<>();
            for (int direction : directions) selected.add(direction);
            if (selected.size() != directions.length || selected.contains(sprintKey[0])) throw new IllegalArgumentException("四个方向键和手动冲刺键须各不相同");
            long newDelay = sprint.isChecked() ? (long) value(delay, 0, 10000) : dial.delay;
            dial.x = newX;
            dial.y = newY;
            dial.inner = newInner;
            dial.outer = newOuter;
            dial.sprint = sprint.isChecked();
            dial.delay = newDelay;
            dial.sprintKey = sprintKey[0];
            dial.up = directions[0];
            dial.left = directions[1];
            dial.down = directions[2];
            dial.right = directions[3];
            editing.dial = dial;
            refreshEditor();
        });
    }

    private void lookEditor() {
        Profiles.Look look = editing.look == null ? new Profiles.Look() : editing.look;
        LinearLayout fields = dialogFields();
        fields.addView(label("将圆形区域放在游戏中可拖动视角的位置。隐藏光标或按住使用此区域的按键，即可移动鼠标转动视角。", 14, palette.mutedText, false));
        LinearLayout center = row();
        EditText x = coordinate(center, "中心 X %", look.x);
        EditText y = coordinate(center, "中心 Y %", look.y);
        fields.addView(center);
        EditText radius = number(fields, "半径（屏幕短边 %）", formatted(look.radius * 100), true);
        fields.addView(label("此布局倍率与全局鼠标灵敏度相乘，影响视角和按住拖动。", 13, palette.mutedText, false));
        EditText sensitivity = number(fields, "布局灵敏度倍率", formatted(look.sensitivity), true);
        AlertDialog.Builder dialog = configDialog("鼠标视角区域", fields);
        if (editing.look != null) dialog.setNeutralButton("删除", (d, w) -> {
            try {
                editing.removeMouseLookRegion();
                refreshEditor();
            } catch (IllegalArgumentException inUse) {
                toast(inUse.getMessage());
            }
        });
        showSave(dialog, () -> {
            float newX = ratio(x), newY = ratio(y), newRadius = value(radius, .5f, 100) / 100, newSensitivity = value(sensitivity, .05f, 20);
            look.x = newX;
            look.y = newY;
            look.radius = newRadius;
            look.sensitivity = newSensitivity;
            editing.look = look;
            refreshEditor();
        });
    }

    private void zoomSliderEditor() {
        Profiles.ZoomSlider slider = editing.zoomSlider;
        mouseMotionEditor(slider == null ? new Profiles.ZoomSlider() : slider, slider == null);
    }

    private void mouseMotionEditor(Object control, boolean isNew) {
        AlertDialog dialog = new AlertDialog.Builder(this).create();
        dialog.setView(GameEditorForms.build(this, editing, control, isNew, () -> {
            dialog.dismiss();
            refreshEditor();
        }));
        dialog.show();
    }

    private void mouseSensitivityEditor() {
        multiplierEditor("全局鼠标灵敏度", "适用于所有布局的鼠标视角和按住拖动。全局倍率会和布局倍率相乘。",
                AppSettings.mouseSensitivity(this), AppSettings.MIN_MOUSE_SENSITIVITY, AppSettings.MAX_MOUSE_SENSITIVITY,
                AppSettings.DEFAULT_MOUSE_SENSITIVITY, multiplier -> AppSettings.setMouseSensitivity(this, multiplier));
    }

    private void pointerSpeedEditor() {
        multiplierEditor("可见光标速度", "只调整光标显示时的移动速度。",
                AppSettings.pointerSpeed(this), AppSettings.MIN_POINTER_SPEED, AppSettings.MAX_POINTER_SPEED,
                AppSettings.DEFAULT_POINTER_SPEED, multiplier -> AppSettings.setPointerSpeed(this, multiplier));
    }

    private void lookRateEditor() {
        AppSettings.LookRate rate = AppSettings.lookRate(this);
        LinearLayout fields = dialogFields();
        fields.addView(label("开启视角插值后生效。自动模式只在鼠标上报间隔较长时平滑移动。若转动时有顿挫，可选平滑优先。", 14, palette.mutedText, false));
        RadioGroup mode = new RadioGroup(this);
        RadioButton automatic = radio(mode, "自动（低延迟）");
        RadioButton smooth = radio(mode, "平滑优先");
        RadioButton custom = radio(mode, "自定义");
        mode.check(rate.mode == LookFrameQueue.Mode.CUSTOM ? custom.getId()
                : rate.mode == LookFrameQueue.Mode.SMOOTH ? smooth.getId() : automatic.getId());
        fields.addView(mode);

        LinearLayout customFields = new LinearLayout(this);
        customFields.setOrientation(LinearLayout.VERTICAL);
        EditText degrees = number(customFields, "转速上限（°/秒）", Float.toString(rate.degreesPerSecond), true);
        EditText distance = number(customFields, "转一圈的拖动距离（屏幕短边倍数）", Float.toString(rate.turnDistance), true);
        customFields.addView(label("在游戏里横向累计拖过两个屏幕短边才转一圈，就填 2。角度随游戏内灵敏度而变。", 14, palette.mutedText, false));
        customFields.setVisibility(rate.mode == LookFrameQueue.Mode.CUSTOM ? View.VISIBLE : View.GONE);
        mode.setOnCheckedChangeListener((group, checked) -> customFields.setVisibility(checked == custom.getId() ? View.VISIBLE : View.GONE));
        fields.addView(customFields);

        showSave(configDialog("视角插值速度", fields), () -> {
            boolean useCustom = custom.isChecked();
            float speed = useCustom ? value(degrees, AppSettings.MIN_LOOK_DEGREES_PER_SECOND, AppSettings.MAX_LOOK_DEGREES_PER_SECOND)
                    : rate.degreesPerSecond;
            float turnDistance = useCustom ? value(distance, AppSettings.MIN_LOOK_TURN_DISTANCE, AppSettings.MAX_LOOK_TURN_DISTANCE)
                    : rate.turnDistance;
            LookFrameQueue.Mode selected = useCustom ? LookFrameQueue.Mode.CUSTOM
                    : smooth.isChecked() ? LookFrameQueue.Mode.SMOOTH : LookFrameQueue.Mode.AUTO;
            AppSettings.setLookRate(this, selected, speed, turnDistance);
            home();
        });
    }

    private void multiplierEditor(String title, String description, float current, float min, float max,
            float defaultMultiplier, Consumer<Float> save) {
        LinearLayout fields = dialogFields();
        fields.addView(label(description, 14, palette.mutedText, false));
        EditText multiplier = number(fields, "倍率（×）", Float.toString(current), true);
        AlertDialog dialog = showSave(configDialog(title, fields).setNeutralButton("恢复默认值", null), () -> {
            save.accept(value(multiplier, min, max));
            home();
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                multiplier.setText(formatted(defaultMultiplier)));
    }

    private void refreshEditor() { saveEdits(); editor(); }

    private void chooseTemplate() {
        new AlertDialog.Builder(this).setTitle("布局模板").setItems(new String[] {"射击游戏", "动作游戏"}, (dialog, which) -> {
            editing.dial = new Profiles.Dial();
            if (which == 0) {
                editing.look = new Profiles.Look();
                addTemplateRule(Profiles.MOUSE_LEFT, .87f, .52f, false);
                addTemplateRule(Profiles.MOUSE_RIGHT, .78f, .60f, false);
                addTemplateRule(KeyEvent.KEYCODE_TAB, .52f, .13f, true);
            }
            addTemplateRule(KeyEvent.KEYCODE_SPACE, .89f, .76f, false);
            addTemplateRule(KeyEvent.KEYCODE_E, .77f, .74f, false);
            refreshEditor();
        }).setNegativeButton("取消", null).show();
    }

    private void addTemplateRule(int key, float x, float y, boolean toggleCursor) {
        Profiles.Rule rule = new Profiles.Rule(key);
        rule.x = x;
        rule.y = y;
        rule.toggleMouse = toggleCursor;
        editing.rules.add(rule);
    }

    private void saveEdits() {
        if (editing == null) return;
        store.save(editing);
        InputBridge bridge = InputBridge.current();
        Profiles.Profile active = store.active();
        if (bridge != null && bridge.isMapping() && active != null && active.id.equals(editing.id)
                && !editing.packageName.trim().isEmpty()) startBridge(bridge, editing);
    }

    private void launch(Profiles.Profile profile, boolean editInGame) {
        pendingLaunch = new PendingLaunch(profile, editInGame);
        serviceStartDeadline = 0;
        continueLaunch();
    }

    private void continueLaunch() {
        if (!activityResumed || pendingLaunch == null || askingShizukuPermission || inSetupActivity) return;
        Profiles.Profile profile = pendingLaunch.profile;
        Intent target = getPackageManager().getLaunchIntentForPackage(profile.packageName);
        if (target == null) { cancelLaunch("无法打开这个应用，请确认它仍已安装"); return; }
        if (!InputBridge.isShizukuRunning()) { openShizukuManager(); return; }
        if (!InputBridge.hasShizukuPermission()) { askShizukuPermission(); return; }
        if (!Settings.canDrawOverlays(this)) { openOverlaySettings(); return; }

        InputBridge bridge = InputBridge.current();
        if (bridge == null || !bridge.isBackendReady()) {
            try {
                long now = SystemClock.uptimeMillis();
                if (serviceStartDeadline == 0) {
                    InputBridge.ensureRunning(this);
                    serviceStartDeadline = now + SERVICE_CONNECT_TIMEOUT_MS;
                    refreshConnectionCard();
                } else if (now >= serviceStartDeadline) {
                    cancelLaunch("连接 Shizuku 超时，请重启 Shizuku 后重试");
                    refreshConnectionCard();
                    return;
                }
                ui.removeCallbacks(retryLaunch);
                ui.postDelayed(retryLaunch, 100);
            } catch (RuntimeException unavailable) {
                android.util.Log.w("KeyMappingPlus", "Starting input service", unavailable);
                cancelLaunch("输入服务启动失败");
                refreshConnectionCard();
            }
            return;
        }

        boolean editInGame = pendingLaunch.editInGame;
        cancelLaunch(null);
        try {
            store.select(profile);
            startBridge(bridge, profile);
            if (editInGame) {
                enteringGameEditor = true;
                GameEditor.open(bridge, profile);
            }
            startActivity(target);
        } catch (RuntimeException unavailable) {
            enteringGameEditor = false;
            GameEditor.close(bridge);
            bridge.stopMapping();
            android.util.Log.w("KeyMappingPlus", "Launching the configured target", unavailable);
            toast("无法启动目标应用");
        }
    }

    private void cancelLaunch(String message) {
        pendingLaunch = null;
        serviceStartDeadline = 0;
        ui.removeCallbacks(retryLaunch);
        if (message != null) toast(message);
    }

    static void startBridge(InputBridge bridge, Profiles.Profile profile) {
        bridge.startNormalized(profile.packageName, bindings(profile, bridge), joystick(profile), profile.look, profile);
    }

    private static List<InputEngine.Binding> bindings(Profiles.Profile profile, Context context) {
        float markerRadius = LayoutBoard.MARKER_RADIUS_DP * context.getResources().getDisplayMetrics().density;
        List<InputEngine.Binding> result = new ArrayList<>();
        for (Profiles.Rule rule : profile.rules) {
            InputEngine.Binding binding = new InputEngine.Binding(rule.keyCode, rule.x, rule.y,
                rule.tapOnRelease, rule.toggleMouse, rule.tapOnDown, rule.repeatInterval, rule.repeatDelay, rule.releaseOnly);
            long triggerDelay = rule.timing == InputEngine.PressTiming.LONG_PRESS ? rule.longPressDelay : rule.doublePressWindow;
            result.add(binding.withTiming(rule.timing, triggerDelay).withMouseLookOnHold(rule.mouseLookOnHold)
                    .withTouchRadius(markerRadius * rule.touchRadiusFraction));
        }
        return result;
    }

    private static InputEngine.Joystick joystick(Profiles.Profile profile) {
        Profiles.Dial dial = profile.dial;
        return dial == null ? null : new InputEngine.Joystick(dial.x, dial.y, dial.inner, dial.outer,
            dial.sprint, dial.delay, dial.up, dial.left, dial.down, dial.right, dial.sprintKey);
    }

    private void chooseApplication() {
        chooseTarget(null);
    }

    private void chooseTarget(Profiles.Profile existing) {
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = getPackageManager().queryIntentActivities(launcher, 0);
        apps.sort(Comparator.comparing(info -> info.loadLabel(getPackageManager()).toString(), String.CASE_INSENSITIVE_ORDER));
        HashSet<String> packages = new HashSet<>();
        List<ResolveInfo> choices = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (ResolveInfo app : apps) {
            String name = app.activityInfo.packageName;
            if (name.equals(getPackageName()) || !packages.add(name)) continue;
            choices.add(app);
            labels.add(app.loadLabel(getPackageManager()).toString());
        }
        if (choices.isEmpty()) { toast("没有可启动的应用"); return; }
        new AlertDialog.Builder(this).setTitle("选择目标应用").setItems(labels.toArray(new String[0]), (d, index) -> {
            String packageName = choices.get(index).activityInfo.packageName;
            Profiles.Profile profile = existing == null ? new Profiles.Profile(labels.get(index), packageName) : existing;
            profile.packageName = packageName;
            editing = profile;
            refreshEditor();
        }).setNegativeButton("取消", null).show();
    }

    private String displayTarget(Profiles.Profile profile) {
        try {
            return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(profile.packageName, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
            return profile.packageName.isEmpty() ? "未选择应用" : profile.packageName;
        }
    }

    private void editName(Profiles.Profile profile) {
        LinearLayout fields = dialogFields();
        EditText name = new EditText(this);
        name.setSingleLine();
        name.setText(profile.name);
        fields.addView(name);
        showSave(configDialog("布局名称", fields), () -> {
            String text = name.getText().toString().trim();
            if (text.isEmpty() || text.length() > 80) throw new IllegalArgumentException("请输入 1 至 80 个字符");
            profile.name = text;
            refreshEditor();
        });
    }

    private void captureKey(int initial, IntConsumer result) {
        LinearLayout fields = dialogFields();
        fields.addView(label("按下实体键盘的按键，或从下方选择鼠标按键。", 14, palette.mutedText, false));
        String[] mouse = { "鼠标左键", "鼠标右键", "鼠标中键", "鼠标侧键 1", "鼠标侧键 2" };
        AlertDialog dialog = configDialog("录入按键", fields).create();
        IntConsumer finish = code -> { dialog.dismiss(); result.accept(code); };
        for (int i = 0; i < mouse.length; i++) {
            int code = Profiles.MOUSE_LEFT + i;
            fields.addView(action(mouse[i], false, v -> finish.accept(code)));
        }
        EditText manual = number(fields, "或输入 Android 键码", initial > 0 ? Integer.toString(initial) : "", false);
        dialog.setButton(AlertDialog.BUTTON_POSITIVE, "确定", (android.content.DialogInterface.OnClickListener) null);
        int[] pressed = {-1, -1};
        dialog.setOnKeyListener((d, code, event) -> {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_UNKNOWN || manual.hasFocus() || event.getDeviceId() < 0
                || !(event.isFromSource(android.view.InputDevice.SOURCE_KEYBOARD) || event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD))) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                pressed[0] = code;
                pressed[1] = event.getDeviceId();
            } else if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()
                    && pressed[0] == code && pressed[1] == event.getDeviceId()) finish.accept(code);
            return true;
        });
        fields.setFocusableInTouchMode(true);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try { finish.accept((int) value(manual, 1, 1000)); }
            catch (IllegalArgumentException invalid) { toast(invalid.getMessage()); }
        });
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        fields.requestFocus();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (preview != null && event.getKeyCode() != KeyEvent.KEYCODE_BACK) {
            preview.key(event.getKeyCode(), event.getAction() == KeyEvent.ACTION_DOWN, event.getRepeatCount());
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void showPreview(Profiles.Profile profile) {
        screen();
        page.addView(action("‹  布局列表", false, v -> finishPreview()));
        heading("键鼠测试", profile == null ? "按键诊断" : profile.name);
        TextView raw = label("等待键盘或鼠标输入", 16, palette.text, true);
        TextView output = label("布局触控事件会显示在这里。", 14, palette.mutedText, false);
        page.addView(raw);
        page.addView(output);
        preview = new Preview(profile, raw, output, getWindowManager().getMaximumWindowMetrics().getBounds());
        page.setFocusableInTouchMode(true);
        page.requestFocus();
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (preview != null && event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
            int button = event.getActionButton();
            int key = button == MotionEvent.BUTTON_PRIMARY ? Profiles.MOUSE_LEFT : button == MotionEvent.BUTTON_SECONDARY
                ? Profiles.MOUSE_RIGHT : button == MotionEvent.BUTTON_TERTIARY ? Profiles.MOUSE_MIDDLE
                : button == MotionEvent.BUTTON_BACK ? Profiles.MOUSE_BACK : button == MotionEvent.BUTTON_FORWARD ? Profiles.MOUSE_FORWARD : -1;
            if (key > 0 && (event.getActionMasked() == MotionEvent.ACTION_BUTTON_PRESS || event.getActionMasked() == MotionEvent.ACTION_BUTTON_RELEASE)) {
                preview.key(key, event.getActionMasked() == MotionEvent.ACTION_BUTTON_PRESS, 0);
                return true;
            }
        }
        return super.dispatchGenericMotionEvent(event);
    }

    private void finishPreview() {
        preview.engine.cancel();
        preview = null;
        home();
    }

    @Override protected void onStop() {
        super.onStop();
        if (preview != null) preview.engine.cancel();
    }

    private static final class Preview implements InputEngine.Sink {
        private final InputEngine engine;
        private final TextView raw;
        private final TextView output;
        private final int width;
        private final int height;
        private boolean hidden;
        private String log = "";

        Preview(Profiles.Profile profile, TextView raw, TextView output, Rect bounds) {
            this.raw = raw;
            this.output = output;
            width = Math.max(1, bounds.width());
            height = Math.max(1, bounds.height());
            Handler handler = new Handler(android.os.Looper.getMainLooper());
            engine = new InputEngine(this, (delay, action) -> {
                handler.postDelayed(action, delay);
                return () -> handler.removeCallbacks(action);
            });
            if (profile != null) {
                engine.configureNormalized(bindings(profile, raw.getContext()), joystick(profile), width, height);
            }
        }

        void key(int code, boolean down, int repeat) {
            raw.setText(Profiles.keyName(code) + (down ? "  按下" : "  释放"));
            if (down) engine.keyDown(code, repeat); else engine.keyUp(code);
        }

        private void log(String line) {
            String next = line + (log.isEmpty() ? "" : "\n" + log);
            String[] lines = next.split("\n", 9);
            log = String.join("\n", java.util.Arrays.copyOf(lines, Math.min(8, lines.length)));
            output.setText(log);
        }

        private String location(float x, float y) {
            return formatted(x * 100 / width) + "%  /  " + formatted(y * 100 / height) + "%";
        }
        @Override public void touchDown(int id, float x, float y) { log("触控按下  " + location(x, y)); }
        @Override public void touchMove(int id, float x, float y) { log("触控移动  " + location(x, y)); }
        @Override public void touchUp(int id) { log("触控释放"); }
        @Override public void tap(float x, float y) { log("点击  " + location(x, y)); }
        @Override public void toggleMouseVisibility() { hidden = !hidden; log(hidden ? "光标切换 → 隐藏" : "光标切换 → 显示"); }
    }

    private void refreshConnectionCard() {
        if (activityResumed && editing == null && preview == null) home();
    }

    private void openShizukuManager() {
        if (inSetupActivity) return;
        Intent manager = getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE);
        if (manager == null) {
            cancelLaunch("请先安装并启动 Shizuku");
            return;
        }
        manager.setFlags(manager.getFlags() & ~Intent.FLAG_ACTIVITY_NEW_TASK);
        openSetup(manager, SHIZUKU_MANAGER_REQUEST, "无法打开 Shizuku，请从桌面启动");
    }

    private void askShizukuPermission() {
        if (askingShizukuPermission) return;
        askingShizukuPermission = true;
        boolean requested;
        try {
            requested = InputBridge.requestShizukuPermission(SHIZUKU_PERMISSION_REQUEST);
        } catch (RuntimeException unavailable) {
            android.util.Log.w("KeyMappingPlus", "Requesting Shizuku permission", unavailable);
            requested = false;
        }
        if (InputBridge.hasShizukuPermission()) {
            askingShizukuPermission = false;
            refreshConnectionCard();
            continueLaunch();
        } else if (!requested) {
            askingShizukuPermission = false;
            cancelLaunch("请在 Shizuku 的授权管理中允许键映 Plus");
        }
    }

    private void openOverlaySettings() {
        Intent permission = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", getPackageName(), null));
        openSetup(permission, OVERLAY_REQUEST, "请在系统设置中允许键映 Plus 显示悬浮窗");
    }

    private void openSetup(Intent intent, int request, String unavailableMessage) {
        if (inSetupActivity) return;
        try {
            inSetupActivity = true;
            startActivityForResult(intent, request);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            inSetupActivity = false;
            cancelLaunch(unavailableMessage);
        }
    }

    private void importLayout() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        startActivityForResult(intent, IMPORT);
    }

    private void exportLayout(Profiles.Profile profile) {
        exporting = profile;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, profile.name.replaceAll("[\\\\/:*?\"<>|]", "_") + ".json");
        startActivityForResult(intent, EXPORT);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SHIZUKU_MANAGER_REQUEST || requestCode == OVERLAY_REQUEST) {
            inSetupActivity = false;
            if (pendingLaunch != null && requestCode == SHIZUKU_MANAGER_REQUEST && !InputBridge.isShizukuRunning()) {
                cancelLaunch("Shizuku 尚未启动");
            } else if (pendingLaunch != null && requestCode == OVERLAY_REQUEST && !Settings.canDrawOverlays(this)) {
                cancelLaunch("需要开启悬浮窗权限才能在游戏内使用映射");
            }
            refreshConnectionCard();
            continueLaunch();
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try {
            if (requestCode == IMPORT) {
                try (InputStream stream = getContentResolver().openInputStream(data.getData())) {
                    if (stream == null) throw new IllegalArgumentException();
                    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    for (int count; (count = stream.read(buffer)) != -1; ) {
                        if (bytes.size() + count > 8 * 1024 * 1024) throw new java.io.IOException("布局文件超过 8 MB");
                        bytes.write(buffer, 0, count);
                    }
                    importProfiles(bytes.toByteArray());
                }
            } else if (requestCode == EXPORT && exporting != null) {
                try (OutputStream stream = getContentResolver().openOutputStream(data.getData(), "wt")) {
                    if (stream == null) throw new IllegalArgumentException();
                    stream.write(Profiles.write(exporting).toString(2).getBytes(StandardCharsets.UTF_8));
                    toast("布局已导出");
                }
                exporting = null;
            }
        } catch (Exception invalid) {
            if (requestCode == IMPORT) {
                String detail = invalid.getMessage();
                toast(detail != null && detail.length() <= 80 ? "导入失败 · " + detail : "无法读取布局文件");
            } else toast("无法写入布局文件");
        }
    }

    private void importProfiles(byte[] data) throws java.io.IOException, org.json.JSONException {
        JSONObject json = LegacyImport.hasZipHeader(data) ? null : LegacyImport.readJson(data);
        if (json != null && json.has("schema")) {
            Profiles.Profile profile = Profiles.read(json);
            store.addImported(java.util.Collections.singletonList(profile));
            editing = profile;
            editor();
            return;
        }
        LegacyImport.Result migrated = json == null ? LegacyImport.read(data) : LegacyImport.read(json);
        if (migrated.profiles.isEmpty()) { toast("备份中没有可导入的布局"); return; }
        store.addImported(migrated.profiles);
        if (migrated.profiles.size() == 1) {
            editing = migrated.profiles.get(0);
            editor();
        } else home();
        String note = "已导入 " + migrated.profiles.size() + " 个布局";
        if (migrated.skipped > 0) note += "，跳过 " + migrated.skipped + " 项控件或设置";
        toast(note);
    }

    private void screen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(palette.background);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(12), dp(18), dp(30));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        setContentView(scroll);
    }

    private void heading(String title, String subtitle) {
        TextView heading = label(title, 35, palette.text, true);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        page.addView(heading);
        TextView sub = label(subtitle, 15, palette.mutedText, false);
        sub.setPadding(0, 0, 0, dp(16));
        page.addView(sub);
    }

    private void section(String title) {
        TextView view = label(title, 19, palette.text, true);
        view.setPadding(0, dp(15), 0, dp(6));
        page.addView(view);
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(15), dp(11), dp(15), dp(11));
        card.setBackground(background(palette.surface, 16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(5), 0, dp(5));
        page.addView(card, params);
        return card;
    }

    private void ruleRow(String title, String detail, View.OnClickListener editAction) {
        LinearLayout item = card();
        item.setClickable(true);
        item.setFocusable(true);
        item.setOnClickListener(editAction);
        item.addView(label(title, 17, palette.text, true));
        item.addView(label(detail, 13, palette.mutedText, false));
    }

    private TextView label(String text, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setPadding(0, dp(3), 0, dp(3));
        return view;
    }

    private Button action(String text, boolean primary, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setMinHeight(dp(44));
        button.setMinimumHeight(dp(44));
        button.setPadding(dp(8), dp(7), dp(8), dp(7));
        int textColor = primary ? palette.onPrimary : palette.onSurfaceVariant;
        int fill = primary ? palette.primary : palette.surfaceVariant;
        button.setTextColor(textColor);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(UiPalette.withAlpha(textColor, 36)),
                background(fill, 12), null));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(5), 0, dp(5));
        button.setLayoutParams(params);
        if (listener != null) button.setOnClickListener(listener);
        return button;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private void addWeighted(LinearLayout parent, View child) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(parent.getChildCount() == 0 ? 0 : dp(6), dp(5), 0, dp(5));
        parent.addView(child, params);
    }

    private LinearLayout dialogFields() {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(22), dp(8), dp(22), dp(8));
        return fields;
    }

    private AlertDialog.Builder configDialog(String title, LinearLayout fields) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        return new AlertDialog.Builder(this).setTitle(title).setView(scroll).setNegativeButton("取消", null);
    }

    private AlertDialog showSave(AlertDialog.Builder builder, Runnable save) {
        AlertDialog dialog = builder.setPositiveButton("保存", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try { save.run(); dialog.dismiss(); }
            catch (IllegalArgumentException invalid) { toast(invalid.getMessage()); }
        });
        return dialog;
    }

    private Switch toggle(LinearLayout fields, String text, boolean checked) {
        Switch toggle = new Switch(this);
        toggle.setText(text);
        toggle.setPadding(0, dp(10), 0, dp(10));
        toggle.setMinHeight(dp(45));
        toggle.setChecked(checked);
        fields.addView(toggle);
        return toggle;
    }

    private RadioButton radio(RadioGroup mode, String text) {
        RadioButton button = new RadioButton(this);
        button.setId(View.generateViewId());
        button.setText(text);
        mode.addView(button);
        return button;
    }

    private EditText coordinate(LinearLayout row, String title, float fraction) {
        return numberField(row, title, formatted(fraction * 100), true);
    }

    private EditText numberField(LinearLayout row, String title, String initial, boolean decimal) {
        LinearLayout field = new LinearLayout(this);
        field.setOrientation(LinearLayout.VERTICAL);
        addWeighted(row, field);
        return number(field, title, initial, decimal);
    }

    private EditText number(LinearLayout fields, String title, String number, boolean decimal) {
        fields.addView(label(title, 13, palette.mutedText, false));
        EditText edit = new EditText(this);
        edit.setContentDescription(title);
        edit.setSingleLine(true);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        edit.setText(number);
        fields.addView(edit);
        return edit;
    }

    private static float value(EditText edit, float min, float max) {
        String input = edit.getText().toString().trim().replace(',', '.');
        try {
            float parsed = Float.parseFloat(input);
            if (Float.isFinite(parsed) && parsed >= min && parsed <= max) return parsed;
        } catch (NumberFormatException invalid) {
            // Report the allowed range for this field below.
        }
        throw new IllegalArgumentException(edit.getContentDescription() + "必须在 " + formatted(min) + " 至 " + formatted(max) + " 之间");
    }

    private static float ratio(EditText field) { return value(field, 0, 100) / 100f; }

    private static String formatted(float number) {
        return new java.text.DecimalFormat("0.##", java.text.DecimalFormatSymbols.getInstance(java.util.Locale.ROOT)).format(number);
    }

    static GradientDrawable background(int color, float dp, android.content.Context context) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp * context.getResources().getDisplayMetrics().density);
        return shape;
    }

    private GradientDrawable background(int color, float corner) { return background(color, corner, this); }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
