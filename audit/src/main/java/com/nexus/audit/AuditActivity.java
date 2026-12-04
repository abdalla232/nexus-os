package com.nexus.audit;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.nexus.ipc.IRuntimeProbe;

public final class AuditActivity extends Activity {
    private static final String RUNTIME = "com.nexus.runtime";
    private static final String PERM = "com.nexus.runtime.permission.PROBE";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView out;
    private Button run;
    private ServiceConnection conn;
    private boolean bound;
    private boolean ended;
    private int generation;
    private boolean same;
    private String header;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        same = getPackageName().endsWith(".samesigner");
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(24*getResources().getDisplayMetrics().density); l.setPadding(pad,pad*2,pad,pad);
        TextView title = new TextView(this); title.setTextSize(22);
        title.setText(same ? "Audit: same signer, wrong UID" : "Audit: no permission");
        l.addView(title);
        run = new Button(this); run.setText("Test denied access"); l.addView(run);
        out = new TextView(this); out.setTextSize(16); out.setTextIsSelectable(true); l.addView(out);
        setContentView(l); run.setOnClickListener(v -> test());
    }
    private void finishTest(int g, String msg) {
        if (g != generation || ended) return;
        ended = true; handler.removeCallbacksAndMessages(null);
        if (bound) { unbindService(conn); bound = false; }
        out.setText(header+"\n"+msg); run.setEnabled(true);
    }
    private void test() {
        int g = ++generation; ended = false; run.setEnabled(false);
        boolean permission = checkSelfPermission(PERM)==PackageManager.PERMISSION_GRANTED;
        boolean sig = getPackageManager().checkSignatures(getPackageName(), RUNTIME)==PackageManager.SIGNATURE_MATCH;
        header = "Package: "+getPackageName()+"\nUID: "+Process.myUid()+"\nPermission granted: "+permission+"\nSame signer: "+sig;
        out.setText(header+"\nTesting...");
        try {
            int peerUid = getPackageManager().getApplicationInfo(RUNTIME,0).uid;
            if (peerUid==Process.myUid() || permission!=same || !sig) {
                finishTest(g,"INCONCLUSIVE: wrong test prerequisites"); return;
            }
        } catch (Exception e) { finishTest(g,"INCONCLUSIVE: install runtime first"); return; }
        conn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                new Thread(() -> {
                    String result;
                    try {
                        IRuntimeProbe.Stub.asInterface(binder).probe();
                        result = "FAIL: unauthorized probe succeeded";
                    } catch (SecurityException e) {
                        result = same ? "PASS: wrong UID rejected at call" : "INCONCLUSIVE: bind allowed, call rejected";
                    } catch (Exception e) { result = "INCONCLUSIVE: "+e.getClass().getSimpleName(); }
                    final String text = result; handler.post(() -> finishTest(g,text));
                }, "audit-probe").start();
            }
            @Override public void onServiceDisconnected(ComponentName n) { finishTest(g,"INCONCLUSIVE: disconnected"); }
            @Override public void onNullBinding(ComponentName n) { finishTest(g,"INCONCLUSIVE: null binding"); }
            @Override public void onBindingDied(ComponentName n) { finishTest(g,"INCONCLUSIVE: binding died"); }
        };
        try {
            Intent i = new Intent("com.nexus.runtime.PROBE_V1").setComponent(new ComponentName(RUNTIME,RUNTIME+".ProbeService"));
            bound = bindService(i,conn,Context.BIND_AUTO_CREATE);
            if (!bound) { finishTest(g,"INCONCLUSIVE: bind returned false"); return; }
            handler.postDelayed(() -> finishTest(g,"INCONCLUSIVE: timeout"), 7000);
        } catch (SecurityException e) {
            finishTest(g,same ? "INCONCLUSIVE: signature permission bind denied" : "PASS: bind rejected without permission");
        } catch (Exception e) { finishTest(g,"INCONCLUSIVE: "+e.getClass().getSimpleName()); }
    }
    @Override public void onDestroy() {
        generation++; handler.removeCallbacksAndMessages(null);
        if (bound) { unbindService(conn); bound=false; }
        super.onDestroy();
    }
}
