package dev.codex.wasdoplus;

import android.content.Context;

final class UiPalette {
    final int background;
    final int surface;
    final int surfaceVariant;
    final int text;
    final int mutedText;
    final int primary;
    final int onPrimary;
    final int onSurfaceVariant;
    final int outline;

    UiPalette(Context context) {
        background = context.getColor(R.color.app_background);
        surface = context.getColor(R.color.app_surface);
        surfaceVariant = context.getColor(R.color.app_surface_variant);
        text = context.getColor(R.color.app_text);
        mutedText = context.getColor(R.color.app_muted_text);
        primary = context.getColor(R.color.app_primary);
        onPrimary = context.getColor(R.color.app_on_primary);
        onSurfaceVariant = context.getColor(R.color.app_on_surface_variant);
        outline = context.getColor(R.color.app_outline);
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00ffffff) | (alpha << 24);
    }
}
