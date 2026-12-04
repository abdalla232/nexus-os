package com.nexus.runtime;

import android.app.Activity;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.widget.TextView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.graphics.Color;
import android.graphics.Typeface;
import java.io.File;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class RuntimeActivity extends Activity {
    private TextView output;
    private Button run;
    private volatile boolean closed;
    private volatile java.lang.Process active;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(20 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad*2, pad, pad);
        layout.setBackgroundColor(Color.rgb(238,232,255));
        TextView title = new TextView(this);
        title.setTextSize(24); title.setTextColor(Color.rgb(57,45,90));
        title.setText("Nexus Runtime — Core Lab");
        layout.addView(title);
        TextView description = new TextView(this);
        description.setText("Local system shell test only. No Termux packages, network or remote command interface.\nPackage: " + getPackageName() + "\nAndroid UID: " + Process.myUid());
        layout.addView(description);
        run = new Button(this); run.setText("Run local shell test"); layout.addView(run);
        output = new TextView(this); output.setTextSize(14); output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true); output.setText("Ready");
        ScrollView scroller = new ScrollView(this); scroller.addView(output);
        layout.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
        run.setOnClickListener(v -> {
            run.setEnabled(false);
            output.setText("Starting /system/bin/sh...");
            new Thread(this::runTest, "nexus-local-probe").start();
        });
    }

    private void runTest() {
        long started = SystemClock.elapsedRealtime();
        String result;
        java.lang.Process p = null;
        try {
            File home = new File(getFilesDir(), "home");
            File tmp = new File(getCacheDir(), "runtime-tmp");
            if ((!home.isDirectory() && !home.mkdirs()) || (!tmp.isDirectory() && !tmp.mkdirs()))
                throw new IllegalStateException("Cannot create private workspace");
            if (closed) return;
            // Fixed command only. No input from intents, Binder, network or user text.
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c",
                "printf 'NEXUS_SHELL_OK\\n'; printf 'UID='; /system/bin/id -u; printf 'HOME=%s\\n' \"$HOME\"; printf 'PWD='; pwd; printf 'ARCH='; /system/bin/uname -m");
            pb.directory(home); pb.redirectErrorStream(true);
            Map<String,String> env = pb.environment();
            env.clear(); env.put("PATH", "/system/bin"); env.put("HOME", home.getAbsolutePath());
            env.put("TMPDIR", tmp.getAbsolutePath()); env.put("LANG", "C");
            p = pb.start(); active = p;
            if (closed) { p.destroyForcibly(); return; }
            p.getOutputStream().close();
            // Fixed commands produce a tiny bounded output, so wait before reading.
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly(); throw new IllegalStateException("Shell timeout");
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                byte[] buf = new byte[1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (bytes.size()+n > 8192) throw new IllegalStateException("Output limit");
                    bytes.write(buf,0,n);
                }
            }
            String text = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            boolean ok = p.exitValue()==0 && text.contains("NEXUS_SHELL_OK\n") &&
                text.contains("UID="+Process.myUid()+"\n") &&
                text.contains("PWD="+home.getAbsolutePath()+"\n");
            result = text + "\nExit: " + p.exitValue() + "\nTime: " + (SystemClock.elapsedRealtime()-started) + " ms\n" +
                (ok ? "LOCAL SHELL PASS" : "LOCAL SHELL INCONCLUSIVE");
        } catch (Exception e) {
            result = "LOCAL SHELL FAILED: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            if (p != null && p.isAlive()) p.destroyForcibly();
            active = null;
        }
        final String message = result;
        runOnUiThread(() -> { if (!closed) { output.setText(message); run.setEnabled(true); } });
    }
    @Override public void onDestroy() {
        closed = true;
        java.lang.Process p = active;
        if (p != null && p.isAlive()) p.destroyForcibly();
        super.onDestroy();
    }
}
