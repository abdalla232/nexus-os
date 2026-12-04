package com.nexus.runtime;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** User-operated local text console, not a PTY or a remote execution service. */
public final class TerminalActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TerminalService service;
    private boolean bound, visible, closed;
    private long lastVersion=-1;
    private TextView output, indicator;
    private EditText input;
    private ScrollView scroll;
    private Button send, start, stop;
    private int historyPos;
    private final android.content.ServiceConnection connection=new android.content.ServiceConnection(){
        @Override public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b){
            service=((TerminalService.LocalBinder)b).service();lastVersion=-1;historyPos=service.history().size();render();
        }
        @Override public void onServiceDisconnected(android.content.ComponentName n){service=null;lastVersion=-1;render();}
    };
    private final int bg = Color.rgb(24, 22, 34);
    private final int fg = Color.rgb(224, 222, 240);
    private final int accent = Color.rgb(190, 175, 250);
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (!visible || closed) return;
            render();
            ui.postDelayed(this, 100);
        }
    };

    private int dp(int value) { return (int)(value * getResources().getDisplayMetrics().density + .5f); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setPadding(dp(12), dp(30), dp(12), dp(18));
        root.setBackgroundColor(bg);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            v.setPadding(dp(12), Math.max(dp(12), top), dp(12), Math.max(dp(8), bottom));
            return insets;
        });

        TextView title = label("Nexus Terminal", 23, accent);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        root.addView(title);
        indicator = label("Stopped", 13, accent);
        root.addView(indicator);
        TextView disclaimer = label("LOCAL  /  ARM64  /  PRIVATE WORKSPACE", 11, accent);
        disclaimer.setLetterSpacing(.08f);
        root.addView(disclaimer);
        LinearLayout actions = new LinearLayout(this);
        start = button("Start", v -> startSession());
        stop = button("Stop", v -> stopSession());
        actions.addView(start, weight());
        actions.addView(stop, weight());
        actions.addView(button("Clear", v -> { if(service!=null)service.clear(); render(); }), weight());
        root.addView(actions);

        output = label("", 14, fg);
        output.setTypeface(Typeface.MONOSPACE);
        output.setPadding(dp(12),dp(10),dp(12),dp(10));
        output.setLineSpacing(dp(2),1f);
        output.setTextIsSelectable(true);
        output.setGravity(Gravity.TOP | Gravity.LEFT);
        output.setTextDirection(View.TEXT_DIRECTION_LTR);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackground(surface(0xff11101a,0xff363147,16));
        scroll.addView(output);
        LinearLayout.LayoutParams consoleParams=new LinearLayout.LayoutParams(-1,0,1);
        consoleParams.setMargins(0,dp(8),0,dp(8));root.addView(scroll,consoleParams);

        LinearLayout historyRow = new LinearLayout(this);
        historyRow.addView(button("↑ History", v -> navigateHistory(-1)), weight());
        historyRow.addView(button("↓ History", v -> navigateHistory(1)), weight());
        historyRow.addView(button("Copy", v -> {
            String text;
            text = service == null ? "" : service.snapshot();
            android.content.ClipboardManager clip = (android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if (clip != null) clip.setPrimaryClip(android.content.ClipData.newPlainText("Nexus Terminal", text));
            Toast.makeText(this, "Console copied", Toast.LENGTH_SHORT).show();
        }), weight());
        root.addView(historyRow);

        LinearLayout commandRow = new LinearLayout(this);
        input = new EditText(this);
        input.setTextColor(fg); input.setHintTextColor(accent);
        input.setBackground(surface(0xff242032,0xff4c4269,12));
        input.setPadding(dp(12),dp(10),dp(12),dp(10));
        input.setTypeface(Typeface.MONOSPACE);
        input.setTextDirection(View.TEXT_DIRECTION_LTR);
        input.setHint("$  Enter command");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4096)});
        input.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEND) { sendCommand(); return true; }
            return false;
        });
        send = button("Send", v -> sendCommand());
        commandRow.addView(input, new LinearLayout.LayoutParams(0,-2,1));
        commandRow.addView(send, new LinearLayout.LayoutParams(-2,-2));
        root.addView(commandRow);
        setContentView(root);
        if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=android.content.pm.PackageManager.PERMISSION_GRANTED && !getPreferences(0).getBoolean("asked_notifications",false)) {
            getPreferences(0).edit().putBoolean("asked_notifications",true).apply();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 11);
        }
        render();
    }
    private LinearLayout.LayoutParams weight() { LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(44),1);p.setMargins(dp(3),dp(3),dp(3),dp(3));return p; }
    private TextView label(String text, int size, int color) {
        TextView v = new TextView(this);
        v.setText(text); v.setTextSize(size); v.setTextColor(color); return v;
    }
    private Button button(String text, View.OnClickListener listener) {
        Button b = new Button(this); b.setText(text); b.setTextSize(12); b.setAllCaps(false); b.setTextColor(fg);
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x44ffffff),surface(0xff302941,0xff4b4264,12),null));
        b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(6),0,dp(6),0);b.setOnClickListener(listener); return b;
    }
    private android.graphics.drawable.GradientDrawable surface(int fill,int stroke,int radius){
        android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();
        d.setColor(fill);d.setStroke(dp(1),stroke);d.setCornerRadius(dp(radius));return d;
    }
    private void render(){
        TerminalService s=service;
        if(s!=null){
            long v=s.version();
            if(v!=lastVersion){
                boolean follow=output.getHeight()-scroll.getHeight()-scroll.getScrollY()<dp(48);
                output.setText(s.snapshot());lastVersion=v;
                if(follow)scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
            }
        }
        indicator.setText(s==null?"Connecting to runtime…":s.status());
        indicator.setTextColor(s!=null&&s.ready()?0xff9ce6ad:accent);
        boolean active=s!=null&&s.active(),ready=s!=null&&s.ready();
        start.setEnabled(s!=null&&!active);stop.setEnabled(active&&!s.stopping());
        send.setEnabled(ready);input.setEnabled(ready);
        start.setAlpha(start.isEnabled()?1f:.45f);stop.setAlpha(stop.isEnabled()?1f:.45f);send.setAlpha(ready?1f:.45f);
    }
    private void navigateHistory(int delta){
        if(service==null)return;
        ArrayList<String> history=service.history();
        if(history.isEmpty())return;
        historyPos=Math.max(0,Math.min(history.size(),historyPos+delta));
        input.setText(historyPos==history.size()?"":history.get(historyPos));input.setSelection(input.length());
    }
    private void sendCommand(){
        if(service==null)return;
        if(service.send(input.getText().toString())){
            historyPos=service.history().size();input.setText("");
        }else Toast.makeText(this,"Not ready, invalid command, or queue full",Toast.LENGTH_SHORT).show();
    }
    private void startSession(){
        if(service==null||service.active())return;
        try{startForegroundService(new android.content.Intent(this,TerminalService.class).setAction(TerminalService.START));}
        catch(Exception e){Toast.makeText(this,"Unable to start session: "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
    }
    private void stopSession(){if(service!=null)service.stopSession();}
    @Override protected void onStart(){
        super.onStart();visible=true;
        bound=bindService(new android.content.Intent(this,TerminalService.class),connection,BIND_AUTO_CREATE);
        ui.removeCallbacks(refresh);ui.post(refresh);
    }
    @Override protected void onStop(){
        visible=false;ui.removeCallbacks(refresh);
        if(bound){unbindService(connection);bound=false;}service=null;lastVersion=-1;
        super.onStop();
    }
    @Override protected void onDestroy(){closed=true;ui.removeCallbacksAndMessages(null);super.onDestroy();}
}
