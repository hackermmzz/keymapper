package dev.codex.wasdoplus;

import android.os.ParcelFileDescriptor;
import android.view.MotionEvent;

interface IWasdoInputService {
    boolean ready() = 0;
    boolean inject(in MotionEvent event, int targetUid) = 1;
    String foregroundPackage() = 2;
    @nullable ParcelFileDescriptor openInputEvents() = 3;
    void closeInputEvents() = 4;
    void destroy() = 16777114;
}
