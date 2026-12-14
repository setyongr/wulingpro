package dev.wuling.essentials;

import android.content.Context;
import android.util.Log;
import java.lang.reflect.Method;

/** Debug-only wrapper around the SDK's phone-to-HU touch injection API. */
public final class CastTouchProbe {
    private static final String TAG = "CastTouchProbe";
    private static final String MANAGER = "com.qinggan.qinglink.api.md.TouchManager";

    private CastTouchProbe() {
    }

    public static String send(Context context, String mode, double x, double y, int durationMs) {
        try {
            Class<?> manager = Class.forName(MANAGER);
            Class<?> init = Class.forName("com.qinggan.qinglink.api.OnInitListener");
            Class<?> connect = Class.forName("com.qinggan.qinglink.api.OnConnectListener");
            Object instance = manager.getMethod("getInstance", Context.class, init, connect)
                    .invoke(null, context.getApplicationContext(), null, null);
            if (instance == null) {
                return "manager unavailable";
            }
            Object result;
            if ("long".equals(mode)) {
                Method method = manager.getMethod("sendInjectHIDLongClick",
                        double.class, double.class, int.class);
                result = method.invoke(instance, x, y, durationMs <= 0 ? 800 : durationMs);
            } else if ("down".equals(mode)) {
                Method method = manager.getMethod("sendInjectHIDDown", double.class, double.class);
                result = method.invoke(instance, x, y);
            } else if ("up".equals(mode)) {
                Method method = manager.getMethod("sendInjectHIDUp", double.class, double.class);
                result = method.invoke(instance, x, y);
            } else {
                Method method = manager.getMethod("sendInjectHIDClick", double.class, double.class);
                result = method.invoke(instance, x, y);
            }
            Log.i(TAG, mode + " (" + x + "," + y + ") -> " + result);
            return mode + " (" + (int) x + "," + (int) y + ") -> " + result;
        } catch (Throwable t) {
            Throwable cause = t.getCause() == null ? t : t.getCause();
            Log.w(TAG, mode + " failed: " + cause);
            return mode + " failed: " + cause.getClass().getSimpleName()
                    + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
        }
    }
}
