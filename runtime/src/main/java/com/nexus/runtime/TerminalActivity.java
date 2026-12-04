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
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.view.KeyEvent;
import android.view.inputmethod.InputMethodManager;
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
    private ImageButton send;
    private Button start, stop;
    private boolean wasReady, pendingKeyboard;
    private int historyPos;
    private final android.content.ServiceConnection connection=new android.content.ServiceConnection(){
        @Override public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b){
            service=((TerminalService.LocalBinder)b).service();lastVersion=-1;historyPos=service.history().size();wasReady=false;render();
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
        actions.addView(button("Copy", v -> copyConsole()), weight());
        root.addView(actions);

        output = label("", 14, fg);
        output.setTypeface(Typeface.MONOSPACE);
        output.setPadding(dp(12),dp(10),dp(12),dp(10));
        output.setLineSpacing(dp(2),1f);
        output.setTextIsSelectable(true);
        output.setOnClickListener(v -> focusInput(true));
        output.setGravity(Gravity.TOP | Gravity.LEFT);
        output.setTextDirection(View.TEXT_DIRECTION_LTR);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOnClickListener(v -> focusInput(true));
        scroll.setBackground(surface(0xff11101a,0xff363147,16));
        scroll.addView(output);
        LinearLayout.LayoutParams consoleParams=new LinearLayout.LayoutParams(-1,0,1);
        consoleParams.setMargins(0,dp(8),0,dp(8));root.addView(scroll,consoleParams);

        // Two rows of working local editor/history keys. PTY-only keys are deferred.
        LinearLayout row1 = new LinearLayout(this);
        addKey(row1,"ESC","Hide keyboard",v -> hideKeyboard());
        addKey(row1,"/","Insert slash",v -> insert("/"));
        addKey(row1,"-","Insert hyphen",v -> insert("-"));
        addKey(row1,"HOME","Beginning of command",v -> moveCursor(0));
        addKey(row1,"↑","Previous command",v -> navigateHistory(-1));
        addKey(row1,"END","End of command",v -> moveCursor(input.length()));
        addKey(row1,"PGUP","Scroll output up",v -> scroll.smoothScrollBy(0,-scroll.getHeight()));
        root.addView(row1);
        LinearLayout row2 = new LinearLayout(this);
        addKey(row2,"TAB","Insert tab, no completion yet",v -> insert("\t"));
        addKey(row2,"CTRL","Local control-key shortcuts",v -> controlMenu(v));
        addKey(row2,"|","Insert pipe",v -> insert("|"));
        addKey(row2,"←","Cursor left",v -> moveCursor(cursor()-1));
        addKey(row2,"↓","Next command",v -> navigateHistory(1));
        addKey(row2,"→","Cursor right",v -> moveCursor(cursor()+1));
        addKey(row2,"PGDN","Scroll output down",v -> scroll.smoothScrollBy(0,scroll.getHeight()));
        root.addView(row2);

        LinearLayout commandRow = new LinearLayout(this);
        input = new EditText(this);
        input.setTextColor(fg); input.setHintTextColor(accent);
        input.setBackground(surface(0xff242032,0xff4c4269,12));
        input.setPadding(dp(12),dp(10),dp(12),dp(10));
        input.setTypeface(Typeface.MONOSPACE);
        input.setTextDirection(View.TEXT_DIRECTION_LTR);
        input.setFocusableInTouchMode(true);
        input.setSelectAllOnFocus(false);
        input.setHint("$  Enter command");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4096)});
        input.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEND || (event != null && event.getKeyCode()==KeyEvent.KEYCODE_ENTER && event.getAction()==KeyEvent.ACTION_DOWN)) { sendCommand(); return true; }
            return false;
        });
        send = new ImageButton(this);
        send.setImageResource(com.nexus.runtime.R.drawable.ic_terminal_send);
        send.setImageTintList(android.content.res.ColorStateList.valueOf(0xfff3eeff));
        send.setContentDescription("Send command"); send.setTooltipText("Send command");
        send.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x44ffffff),surface(0xff67549a,0xff8e7fc3,12),null));
        send.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);send.setPadding(dp(12),dp(12),dp(12),dp(12));
        send.setFocusable(false);send.setOnClickListener(v -> sendCommand());
        commandRow.setGravity(Gravity.CENTER_VERTICAL);
        commandRow.addView(input, new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(dp(48),dp(48));sendParams.setMargins(dp(6),0,0,0);
        commandRow.addView(send, sendParams);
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
                if(follow)scroll.post(() -> scroll.scrollTo(0, Math.max(0,output.getHeight()-scroll.getHeight())));
            }
        }
        indicator.setText(s==null?"Connecting to runtime…":s.status());
        indicator.setTextColor(s!=null&&s.ready()?0xff9ce6ad:accent);
        boolean active=s!=null&&s.active(),ready=s!=null&&s.ready();
        start.setEnabled(s!=null&&!active);stop.setEnabled(active&&!s.stopping());
        send.setEnabled(ready);input.setEnabled(ready);
        if (ready && !wasReady) { pendingKeyboard=true; focusPendingKeyboard(); }
        if (!ready) pendingKeyboard=false;
        wasReady=ready;
        start.setAlpha(start.isEnabled()?1f:.45f);stop.setAlpha(stop.isEnabled()?1f:.45f);send.setAlpha(ready?1f:.45f);
    }
    private void addKey(LinearLayout row,String title,String description,View.OnClickListener click){
        Button b=button(title,click);
        b.setTextSize(11);b.setPadding(dp(1),0,dp(1),0);
        b.setContentDescription(description);b.setTooltipText(description);b.setFocusable(false);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(40),1);
        p.setMargins(dp(2),dp(2),dp(2),dp(2));row.addView(b,p);
    }
    private void copyConsole(){
        String text=service==null?"":service.snapshot();
        android.content.ClipboardManager clip=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if(clip!=null)clip.setPrimaryClip(android.content.ClipData.newPlainText("Nexus Terminal",text));
        Toast.makeText(this,"Console copied",Toast.LENGTH_SHORT).show();
    }
    private void focusInput(boolean keyboard){
        if(input==null||!input.isEnabled())return;
        input.requestFocus();
        if(keyboard){
            InputMethodManager manager=(InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
            if(manager!=null)input.post(() -> {
                if(visible&&!closed&&input.isEnabled()&&input.hasFocus()&&hasWindowFocus())
                    manager.showSoftInput(input,InputMethodManager.SHOW_IMPLICIT);
            });
        }
    }
    private void focusPendingKeyboard(){
        if(pendingKeyboard&&visible&&hasWindowFocus()&&input!=null&&input.isEnabled()){
            pendingKeyboard=false;focusInput(true);
        }
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)focusPendingKeyboard();
    }
    private void hideKeyboard(){
        InputMethodManager manager=(InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
        if(manager!=null&&input!=null)manager.hideSoftInputFromWindow(input.getWindowToken(),0);
    }
    private int cursor(){
        return Math.max(0,Math.min(input.length(),input.getSelectionEnd()));
    }
    private void moveCursor(int position){
        if(!input.isEnabled())return;
        focusInput(true);input.setSelection(Math.max(0,Math.min(input.length(),position)));
    }
    private void insert(String value){
        if(!input.isEnabled())return;
        int start=Math.max(0,Math.min(input.getSelectionStart(),input.getSelectionEnd()));
        int end=Math.max(start,Math.max(input.getSelectionStart(),input.getSelectionEnd()));
        start=Math.min(start,input.length());end=Math.min(end,input.length());
        input.getText().replace(start,end,value);focusInput(true);
    }
    private void controlMenu(View anchor){
        if(!input.isEnabled())return;
        PopupMenu menu=new PopupMenu(this,anchor);
        String[] labels={"Ctrl+A · Line start","Ctrl+E · Line end","Ctrl+U · Delete before cursor","Ctrl+K · Delete after cursor","Ctrl+W · Delete previous word","Ctrl+L · Clear console","Paste"};
        for(int i=0;i<labels.length;i++)menu.getMenu().add(0,i, i,labels[i]);
        menu.setOnMenuItemClickListener(item -> {
            int pos=cursor();
            switch(item.getItemId()){
                case 0: moveCursor(0);break;
                case 1: moveCursor(input.length());break;
                case 2: input.getText().delete(0,pos);break;
                case 3: input.getText().delete(pos,input.length());break;
                case 4:
                    int from=pos;
                    while(from>0&&Character.isWhitespace(input.getText().charAt(from-1)))from--;
                    while(from>0&&!Character.isWhitespace(input.getText().charAt(from-1)))from--;
                    input.getText().delete(from,pos);break;
                case 5: if(service!=null)service.clear();render();break;
                case 6: input.onTextContextMenuItem(android.R.id.paste);break;
                default:return false;
            }
            focusInput(true);return true;
        });menu.show();
    }
    private void navigateHistory(int delta){
        if(service==null)return;
        ArrayList<String> history=service.history();
        if(history.isEmpty())return;
        historyPos=Math.max(0,Math.min(history.size(),historyPos+delta));
        if(!input.isEnabled())return;
        input.setText(historyPos==history.size()?"":history.get(historyPos));input.setSelection(input.length());focusInput(true);
    }
    private void sendCommand(){
        if(service==null)return;
        if(service.send(input.getText().toString())){
            historyPos=service.history().size();input.setText("");focusInput(true);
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
        if(bound){unbindService(connection);bound=false;}service=null;lastVersion=-1;wasReady=false;pendingKeyboard=false;
        super.onStop();
    }
    @Override protected void onDestroy(){closed=true;ui.removeCallbacksAndMessages(null);super.onDestroy();}
}
