package dev.wuling.essentials;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/** Debug-only adb-triggerable touch probe; DUMP-guarded in the debug manifest. */
public final class CastProbeReceiver extends BroadcastReceiver {
    public static final String ACTION = "dev.wuling.essentials.action.PROBE_TOUCH";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) {
            return;
        }
        Bundle extras = intent.getExtras();
        String mode = extras == null ? "tap" : extras.getString("mode", "tap");
        double x = extras == null ? 880 : extras.getDouble("x", 880);
        double y = extras == null ? 360 : extras.getDouble("y", 360);
        int duration = extras == null ? 800 : extras.getInt("duration", 800);
        String result = CastTouchProbe.send(context, mode, x, y, duration);
        Log.i("CastProbeReceiver", result);
    }
}
