package dev.codex.wasdoplus;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

final class GameEditor {
    private static FrameLayout layer;
    private static InputBridge owner;
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static Runnable monitor;

    static void open(InputBridge bridge, Profiles.Profile profile) {
        close(owner);
        Profiles.Profile working;
        try { working = Profiles.read(Profiles.write(profile)); }
        catch (JSONException invalid) { throw new IllegalArgumentException("Unable to open layout", invalid); }
        owner = bridge;
        long deadline = SystemClock.uptimeMillis() + 12000;
        monitor = new Runnable() {
            @Override public void run() {
                if (owner != bridge) return;
                boolean foreground = bridge.isTargetForeground();
                if (layer == null && foreground) {
                    try { show(bridge, working); }
                    catch (RuntimeException unavailable) {
                        android.util.Log.w("KeyMappingPlus", "Opening in-game layout editor", unavailable);
                        Toast.makeText(bridge, "无法打开游戏内编辑", Toast.LENGTH_SHORT).show();
                        close(bridge);
                        return;
                    }
                } else if ((layer != null && !foreground)
                        || (layer == null && SystemClock.uptimeMillis() >= deadline)) {
                    close(bridge);
                    return;
                }
                handler.postDelayed(this, 250);
            }
        };
        handler.post(monitor);
    }

    private static void show(InputBridge bridge, Profiles.Profile working) {
        Context context = new ContextThemeWrapper(bridge.overlayContext(), R.style.AppTheme);
        FrameLayout form = new FrameLayout(context) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (getChildCount() > 0) {
                    int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
                    getChildAt(0).getLayoutParams().width = Math.max(0, Math.min(available, dp(context, 420)));
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        FrameLayout root = new FrameLayout(context) {
            @Override protected void onConfigurationChanged(Configuration configuration) {
                super.onConfigurationChanged(configuration);
                context.getTheme().rebase();
            }

            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event);
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    if (form.getVisibility() == View.VISIBLE) dismissForm(form);
                    else close(bridge);
                }
                return true;
            }
        };
        root.setFocusableInTouchMode(true);
        LayoutBoard board = new LayoutBoard(context, working, true, () -> {},
                item -> openForm(context, working, form, item, false));
        root.addView(board, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(context, 6), 0, dp(context, 6), 0);
        bar.addView(button(context, "＋ 按键", () -> {
            if (working.rules.size() >= 100) {
                Toast.makeText(context, "每个布局最多支持 100 条按键规则", Toast.LENGTH_SHORT).show();
                return;
            }
            Profiles.Rule rule = new Profiles.Rule(KeyEvent.KEYCODE_SPACE);
            rule.x = .62f + (working.rules.size() % 3) * .1f;
            rule.y = .53f + (working.rules.size() % 4) * .08f;
            openForm(context, working, form, rule, true);
        }));
        bar.addView(button(context, "＋ 滚轮", () -> openForm(context, working, form, working.draftWheelDrag(), true)));
        bar.addView(button(context, working.zoomSlider == null ? "＋ 调焦" : "调焦", () -> {
            Profiles.ZoomSlider zoom = working.zoomSlider;
            openForm(context, working, form, zoom == null ? new Profiles.ZoomSlider() : zoom, zoom == null);
        }));
        Button list = button(context, "列表", () -> openMappingList(context, working, form));
        list.setContentDescription("打开映射列表");
        bar.addView(list);
        bar.addView(button(context, "WASD", () -> openForm(context, working, form,
                working.dial == null ? new Profiles.Dial() : working.dial, working.dial == null)));
        bar.addView(button(context, "视角区", () -> openForm(context, working, form,
                working.look == null ? new Profiles.Look() : working.look, working.look == null)));
        Button cancel = button(context, "取消", () -> close(bridge));
        Button save = button(context, "保存", () -> {
            new Profiles(bridge).save(working);
            MainActivity.startBridge(bridge, working);
            close(bridge);
        });
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setScrollbarFadingEnabled(false);
        scroll.addView(bar);
        LinearLayout toolbar = new LinearLayout(context);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.addView(scroll, new LinearLayout.LayoutParams(0, -2, 1));
        toolbar.addView(cancel);
        toolbar.addView(save);
        TextView hint = new TextView(context);
        hint.setText("拖动定位，点按标记或列表编辑");
        hint.setPadding(dp(context, 10), dp(context, 3), dp(context, 10), dp(context, 3));
        GameEditorForms.PaletteLayout controls = new GameEditorForms.PaletteLayout(context);
        controls.onPalette(colors -> {
            toolbar.setBackground(MainActivity.background(colors.surface, 14, context));
            for (int i = 0; i < bar.getChildCount(); i++) {
                GameEditorForms.applyButtonColors((Button) bar.getChildAt(i), false, colors);
            }
            GameEditorForms.applyButtonColors(cancel, false, colors);
            GameEditorForms.applyButtonColors(save, true, colors);
            hint.setTextColor(colors.text);
            hint.setBackground(MainActivity.background(colors.surface, 9, context));
        });
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER_HORIZONTAL);
        controls.addView(toolbar, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-2, -2);
        hintParams.topMargin = dp(context, 4);
        controls.addView(hint, hintParams);
        root.addView(controls, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        form.setBackgroundColor(0x66000000);
        form.setClickable(true);
        form.setVisibility(View.GONE);
        root.addView(form, new FrameLayout.LayoutParams(-1, -1));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = Insets.max(bridge.overlaySafeInsets(),
                    insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()));
            Insets ime = insets.getInsets(WindowInsets.Type.ime());
            int margin = dp(context, 10);
            controls.setPadding(safe.left + margin, safe.top + margin, safe.right + margin, 0);
            form.setPadding(safe.left + margin, safe.top + margin, safe.right + margin, Math.max(safe.bottom, ime.bottom) + margin);
            return insets;
        });

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.setFitInsetsTypes(0);
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
        params.setTitle("键映 Plus 游戏内编辑");
        bridge.setEditing(true);
        layer = root;
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) {
                if (layer == view) { layer = null; close(bridge); }
            }
        });
        bridge.addOverlay(root, params);
        root.requestFocus();
        root.requestApplyInsets();
    }

    private static void openForm(Context context, Profiles.Profile profile, FrameLayout host, Object item, boolean isNew) {
        View sheet = GameEditorForms.build(context, profile, item, isNew, () -> dismissForm(host));
        showSheet(host, sheet);
    }

    private static void openMappingList(Context context, Profiles.Profile profile, FrameLayout host) {
        List<Object> items = new ArrayList<>(profile.rules);
        items.addAll(profile.wheelDrags);
        if (profile.zoomSlider != null) items.add(profile.zoomSlider);
        if (items.isEmpty()) {
            Toast.makeText(context, "先添加按键、滚轮拖动或倍率调焦", Toast.LENGTH_SHORT).show();
            return;
        }
        GameEditorForms.PaletteLayout sheet = new GameEditorForms.PaletteLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClipToOutline(true);
        sheet.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 8));
        sheet.setFocusableInTouchMode(true);

        TextView title = new TextView(context);
        title.setText("映射列表");
        title.setTextSize(21);
        sheet.addView(title);

        String[] rows = new String[items.size()];
        for (int i = 0; i < rows.length; i++) {
            Object item = items.get(i);
            if (item instanceof Profiles.Rule) {
                Profiles.Rule rule = (Profiles.Rule) item;
                rows[i] = String.format(java.util.Locale.ROOT, "%d. %s  (%d%%, %d%%)", i + 1,
                        Profiles.keyName(rule.keyCode), Math.round(rule.x * 100), Math.round(rule.y * 100));
            } else if (item instanceof Profiles.WheelDrag) {
                Profiles.WheelDrag drag = (Profiles.WheelDrag) item;
                rows[i] = String.format(java.util.Locale.ROOT, "%d. %s  (%d%%, %d%%) → (%d%%, %d%%)", i + 1,
                        drag.directionLabel(), Math.round(drag.startX * 100), Math.round(drag.startY * 100),
                        Math.round(drag.endX * 100), Math.round(drag.endY * 100));
            } else {
                Profiles.ZoomSlider zoom = (Profiles.ZoomSlider) item;
                rows[i] = String.format(java.util.Locale.ROOT, "%d. 倍率调焦  ·  %d 格  ·  起始 %d%%", i + 1,
                        zoom.steps, zoom.startPercent);
            }
        }
        ListView rules = new ListView(context);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, rows) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView row = (TextView) super.getView(position, convertView, parent);
                row.setTextColor(sheet.palette().text);
                return row;
            }
        };
        rules.setAdapter(adapter);
        rules.setOnItemClickListener((parent, view, position, id) ->
                openForm(context, profile, host, items.get(position), false));
        sheet.addView(rules, new LinearLayout.LayoutParams(-1, -2, 1));
        Button close = button(context, "关闭列表", () -> dismissForm(host));
        sheet.addView(close);
        sheet.onPalette(colors -> {
            sheet.setBackground(MainActivity.background(colors.surface, 16, context));
            title.setTextColor(colors.text);
            GameEditorForms.applyButtonColors(close, false, colors);
            adapter.notifyDataSetChanged();
        });
        showSheet(host, sheet);
    }

    private static void showSheet(FrameLayout host, View sheet) {
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        host.removeAllViews();
        host.addView(sheet, position);
        host.setVisibility(View.VISIBLE);
        sheet.requestFocus();
    }

    private static void dismissForm(FrameLayout host) {
        android.view.inputmethod.InputMethodManager input = host.getContext().getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (input != null && host.getWindowToken() != null) input.hideSoftInputFromWindow(host.getWindowToken(), 0);
        host.removeAllViews();
        host.setVisibility(View.GONE);
        if (host.getParent() instanceof FrameLayout) {
            FrameLayout root = (FrameLayout) host.getParent();
            root.requestFocus();
            root.getChildAt(0).invalidate();
        }
    }

    private static Button button(Context context, String text, Runnable action) {
        Button button = new Button(context);
        button.setText(text);
        button.setAllCaps(false);
        button.setMinWidth(dp(context, 52));
        button.setMinimumWidth(dp(context, 52));
        button.setPadding(dp(context, 7), 0, dp(context, 7), 0);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private static int dp(Context context, float size) {
        return Math.round(size * context.getResources().getDisplayMetrics().density);
    }

    static void close(InputBridge bridge) {
        if (bridge == null || bridge != owner) return;
        FrameLayout root = layer;
        layer = null;
        owner = null;
        if (monitor != null) handler.removeCallbacks(monitor);
        monitor = null;
        if (root != null) bridge.removeOverlay(root);
        bridge.setEditing(false);
    }
}
