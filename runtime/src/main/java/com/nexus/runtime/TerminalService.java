package com.nexus.runtime;

import android.app.Service;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Private local service; never accepts commands via Intent or external IPC. */
public final class TerminalService extends Service {
    static final String START="com.nexus.runtime.TERMINAL_START";
    static final String STOP="com.nexus.runtime.TERMINAL_STOP";
    private static final String CHANNEL="nexus_terminal";
    private static final int LIMIT=32768;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Object bufferLock=new Object();
    private final StringBuilder transcript=new StringBuilder();
    private final ArrayList<String> history=new ArrayList<>();
    private long version;
    private volatile String status="Stopped";
    private Session session;
    final class LocalBinder extends Binder { TerminalService service(){return TerminalService.this;} }
    private final LocalBinder binder=new LocalBinder();
    @Override public IBinder onBind(Intent intent){return binder;}
    @Override public void onCreate(){
        super.onCreate();
        NotificationChannel c=new NotificationChannel(CHANNEL,"Nexus Terminal sessions",NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(c);
        append("Nexus Runtime · ARM64\nUID: "+Process.myUid()+"\nTap Start to open a local shell.\n");
    }
    private Notification notification(){
        Intent open=new Intent(this,TerminalActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content=PendingIntent.getActivity(this,1,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent end=PendingIntent.getService(this,2,new Intent(this,TerminalService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("Nexus Terminal").setContentText("Local shell session active")
            .setContentIntent(content).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null,"Stop session",end).build()).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        String action=intent==null?null:intent.getAction();
        if(STOP.equals(action)){ stopSession(); if(!active()){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();} return START_NOT_STICKY; }
        if(!START.equals(action)){stopSelf();return START_NOT_STICKY;}
        try {
            if(Build.VERSION.SDK_INT>=34) startForeground(71,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(71,notification());
        }catch(Exception e){status="Start failed";append("\n[Foreground service: "+e.getClass().getSimpleName()+"]\n");stopSelf();return START_NOT_STICKY;}
        if(!active()){
            Session s=new Session();session=s;status="Starting";append("\n[Starting local session]\n");
            new Thread(s::run,"nexus-shell-reader").start();
        }
        return START_NOT_STICKY;
    }
    boolean active(){return session!=null&&!session.finished;}
    boolean ready(){return active()&&session.ready&&!session.cancelled;}
    boolean stopping(){return active()&&session.cancelled;}
    String status(){return status;}
    long version(){synchronized(bufferLock){return version;}}
    String snapshot(){synchronized(bufferLock){return transcript.toString();}}
    ArrayList<String> history(){return new ArrayList<>(history);}
    void clear(){synchronized(bufferLock){transcript.setLength(0);version++;}}
    boolean send(String command){
        if(!ready()||command==null||command.trim().isEmpty()||command.length()>4096||command.indexOf('\n')>=0||command.indexOf('\r')>=0)return false;
        if(!session.commands.offer(command))return false;
        history.add(command);if(history.size()>50)history.remove(0);
        return true;
    }
    void stopSession(){
        Session s=session;if(s==null||s.finished||s.cancelled)return;
        s.cancelled=true;s.commands.clear();status="Stopping";
        new Thread(s::kill,"nexus-shell-stop").start();
    }
    @Override public void onDestroy(){stopSession();super.onDestroy();}
    private void append(String text){
        synchronized(bufferLock){
            for(int i=0;i<text.length();i++){
                char c=text.charAt(i);
                if(c=='\n'||c=='\t'||c=='\r'||(c>=32&&c!=127&&!(c>=128&&c<=159)))transcript.append(c);
            }
            if(transcript.length()>LIMIT){
                int cut=transcript.length()-LIMIT;
                if(cut<transcript.length()&&Character.isLowSurrogate(transcript.charAt(cut)))cut++;
                transcript.delete(0,cut);
            }
            version++;
        }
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
                ui.post(() -> { if (session == this) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); } });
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
