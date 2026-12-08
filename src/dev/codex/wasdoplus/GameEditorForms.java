package dev.codex.wasdoplus;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

final class GameEditorForms {
    private static final int UNASSIGNED = InputEngine.Joystick.NO_SPRINT_KEY;

    static View build(Context context, Profiles.Profile working, Object marker, boolean isNew, Runnable done) {
        GameEditorForms form = new GameEditorForms(context, done);
        if (marker instanceof Profiles.Rule) return form.rule(working, (Profiles.Rule) marker, isNew);
        if (marker instanceof Profiles.Dial) return form.dial(working, (Profiles.Dial) marker, isNew);
        if (marker instanceof Profiles.Look) return form.look(working, (Profiles.Look) marker, isNew);
        if (marker instanceof Profiles.WheelDrag) return form.wheelDrag(working, (Profiles.WheelDrag) marker, isNew);
        if (marker instanceof Profiles.ZoomSlider) return form.zoomSlider(working, (Profiles.ZoomSlider) marker, isNew);
        throw new IllegalArgumentException("游戏内编辑项无效");
    }

    private final Context context;
    private final Runnable done;
    private final PaletteLayout sheet;
    private final LinearLayout fields;

    private GameEditorForms(Context context, Runnable done) {
        this.context = context;
        this.done = done;
        sheet = new PaletteLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.onPalette(colors -> sheet.setBackground(MainActivity.background(colors.surface, 16, context)));
        sheet.setClipToOutline(true);
        sheet.setFocusableInTouchMode(true);
        sheet.setDescendantFocusability(LinearLayout.FOCUS_BEFORE_DESCENDANTS);
        fields = column();
        fields.setPadding(dp(16), 0, dp(16), dp(8));
    }

    private View rule(Profiles.Profile working, Profiles.Rule rule, boolean isNew) {
        title("按键设置");
        KeyField key = keyField("按键", rule.keyCode, false, true);
        fields.addView(key.view);

        RadioGroup mode = new RadioGroup(context);
        RadioButton hold = option(mode, "按住触控");
        RadioButton click = option(mode, "按下点按");
        RadioButton repeat = option(mode, "按住连点");
        RadioButton release = option(mode, "仅释放时点击");
        mode.check(rule.releaseOnly ? release.getId() : rule.repeatInterval > 0 ? repeat.getId() : rule.tapOnDown ? click.getId() : hold.getId());
        fields.addView(mode);

        LinearLayout repeatFields = row();
        EditText repeatDelay = weightedNumber(repeatFields, "连点首发延时（ms）", Long.toString(rule.repeatDelay), false);
        long interval = rule.repeatInterval > 0 ? rule.repeatInterval : InputEngine.Binding.DEFAULT_TURBO_INTERVAL_MS;
        EditText repeatInterval = weightedNumber(repeatFields, "连点间隔（ms）", Long.toString(interval), false);
        fields.addView(repeatFields);

        LinearLayout triggerFields = column();
        triggerFields.addView(label("按下动作触发时机", colors -> colors.mutedText, 13));
        RadioGroup trigger = new RadioGroup(context);
        trigger.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton immediate = option(trigger, "立即");
        RadioButton longPress = option(trigger, "长按");
        RadioButton doublePress = option(trigger, "双击");
        trigger.check(rule.timing == InputEngine.PressTiming.LONG_PRESS ? longPress.getId()
                : rule.timing == InputEngine.PressTiming.DOUBLE_PRESS ? doublePress.getId() : immediate.getId());
        triggerFields.addView(trigger);
        LinearLayout triggerDelays = row();
        EditText longDelay = weightedNumber(triggerDelays, "长按时间（ms）", Long.toString(rule.longPressDelay), false);
        EditText doubleWindow = weightedNumber(triggerDelays, "双击间隔上限（ms）", Long.toString(rule.doublePressWindow), false);
        triggerFields.addView(triggerDelays);
        fields.addView(triggerFields);

        Switch extra = toggle("释放时额外点击一次", rule.tapOnRelease && !rule.releaseOnly);
        Switch cursor = toggle("按下时切换鼠标光标隐藏状态", rule.toggleMouse);
        MouseHoldFields mouseHold = new MouseHoldFields(context, working, rule);
        fields.addView(mouseHold.view);
        Position position = position(rule.x, rule.y);
        EditText touchRadius = addNumber(fields, "触发内圈半径（%）", percent(rule.touchRadiusFraction), true);
        fields.addView(label("按圆形标记的半径计算，触控在内圈随机取点。设为 0 时固定在圆心。", colors -> colors.mutedText, 13));
        Runnable updateMode = () -> {
            int selected = mode.getCheckedRadioButtonId();
            repeatFields.setVisibility(selected == repeat.getId() ? View.VISIBLE : View.GONE);
            triggerFields.setVisibility(selected == release.getId() ? View.GONE : View.VISIBLE);
            extra.setEnabled(selected != release.getId());
        };
        Runnable updateTrigger = () -> {
            ((View) longDelay.getParent()).setVisibility(trigger.getCheckedRadioButtonId() == longPress.getId() ? View.VISIBLE : View.GONE);
            ((View) doubleWindow.getParent()).setVisibility(trigger.getCheckedRadioButtonId() == doublePress.getId() ? View.VISIBLE : View.GONE);
        };
        mode.setOnCheckedChangeListener((group, id) -> updateMode.run());
        trigger.setOnCheckedChangeListener((group, id) -> updateTrigger.run());
        updateMode.run();
        updateTrigger.run();

        return finish(isNew ? null : () -> working.rules.remove(rule), () -> {
            if (isNew && working.rules.size() >= 100) throw new IllegalArgumentException("每个布局最多支持 100 条按键规则");
            int newKey = key.read();
            float x = position.x(), y = position.y();
            float touchRadiusFraction = decimal(touchRadius, "触发内圈半径", 0, 100) / 100f;
            int selected = mode.getCheckedRadioButtonId();
            boolean releaseOnly = selected == release.getId();
            int timing = releaseOnly ? immediate.getId() : trigger.getCheckedRadioButtonId();
            InputEngine.MouseLookOnHold mouseLookOnHold = mouseHold.read(selected == hold.getId() && timing == immediate.getId());
            long firstRepeat = selected == repeat.getId() ? whole(repeatDelay, "连点首发延时", 0, 10000) : rule.repeatDelay;
            long nextRepeat = selected == repeat.getId() ? whole(repeatInterval, "连点间隔", (int) Math.min(interval, 20), 10000) : 0;
            long pressDelay = timing == longPress.getId() ? whole(longDelay, "长按时间", 1, 10000) : rule.longPressDelay;
            long pressWindow = timing == doublePress.getId() ? whole(doubleWindow, "双击间隔上限", 1, 10000) : rule.doublePressWindow;

            rule.keyCode = newKey;
            rule.x = x;
            rule.y = y;
            rule.touchRadiusFraction = touchRadiusFraction;
            rule.tapOnDown = selected == click.getId() || selected == repeat.getId();
            rule.releaseOnly = releaseOnly;
            rule.tapOnRelease = releaseOnly || extra.isChecked();
            rule.toggleMouse = cursor.isChecked();
            rule.mouseLookOnHold = mouseLookOnHold;
            rule.repeatDelay = firstRepeat;
            rule.repeatInterval = nextRepeat;
            rule.timing = timing == longPress.getId() ? InputEngine.PressTiming.LONG_PRESS
                    : timing == doublePress.getId() ? InputEngine.PressTiming.DOUBLE_PRESS : InputEngine.PressTiming.IMMEDIATE;
            rule.longPressDelay = pressDelay;
            rule.doublePressWindow = pressWindow;
            if (isNew) working.rules.add(rule);
            working.ensureMouseLookRegion();
        });
    }

    private View dial(Profiles.Profile working, Profiles.Dial dial, boolean isNew) {
        title("WASD 摇杆");
        Position position = position(dial.x, dial.y);
        LinearLayout radius = row();
        EditText inner = weightedNumber(radius, "内圈半径（%）", percent(dial.inner), true);
        EditText outer = weightedNumber(radius, "外圈半径（%）", percent(dial.outer), true);
        fields.addView(radius);
        Switch sprint = toggle("长按前进键自动进入外圈", dial.sprint);
        EditText delay = addNumber(fields, "前进键持续时间（ms）", Long.toString(dial.delay), false);
        delay.setEnabled(sprint.isChecked());
        sprint.setOnCheckedChangeListener((view, checked) -> delay.setEnabled(checked));

        KeyField manual = keyField("手动冲刺键（可留空）", dial.sprintKey, true, false);
        fields.addView(manual.view);
        KeyField up = keyField("前进", dial.up, false, false);
        KeyField down = keyField("后退", dial.down, false, false);
        KeyField left = keyField("向左", dial.left, false, false);
        KeyField right = keyField("向右", dial.right, false, false);
        fields.addView(up.view);
        fields.addView(down.view);
        fields.addView(left.view);
        fields.addView(right.view);

        return finish(isNew ? null : () -> working.dial = null, () -> {
            float x = position.x(), y = position.y();
            float innerRadius = decimal(inner, "内圈半径", .5f, 100f) / 100f;
            float outerRadius = decimal(outer, "外圈半径", .5f, 100f) / 100f;
            int upKey = up.read(), downKey = down.read(), leftKey = left.read(), rightKey = right.read();
            int sprintKey = manual.read();
            long holdTime = sprint.isChecked() ? whole(delay, "前进键持续时间", 0, 10000) : dial.delay;
            if (outerRadius < innerRadius) throw new IllegalArgumentException("外圈半径不能小于内圈半径");
            if ((sprint.isChecked() || sprintKey != UNASSIGNED) && outerRadius == innerRadius) {
                throw new IllegalArgumentException("启用冲刺时，外圈半径必须大于内圈半径");
            }
            Set<Integer> directions = new HashSet<>();
            directions.add(upKey);
            directions.add(downKey);
            directions.add(leftKey);
            directions.add(rightKey);
            if (directions.size() != 4 || directions.contains(sprintKey)) throw new IllegalArgumentException("方向键和手动冲刺键须各不相同");

            dial.x = x;
            dial.y = y;
            dial.inner = innerRadius;
            dial.outer = outerRadius;
            dial.sprint = sprint.isChecked();
            dial.delay = holdTime;
            dial.up = upKey;
            dial.down = downKey;
            dial.left = leftKey;
            dial.right = rightKey;
            dial.sprintKey = sprintKey;
            working.dial = dial;
        });
    }

    private View look(Profiles.Profile working, Profiles.Look look, boolean isNew) {
        title("鼠标视角区域");
        fields.addView(label("将圆形区域放在游戏中可拖动视角的位置。", colors -> colors.mutedText, 14));
        Position position = position(look.x, look.y);
        EditText radius = addNumber(fields, "半径（屏幕短边 %）", percent(look.radius), true);
        fields.addView(label("此布局倍率与全局鼠标灵敏度相乘，影响视角和按住拖动。", colors -> colors.mutedText, 13));
        EditText sensitivity = addNumber(fields, "布局灵敏度倍率", display(look.sensitivity), true);
        return finish(isNew ? null : working::removeMouseLookRegion, () -> {
            float x = position.x(), y = position.y();
            float newRadius = decimal(radius, "半径", .5f, 100f) / 100f;
            float multiplier = decimal(sensitivity, "布局灵敏度倍率", .05f, 20f);
            look.x = x;
            look.y = y;
            look.radius = newRadius;
            look.sensitivity = multiplier;
            working.look = look;
        });
    }

    private View wheelDrag(Profiles.Profile working, Profiles.WheelDrag drag, boolean isNew) {
        title("滚轮拖动");
        fields.addView(label("选定滚轮的触发方向，再在画布上移动起点和终点。", colors -> colors.mutedText, 14));
        if (working.zoomSlider != null) {
            fields.addView(label("此布局已配置倍率调焦，滚轮当前用于调焦。", colors -> colors.mutedText, 13));
        }
        RadioGroup direction = new RadioGroup(context);
        direction.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton up = option(direction, "滚轮向上");
        RadioButton down = option(direction, "滚轮向下");
        direction.check(drag.up ? up.getId() : down.getId());
        fields.addView(direction);

        fields.addView(label("起点", colors -> colors.text, 14));
        Position start = position(drag.startX, drag.startY);
        fields.addView(label("终点", colors -> colors.text, 14));
        Position end = position(drag.endX, drag.endY);
        EditText duration = addNumber(fields, "拖动时长（ms）", Long.toString(drag.durationMs), false);

        return finish(isNew ? null : () -> working.wheelDrags.remove(drag), () -> {
            if (isNew && working.wheelDrags.size() >= Profiles.MAX_WHEEL_DRAGS) {
                throw new IllegalArgumentException("每个布局最多支持 " + Profiles.MAX_WHEEL_DRAGS + " 条滚轮拖动");
            }
            float startX = start.x(), startY = start.y(), endX = end.x(), endY = end.y();
            if (startX == endX && startY == endY) throw new IllegalArgumentException("拖动的起点和终点需要分开");
            long length = whole(duration, "拖动时长", Profiles.WheelDrag.MIN_DURATION_MS, Profiles.WheelDrag.MAX_DURATION_MS);
            drag.up = direction.getCheckedRadioButtonId() == up.getId();
            drag.startX = startX;
            drag.startY = startY;
            drag.endX = endX;
            drag.endY = endY;
            drag.durationMs = length;
            if (isNew) working.wheelDrags.add(drag);
        });
    }

    private View zoomSlider(Profiles.Profile working, Profiles.ZoomSlider zoom, boolean isNew) {
        title("倍率调焦");
        fields.addView(label("请在游戏内显示倍率滑条时转动滚轮。向上增加倍率，向下减小倍率。", colors -> colors.mutedText, 14));
        fields.addView(label("把高倍和低倍两个标记放在白色滑块中心能到达的轨道两端。", colors -> colors.mutedText, 14));
        fields.addView(label("高倍端", colors -> colors.text, 14));
        Position high = position(zoom.highX, zoom.highY);
        fields.addView(label("低倍端", colors -> colors.text, 14));
        Position low = position(zoom.lowX, zoom.lowY);
        LinearLayout levels = row();
        EditText steps = weightedNumber(levels, "分几格滚完整条", Integer.toString(zoom.steps), false);
        EditText initial = weightedNumber(levels, "白块起始位置（%）", Integer.toString(zoom.startPercent), false);
        fields.addView(levels);
        fields.addView(label("0% 是低倍端，100% 是高倍端。请与游戏里白块起始位置对齐。", colors -> colors.mutedText, 13));
        KeyField reset = keyField("校准键（可留空）", zoom.resetKey, true, false);
        fields.addView(reset.view);
        fields.addView(label("白块回到起始位置后，按校准键同步应用记录。此布局的滚轮优先用于倍率调焦。", colors -> colors.mutedText, 13));

        return finish(isNew ? null : () -> working.zoomSlider = null, () -> {
            float highX = high.x(), highY = high.y(), lowX = low.x(), lowY = low.y();
            if (highX == lowX && highY == lowY) throw new IllegalArgumentException("高倍和低倍两个端点需要分开");
            int stepCount = whole(steps, "滚轮格数", Profiles.ZoomSlider.MIN_STEPS, Profiles.ZoomSlider.MAX_STEPS);
            int startPercent = whole(initial, "白块起始位置", 0, 100);
            int resetKey = reset.read();
            zoom.highX = highX;
            zoom.highY = highY;
            zoom.lowX = lowX;
            zoom.lowY = lowY;
            zoom.steps = stepCount;
            zoom.startPercent = startPercent;
            zoom.resetKey = resetKey;
            working.zoomSlider = zoom;
        });
    }

    private View finish(Runnable delete, Runnable apply) {
        ScrollView body = new ScrollView(context);
        body.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        body.addView(fields, new ScrollView.LayoutParams(-1, -2));
        sheet.addView(body, new LinearLayout.LayoutParams(-1, -2, 1));

        LinearLayout footer = column();
        footer.setPadding(dp(16), dp(4), dp(16), dp(10));
        sheet.onPalette(colors -> footer.setBackgroundColor(colors.surface));
        TextView error = label("", colors -> colors.text, 14);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setVisibility(View.GONE);
        footer.addView(error);
        LinearLayout actions = row();
        if (delete != null) addWeighted(actions, button("删除", false, () -> runFormAction(delete, error)));
        addWeighted(actions, button("取消", false, done));
        addWeighted(actions, button("应用", true, () -> runFormAction(apply, error)));
        footer.addView(actions);
        sheet.addView(footer);
        return sheet;
    }

    private void runFormAction(Runnable action, TextView error) {
        try {
            action.run();
        } catch (IllegalArgumentException invalid) {
            error.setText(invalid.getMessage());
            error.setVisibility(View.VISIBLE);
            return;
        }
        done.run();
    }

    static final class MouseHoldFields {
        final LinearLayout view;
        private final Switch enabled;
        private final RadioButton dragKey;

        MouseHoldFields(Context context, Profiles.Profile profile, Profiles.Rule rule) {
            PaletteLayout controls = new PaletteLayout(context);
            view = controls;
            view.setOrientation(LinearLayout.VERTICAL);

            enabled = new Switch(context);
            enabled.setText("按住时读取鼠标移动");
            controls.onPalette(colors -> applySwitchColors(enabled, colors));
            enabled.setMinHeight(Math.round(48 * context.getResources().getDisplayMetrics().density));
            enabled.setChecked(rule.mouseLookOnHold != InputEngine.MouseLookOnHold.OFF);
            view.addView(enabled);

            RadioGroup routes = new RadioGroup(context);
            RadioButton region = route(routes, "使用鼠标视角区域");
            dragKey = route(routes, "从该按键位置拖动");
            controls.onPalette(colors -> {
                applyRadioColors(region, colors);
                applyRadioColors(dragKey, colors);
            });
            routes.check(rule.mouseLookOnHold == InputEngine.MouseLookOnHold.DRAG_KEY ? dragKey.getId() : region.getId());
            view.addView(routes);

            TextView help = new TextView(context);
            controls.onPalette(colors -> help.setTextColor(colors.mutedText));
            help.setTextSize(13);
            view.addView(help);
            Runnable update = () -> {
                int visibility = enabled.isChecked() ? View.VISIBLE : View.GONE;
                routes.setVisibility(visibility);
                help.setVisibility(visibility);
                if (routes.getCheckedRadioButtonId() == dragKey.getId()) {
                    help.setText("适合需要按住图标拖动的视角键。触控动作须使用按住触控、立即触发。");
                } else if (profile.look == null) {
                    help.setText("保存按键时会添加一个可拖动的默认视角区域。");
                } else {
                    help.setText("按住此键时，鼠标会在视角区域内拖动。");
                }
            };
            enabled.setOnCheckedChangeListener((button, checked) -> update.run());
            routes.setOnCheckedChangeListener((group, selected) -> update.run());
            update.run();
        }

        InputEngine.MouseLookOnHold read(boolean isImmediateTouchHold) {
            if (!enabled.isChecked()) return InputEngine.MouseLookOnHold.OFF;
            if (!dragKey.isChecked()) return InputEngine.MouseLookOnHold.LOOK_REGION;
            if (!isImmediateTouchHold) throw new IllegalArgumentException("从按键位置拖动须使用按住触控、立即触发");
            return InputEngine.MouseLookOnHold.DRAG_KEY;
        }

        private static RadioButton route(RadioGroup group, String title) {
            RadioButton button = new RadioButton(group.getContext());
            button.setId(View.generateViewId());
            button.setText(title);
            group.addView(button);
            return button;
        }
    }

    private KeyField keyField(String name, int initial, boolean optional, boolean mouseChoices) {
        LinearLayout holder = column();
        holder.addView(label(name, colors -> colors.mutedText, 13));
        LinearLayout pick = row();
        String code = initial == UNASSIGNED ? "" : Integer.toString(initial);
        EditText number = input(code, false);
        number.setHint("键码");
        number.setContentDescription(name + "键码");
        Button listen = button(keyLabel(code, optional), false, null);
        listen.setContentDescription(name + "，点按录入实体键");
        boolean[] waiting = {false};
        int[] pressed = {KeyEvent.KEYCODE_UNKNOWN, -1};
        java.util.function.IntConsumer choose = key -> {
            waiting[0] = false;
            String selected = key == UNASSIGNED ? "" : Integer.toString(key);
            number.setText(selected);
            listen.setText(keyLabel(selected, optional));
        };
        listen.setOnClickListener(v -> {
            InputMethodManager keyboard = context.getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(number.getWindowToken(), 0);
            waiting[0] = true;
            pressed[0] = KeyEvent.KEYCODE_UNKNOWN;
            listen.setText("请按实体键");
            listen.setFocusableInTouchMode(true);
            if (!listen.requestFocus()) {
                waiting[0] = false;
                listen.setFocusableInTouchMode(false);
                listen.setText(keyLabel(number.getText().toString(), optional));
            }
        });
        listen.setOnFocusChangeListener((view, focused) -> {
            if (!focused) {
                listen.setFocusableInTouchMode(false);
                if (!waiting[0]) return;
                waiting[0] = false;
                listen.setText(keyLabel(number.getText().toString(), optional));
            }
        });
        listen.setOnKeyListener((view, key, event) -> {
            if (!waiting[0] || key == KeyEvent.KEYCODE_UNKNOWN || key == KeyEvent.KEYCODE_BACK || event.getDeviceId() < 0
                    || !(event.isFromSource(InputDevice.SOURCE_KEYBOARD) || event.isFromSource(InputDevice.SOURCE_GAMEPAD))) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                pressed[0] = key;
                pressed[1] = event.getDeviceId();
            } else if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()
                    && pressed[0] == key && pressed[1] == event.getDeviceId()) {
                choose.accept(key);
            }
            return true;
        });
        number.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                listen.setText(keyLabel(value.toString(), optional));
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        addWeighted(pick, listen);
        pick.addView(number, new LinearLayout.LayoutParams(dp(72), -2));
        if (optional) pick.addView(button("清除", false, () -> choose.accept(UNASSIGNED)));
        holder.addView(pick);
        if (mouseChoices) {
            LinearLayout mouse = row();
            addWeighted(mouse, button("左键", false, () -> choose.accept(Profiles.MOUSE_LEFT)));
            addWeighted(mouse, button("右键", false, () -> choose.accept(Profiles.MOUSE_RIGHT)));
            addWeighted(mouse, button("中键", false, () -> choose.accept(Profiles.MOUSE_MIDDLE)));
            addWeighted(mouse, button("侧键 1", false, () -> choose.accept(Profiles.MOUSE_BACK)));
            addWeighted(mouse, button("侧键 2", false, () -> choose.accept(Profiles.MOUSE_FORWARD)));
            holder.addView(mouse);
        }
        return new KeyField(holder, number, name, optional);
    }

    private String keyLabel(String code, boolean optional) {
        try { return "录入 · " + Profiles.keyName(Integer.parseInt(code)); }
        catch (NumberFormatException invalid) { return optional ? "录入按键" : "录入实体键"; }
    }

    private void title(String text) {
        TextView title = label(text, colors -> colors.text, 21);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        title.setPadding(dp(16), dp(14), dp(16), dp(8));
        sheet.addView(title);
    }

    private Position position(float x, float y) {
        LinearLayout line = row();
        EditText horizontal = weightedNumber(line, "横向位置（%）", percent(x), true);
        EditText vertical = weightedNumber(line, "纵向位置（%）", percent(y), true);
        fields.addView(line);
        return new Position(horizontal, vertical);
    }

    private EditText weightedNumber(LinearLayout row, String label, String value, boolean decimal) {
        LinearLayout column = column();
        addWeighted(row, column);
        return addNumber(column, label, value, decimal);
    }

    private EditText addNumber(LinearLayout parent, String name, String value, boolean decimal) {
        parent.addView(label(name, colors -> colors.mutedText, 13));
        EditText input = input(value, decimal);
        input.setContentDescription(name);
        parent.addView(input, new LinearLayout.LayoutParams(-1, -2));
        return input;
    }

    private EditText input(String value, boolean decimal) {
        EditText input = new EditText(context);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        input.setSingleLine(true);
        input.setSelectAllOnFocus(true);
        input.setText(value);
        input.setTextSize(15);
        sheet.onPalette(colors -> {
            input.setTextColor(enabledText(colors));
            input.setHintTextColor(colors.mutedText);
            input.setHighlightColor(colors.surfaceVariant);
            input.setBackgroundTintList(new ColorStateList(new int[][] {
                new int[] {android.R.attr.state_focused}, new int[0]
            }, new int[] {colors.primary, colors.outline}));
            if (input.getTextCursorDrawable() != null) {
                android.graphics.drawable.Drawable cursor = input.getTextCursorDrawable().mutate();
                cursor.setTint(colors.primary);
                input.setTextCursorDrawable(cursor);
            }
        });
        return input;
    }

    private Switch toggle(String title, boolean checked) {
        Switch toggle = new Switch(context);
        toggle.setText(title);
        sheet.onPalette(colors -> applySwitchColors(toggle, colors));
        toggle.setMinHeight(dp(44));
        toggle.setChecked(checked);
        fields.addView(toggle);
        return toggle;
    }

    private RadioButton option(RadioGroup group, String text) {
        RadioButton option = new RadioButton(context);
        option.setId(View.generateViewId());
        option.setText(text);
        sheet.onPalette(colors -> applyRadioColors(option, colors));
        group.addView(option);
        return option;
    }

    private Button button(String text, boolean primary, Runnable onClick) {
        Button button = new Button(context);
        button.setText(text);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setMinimumWidth(0);
        button.setMinWidth(0);
        button.setMinHeight(dp(44));
        button.setPadding(dp(6), dp(6), dp(6), dp(6));
        sheet.onPalette(colors -> applyButtonColors(button, primary, colors));
        if (onClick != null) button.setOnClickListener(v -> onClick.run());
        return button;
    }

    private TextView label(String text, ToIntFunction<UiPalette> color, int size) {
        TextView label = new TextView(context);
        label.setText(text);
        sheet.onPalette(colors -> label.setTextColor(color.applyAsInt(colors)));
        label.setTextSize(size);
        label.setPadding(0, dp(4), 0, dp(4));
        return label;
    }

    static void applyButtonColors(Button button, boolean primary, UiPalette colors) {
        button.setBackgroundTintList(ColorStateList.valueOf(primary ? colors.primary : colors.surfaceVariant));
        button.setTextColor(primary ? colors.onPrimary : colors.onSurfaceVariant);
    }

    private static ColorStateList enabledText(UiPalette colors) {
        return new ColorStateList(new int[][] {new int[] {-android.R.attr.state_enabled}, new int[0]},
                new int[] {colors.mutedText, colors.text});
    }

    private static void applyRadioColors(RadioButton option, UiPalette colors) {
        option.setTextColor(enabledText(colors));
        option.setButtonTintList(checkedTint(colors.primary, colors.mutedText, colors.outline));
    }

    private static void applySwitchColors(Switch toggle, UiPalette colors) {
        toggle.setTextColor(enabledText(colors));
        toggle.setThumbTintList(checkedTint(colors.onPrimary, colors.mutedText, colors.outline));
        toggle.setTrackTintList(checkedTint(colors.primary, colors.surfaceVariant,
                UiPalette.withAlpha(colors.outline, 128)));
    }

    private static ColorStateList checkedTint(int checked, int unchecked, int disabled) {
        return new ColorStateList(new int[][] {new int[] {-android.R.attr.state_enabled},
                new int[] {android.R.attr.state_checked}, new int[0]}, new int[] {disabled, checked, unchecked});
    }

    static final class PaletteLayout extends LinearLayout {
        private final List<Consumer<UiPalette>> paletteUpdates = new ArrayList<>();
        private UiPalette palette;

        PaletteLayout(Context context) {
            super(context);
            palette = new UiPalette(context);
        }

        void onPalette(Consumer<UiPalette> update) {
            paletteUpdates.add(update);
            update.accept(palette);
        }

        UiPalette palette() { return palette; }

        @Override protected void onConfigurationChanged(Configuration configuration) {
            super.onConfigurationChanged(configuration);
            palette = new UiPalette(getContext());
            for (Consumer<UiPalette> update : paletteUpdates) update.accept(palette);
        }
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private void addWeighted(LinearLayout row, View child) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) params.setMarginStart(dp(5));
        row.addView(child, params);
    }

    private int dp(int value) { return Math.round(context.getResources().getDisplayMetrics().density * value); }

    private static float decimal(EditText input, String name, float minimum, float maximum) {
        try {
            float number = Float.parseFloat(input.getText().toString().trim().replace(',', '.'));
            if (Float.isFinite(number) && number >= minimum && number <= maximum) return number;
        } catch (NumberFormatException invalid) {
            // The error message below is also used for missing values.
        }
        throw new IllegalArgumentException(name + "须在 " + display(minimum) + "–" + display(maximum) + " 之间");
    }

    private static int whole(EditText input, String name, int minimum, int maximum) {
        try {
            int number = Integer.parseInt(input.getText().toString().trim());
            if (number >= minimum && number <= maximum) return number;
        } catch (NumberFormatException invalid) {
            // The error message below is also used for missing values.
        }
        throw new IllegalArgumentException(name + "须为 " + minimum + "–" + maximum + " 之间的整数");
    }

    private static String percent(float value) {
        return new DecimalFormat("0.####", DecimalFormatSymbols.getInstance(Locale.ROOT)).format((double) value * 100);
    }

    private static String display(float value) {
        return new DecimalFormat("0.######", DecimalFormatSymbols.getInstance(Locale.ROOT)).format(value);
    }

    private static final class Position {
        final EditText horizontal;
        final EditText vertical;

        Position(EditText horizontal, EditText vertical) {
            this.horizontal = horizontal;
            this.vertical = vertical;
        }

        float x() { return decimal(horizontal, "横向位置", 0, 100) / 100f; }
        float y() { return decimal(vertical, "纵向位置", 0, 100) / 100f; }
    }

    private static final class KeyField {
        final View view;
        final EditText number;
        final String name;
        final boolean optional;

        KeyField(View view, EditText number, String name, boolean optional) {
            this.view = view;
            this.number = number;
            this.name = name;
            this.optional = optional;
        }

        int read() {
            if (optional && number.getText().toString().trim().isEmpty()) return UNASSIGNED;
            return whole(number, name, 1, 1000);
        }
    }
}
