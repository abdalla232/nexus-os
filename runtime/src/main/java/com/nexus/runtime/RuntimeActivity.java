package com.nexus.runtime;

import android.app.Activity;
import android.os.Bundle;
import android.os.Process;
import android.widget.TextView;
import android.graphics.Color;

public final class RuntimeActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        int pad = (int)(24 * getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad * 2, pad, pad);
        text.setTextSize(20);
        text.setTextColor(Color.rgb(57, 45, 90));
        text.setBackgroundColor(Color.rgb(238, 232, 255));
        text.setText("Nexus Runtime\n\nFoundation V0.4\n\nPackage: " + getPackageName()
            + "\nUID: " + Process.myUid() + "\n\nPrivate Android sandbox\nBinder probe only\nNo shell, network or agent permissions");
        setContentView(text);
    }
}
