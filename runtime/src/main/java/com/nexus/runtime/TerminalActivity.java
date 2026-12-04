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
    private static final int LIMIT = 32768;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayList<String> history = new ArrayList<>();
    private final StringBuilder transcript = new StringBuilder();
    private final Object bufferLock = new Object();
    private volatile boolean dirty = true;
    private volatile String status = "Stopped";
    private volatile boolean closed;
    private boolean visible;
    private TextView output, indicator;
    private EditText input;
    private ScrollView scroll;
    private Button send, start, stop;
    private Session session;
    private int historyPos;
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
        root.addView(title);
        indicator = label("Stopped", 13, accent);
        root.addView(indicator);
        TextView disclaimer = label("Local text console • one session • no PTY or network", 12, fg);
        root.addView(disclaimer);
        LinearLayout actions = new LinearLayout(this);
        start = button("Start", v -> startSession());
        stop = button("Stop", v -> stopSession());
        actions.addView(start, weight());
        actions.addView(stop, weight());
        actions.addView(button("Clear", v -> {
            synchronized (bufferLock) { transcript.setLength(0); dirty = true; }
            render();
        }), weight());
        root.addView(actions);

        output = label("", 14, fg);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        output.setGravity(Gravity.TOP | Gravity.LEFT);
        output.setTextDirection(View.TEXT_DIRECTION_LTR);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(output);
        root.addView(scroll, new LinearLayout.LayoutParams(-1,0,1));

        LinearLayout historyRow = new LinearLayout(this);
        historyRow.addView(button("↑ History", v -> navigateHistory(-1)), weight());
        historyRow.addView(button("↓ History", v -> navigateHistory(1)), weight());
        historyRow.addView(button("Copy", v -> {
            String text;
            synchronized(bufferLock) { text = transcript.toString(); }
            android.content.ClipboardManager clip = (android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if (clip != null) clip.setPrimaryClip(android.content.ClipData.newPlainText("Nexus Terminal", text));
            Toast.makeText(this, "Console copied", Toast.LENGTH_SHORT).show();
        }), weight());
        root.addView(historyRow);

        LinearLayout commandRow = new LinearLayout(this);
        input = new EditText(this);
        input.setTextColor(fg); input.setHintTextColor(accent);
        input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent));
        input.setTypeface(Typeface.MONOSPACE);
        input.setTextDirection(View.TEXT_DIRECTION_LTR);
        input.setHint("Enter command");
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
        append("Nexus Runtime /system/bin/sh\nAndroid UID: " + Process.myUid() + "\nTap Start to begin a local shell.\n");
        render();
    }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0,-2,1); }
    private TextView label(String text, int size, int color) {
        TextView v = new TextView(this);
        v.setText(text); v.setTextSize(size); v.setTextColor(color); return v;
    }
    private Button button(String text, View.OnClickListener listener) {
        Button b = new Button(this); b.setText(text); b.setAllCaps(false); b.setOnClickListener(listener); return b;
    }
    private void append(String text) {
        synchronized(bufferLock) {
            // Plain text console. Drop control characters other than whitespace.
            for (int i=0; i<text.length(); i++) {
                char c=text.charAt(i);
                if (c=='\n' || c=='\t' || c=='\r' || (c>=32 && c!=127 && !(c>=128 && c<=159)))
                    transcript.append(c);
            }
            if (transcript.length()>LIMIT) {
                int cut=transcript.length()-LIMIT;
                if (cut<transcript.length() && Character.isLowSurrogate(transcript.charAt(cut))) cut++;
                transcript.delete(0,cut);
            }
            dirty=true;
        }
    }
    private void render() {
        String snapshot = null;
        synchronized(bufferLock) {
            if (dirty) { snapshot=transcript.toString(); dirty=false; }
        }
        if (snapshot != null) {
            boolean follow=output.getHeight()-scroll.getHeight()-scroll.getScrollY()<dp(48);
            output.setText(snapshot);
            if (follow) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
        indicator.setText(status);
        Session s=session;
        boolean active=s!=null && !s.finished;
        boolean ready=active && s.ready && !s.cancelled;
        start.setEnabled(!active);
        stop.setEnabled(active && !s.cancelled);
        send.setEnabled(ready); input.setEnabled(ready);
    }
    private void navigateHistory(int delta) {
        if (history.isEmpty()) return;
        historyPos=Math.max(0,Math.min(history.size(),historyPos+delta));
        input.setText(historyPos==history.size() ? "" : history.get(historyPos));
        input.setSelection(input.length());
    }
    private void sendCommand() {
        Session s=session;
        String command=input.getText().toString();
        if (s==null || s.finished || s.cancelled || !s.ready || command.trim().isEmpty()) return;
        // A single line from this Activity only; no Intent extras or IPC input.
        if (command.indexOf('\n')>=0 || command.indexOf('\r')>=0) {
            Toast.makeText(this,"One command line at a time",Toast.LENGTH_SHORT).show(); return;
        }
        if (!s.commands.offer(command)) {
            Toast.makeText(this,"Command queue full",Toast.LENGTH_SHORT).show(); return;
        }
        history.add(command); if(history.size()>50) history.remove(0);
        historyPos=history.size(); input.setText("");
    }
    private void startSession() {
        if (session!=null && !session.finished) return;
        Session s=new Session(); session=s;
        status="Starting"; append("\n[Starting local session]\n"); render();
        new Thread(s::run, "nexus-shell-reader").start();
    }
    private void stopSession() {
        Session s=session;
        if (s==null || s.finished || s.cancelled) return;
        s.cancelled=true; s.commands.clear(); status="Stopping";
        new Thread(s::kill, "nexus-shell-stop").start();
        render();
    }
    @Override protected void onStart() {
        super.onStart(); visible=true; ui.removeCallbacks(refresh); ui.post(refresh);
    }
    @Override protected void onStop() {
        visible=false; ui.removeCallbacks(refresh); stopSession(); super.onStop();
    }
    @Override protected void onDestroy() {
        closed=true; ui.removeCallbacksAndMessages(null); stopSession(); super.onDestroy();
    }

    private final class Session {
        final ArrayBlockingQueue<String> commands=new ArrayBlockingQueue<>(16);
        volatile java.lang.Process child;
        volatile boolean cancelled, ready, finished;
        void kill() {
            java.lang.Process p=child;
            if(p!=null) {
                // Stops the tracked shell process; descendants are not guaranteed to stop.
                try { if(p.isAlive()) p.destroyForcibly(); } catch(Exception ignored) {}
                try { p.getOutputStream().close(); } catch(Exception ignored) {}
                try { p.getInputStream().close(); } catch(Exception ignored) {}
            }
        }
        void run() {
            java.lang.Process p=null;
            Thread writer=null;
            try {
                File home=new File(getFilesDir(),"home");
                File tmp=new File(getCacheDir(),"runtime-tmp");
                if((!home.isDirectory()&&!home.mkdirs())||(!tmp.isDirectory()&&!tmp.mkdirs()))
                    throw new IllegalStateException("Private workspace unavailable");
                if(cancelled) return;
                ProcessBuilder pb=new ProcessBuilder("/system/bin/sh");
                pb.directory(home); pb.redirectErrorStream(true);
                Map<String,String> env=pb.environment(); env.clear();
                env.put("PATH","/system/bin"); env.put("HOME",home.getAbsolutePath());
                env.put("TMPDIR",tmp.getAbsolutePath()); env.put("TERM","dumb"); env.put("LANG","C.UTF-8");
                p=pb.start(); child=p;
                if(cancelled){kill();return;}
                final java.lang.Process proc=p;
                ready=true; status="Running · local shell";
                append("[Session ready. Commands are sent to shell stdin.]\n");
                writer=new Thread(() -> writeLoop(proc), "nexus-shell-writer"); writer.start();
                try(InputStreamReader reader=new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8)){
                    char[] buf=new char[2048]; int count;
                    while(!cancelled && (count=reader.read(buf))!=-1) append(new String(buf,0,count));
                }
                if(!cancelled) {
                    if(p.waitFor(2,TimeUnit.SECONDS)) append("\n[Shell exited: "+p.exitValue()+"]\n");
                    else append("\n[Shell output closed]\n");
                }
            } catch(Exception e) {
                if(!cancelled) append("\n[Session error: "+e.getClass().getSimpleName()+"]\n");
            } finally {
                ready=false; cancelled=true; commands.clear();
                // Do not block the main thread on pipe shutdown.
                if(p!=null && p.isAlive()) try {p.destroyForcibly();}catch(Exception ignored){}
                if(writer!=null) writer.interrupt();
                child=null; status="Stopped"; append("[Session stopped]\n"); finished=true;
            }
        }
        void writeLoop(java.lang.Process p) {
            try(OutputStream os=p.getOutputStream()){
                while(!cancelled && p.isAlive()){
                    String command=commands.poll(200,TimeUnit.MILLISECONDS);
                    if(command==null) continue;
                    if(cancelled) break;
                    append("\n$ "+command+"\n");
                    os.write((command+"\n").getBytes(StandardCharsets.UTF_8)); os.flush();
                }
            }catch(Exception e){
                if(!cancelled) {append("\n[Input closed]\n"); cancelled=true; kill();}
            }
        }
    }
}
