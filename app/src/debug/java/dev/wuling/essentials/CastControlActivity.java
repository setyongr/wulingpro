package dev.wuling.essentials;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Debug-only manual test for the SDK's phone-to-HU touch injection.
 *
 * <p>This is experimental and must be used while parked. It sends one action
 * per press; it does not automate navigation or vehicle controls. The target
 * coordinates are in the head unit's cast display coordinate space.</p>
 */
public final class CastControlActivity extends Activity {
    private EditText xField;
    private EditText yField;
    private TextView log;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        setContentView(root);

        TextView title = new TextView(this);
        title.setText("Cast touch probe (debug)");
        title.setTextSize(22);
        title.setTextColor(Color.BLACK);
        root.addView(title);

        TextView note = new TextView(this);
        note.setText("Parked use only. One press sends one action. Coordinates are the head unit's cast display, not the phone. If the head unit does not react, the injection path may be inactive outside a vendor virtual-app/cast session.");
        note.setTextSize(14);
        note.setPadding(0, dp(8), 0, dp(12));
        root.addView(note);

        LinearLayout coordinates = new LinearLayout(this);
        coordinates.setOrientation(LinearLayout.HORIZONTAL);
        coordinates.setGravity(Gravity.CENTER_VERTICAL);
        xField = numberField("880");
        yField = numberField("360");
        coordinates.addView(label("X"));
        coordinates.addView(xField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        coordinates.addView(label("Y"));
        coordinates.addView(yField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(coordinates);

        root.addView(action("Tap", "tap"));
        root.addView(action("Long tap", "long"));
        root.addView(action("Touch down", "down"));
        root.addView(action("Touch up", "up"));
        root.addView(action("Swipe down from top", "swipe"));
        root.addView(action("Tap top-left 10,10", "topleft"));

        log = new TextView(this);
        log.setTextSize(13);
        log.setTextColor(Color.DKGRAY);
        log.setPadding(0, dp(12), 0, 0);
        log.setText("Ready. Enable vehicle services and connect/mirror first.");
        root.addView(log);
    }

    private Button action(String label, final String mode) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(v -> {
            double x = value(xField, mode.equals("topleft") ? 10 : 880);
            double y = value(yField, mode.equals("topleft") ? 10 : 360);
            if (mode.equals("swipe")) {
                cast("down", x, 2, 0);
                v.postDelayed(() -> cast("up", x, y, 0), 300L);
                log.setText("Swipe down from (x,2) to (x," + (int) y + ")");
                return;
            }
            cast(mode, x, y, 800);
        });
        return button;
    }

    private void cast(String mode, double x, double y, int duration) {
        log.setText(CastTouchProbe.send(this, mode, x, y, duration));
    }

    private EditText numberField(String value) {
        EditText field = new EditText(this);
        field.setText(value);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        field.setSelectAllOnFocus(true);
        return field;
    }

    private TextView label(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(15);
        view.setPadding(dp(8), 0, dp(8), 0);
        return view;
    }

    private double value(EditText field, double fallback) {
        try {
            return Double.parseDouble(field.getText().toString().trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }
}
