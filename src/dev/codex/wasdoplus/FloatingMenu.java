package dev.codex.wasdoplus;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.RippleDrawable;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** In-game actions anchored to the floating ball's last position. */
final class FloatingMenu {
    private final InputBridge bridge;
    private MenuLayer layer;

    FloatingMenu(InputBridge bridge) {
        this.bridge = bridge;
    }

    void show(Rect anchor, boolean mouseHidden, Runnable dismiss, Runnable edit, Runnable toggle) {
        close();
        Context context = new ContextThemeWrapper(bridge.overlayContext(), R.style.AppTheme);
        MenuLayer menu = new MenuLayer(context, anchor, mouseHidden, dismiss, edit, toggle);
        menu.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}

            @Override public void onViewDetachedFromWindow(View view) {
                if (layer == view) dismiss.run();
            }
        });
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.setFitInsetsTypes(0);
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.setTitle("键映 Plus 悬浮菜单");
        bridge.addOverlay(menu, params);
        layer = menu;
        menu.requestFocus();
        menu.requestApplyInsets();
    }

    void close() {
        MenuLayer previous = layer;
        layer = null;
        if (previous != null) bridge.removeOverlay(previous);
    }

    private final class MenuLayer extends FrameLayout {
        private final Rect anchor;
        private final Runnable dismiss;
        private final LinearLayout card;
        private final int margin;

        MenuLayer(Context context, Rect anchor, boolean mouseHidden, Runnable dismiss,
                Runnable edit, Runnable toggle) {
            super(context);
            this.anchor = new Rect(anchor);
            this.dismiss = dismiss;
            margin = dp(context, 8);

            setFocusableInTouchMode(true);
            setBackgroundColor(0x29000000);
            setOnClickListener(view -> dismiss.run());
            setContentDescription("关闭悬浮菜单");
            setClipToPadding(false);
            applySafeInsets(bridge.overlaySafeInsets());
            setOnApplyWindowInsetsListener((view, insets) -> {
                Insets protectedArea = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                applySafeInsets(Insets.max(bridge.overlaySafeInsets(), protectedArea));
                return insets;
            });

            GameEditorForms.PaletteLayout actions = new GameEditorForms.PaletteLayout(context);
            card = actions;
            card.setOrientation(LinearLayout.VERTICAL);
            card.setClickable(true);
            card.setPadding(margin, margin, margin, margin);
            card.setElevation(dp(context, 8));
            Button cursor = button(context, mouseHidden ? "显示鼠标" : "隐藏鼠标", toggle);
            card.addView(cursor, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(-1, -2);
            editParams.topMargin = dp(context, 6);
            Button editLayout = button(context, "编辑布局", edit);
            card.addView(editLayout, editParams);
            actions.onPalette(colors -> {
                card.setBackground(MainActivity.background(colors.surface, 16, context));
                applyButtonColors(cursor, colors.primary, colors.onPrimary);
                applyButtonColors(editLayout, colors.surfaceVariant, colors.onSurfaceVariant);
            });
            addView(card, new FrameLayout.LayoutParams(-2, -2));
        }

        private void applySafeInsets(Insets insets) {
            setPadding(insets.left + margin, insets.top + margin,
                    insets.right + margin, insets.bottom + margin);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            card.getLayoutParams().width = Math.max(0, Math.min(available, dp(getContext(), 162)));
            super.onMeasure(widthSpec, heightSpec);
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int safeLeft = getPaddingLeft();
            int safeTop = getPaddingTop();
            int safeRight = right - left - getPaddingRight();
            int safeBottom = bottom - top - getPaddingBottom();
            int menuWidth = card.getMeasuredWidth();
            int menuHeight = card.getMeasuredHeight();
            int leftOfBall = anchor.left - margin - menuWidth;
            int rightOfBall = anchor.right + margin;
            int x;
            int y = anchor.centerY() - menuHeight / 2;
            if (anchor.isEmpty()) {
                x = (safeLeft + safeRight - menuWidth) / 2;
                y = (safeTop + safeBottom - menuHeight) / 2;
            } else if (leftOfBall >= safeLeft) {
                x = leftOfBall;
            } else if (rightOfBall + menuWidth <= safeRight) {
                x = rightOfBall;
            } else {
                x = anchor.centerX() - menuWidth / 2;
                int below = anchor.bottom + margin;
                y = below + menuHeight <= safeBottom ? below : anchor.top - margin - menuHeight;
            }
            x = Math.max(safeLeft, Math.min(x, safeRight - menuWidth));
            y = Math.max(safeTop, Math.min(y, safeBottom - menuHeight));
            card.layout(x, y, x + menuWidth, y + menuHeight);
        }

        @Override public boolean dispatchKeyEvent(KeyEvent event) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK || event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dismiss.run();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
    }

    private static Button button(Context context, String text, Runnable action) {
        Button button = new Button(context);
        button.setText(text);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(dp(context, 48));
        button.setMinHeight(dp(context, 48));
        button.setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4));
        button.setStateListAnimator(null);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private static void applyButtonColors(Button button, int color, int textColor) {
        button.setTextColor(textColor);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(UiPalette.withAlpha(textColor, 40)),
                MainActivity.background(color, 10, button.getContext()), null));
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
