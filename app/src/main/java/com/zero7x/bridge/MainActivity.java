package com.zero7x.bridge;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setBackgroundColor(Color.parseColor("#111111"));
        l.setPadding(60, 60, 60, 60);

        TextView t = new TextView(this);
        t.setText("ZERO7X CONTROL BRIDGE\n\nAPI Port: 8080\nStatus: " + (BridgeAccessibilityService.running ? "RUNNING" : "OFF (Enable Accessibility)"));
        t.setTextColor(Color.WHITE);
        t.setTextSize(18);
        t.setGravity(Gravity.CENTER);
        l.addView(t);

        Button btn = new Button(this);
        btn.setText("Enable Accessibility Service");
        btn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        l.addView(btn);
        setContentView(l);
    }
}
