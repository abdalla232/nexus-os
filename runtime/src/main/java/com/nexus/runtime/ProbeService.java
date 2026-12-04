package com.nexus.runtime;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import com.nexus.ipc.IRuntimeProbe;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileDescriptor;
import java.nio.charset.StandardCharsets;

public final class ProbeService extends Service {
    private static final String SHELL = "com.nexus.os.preview";
    private static final String PERMISSION = "com.nexus.runtime.permission.PROBE";
    private static final String ACTION = "com.nexus.runtime.PROBE_V1";
    private static final String MARKER = "nexus-ipc-probe";
    private volatile boolean markerReady;

    @Override public void onCreate() {
        super.onCreate();
        try (FileOutputStream out = openFileOutput(MARKER, MODE_PRIVATE)) {
            out.write("NEXUS RUNTIME TEST MARKER".getBytes(StandardCharsets.UTF_8));
            markerReady = true;
        } catch (Exception ignored) {
            markerReady = false;
        }
    }

    private void enforcePeer() {
        enforceCallingPermission(PERMISSION, "Probe permission required");
        final int uid = Binder.getCallingUid();
        try {
            int shellUid = getPackageManager().getApplicationInfo(SHELL, 0).uid;
            if (uid != shellUid || uid == Process.myUid() ||
                getPackageManager().checkSignatures(uid, Process.myUid()) != PackageManager.SIGNATURE_MATCH) {
                throw new SecurityException("Unexpected caller");
            }
            String[] packages = getPackageManager().getPackagesForUid(uid);
            if (packages == null || packages.length != 1 || !SHELL.equals(packages[0])) {
                throw new SecurityException("Unexpected UID packages");
            }
        } catch (PackageManager.NameNotFoundException e) {
            throw new SecurityException("Shell unavailable");
        }
    }

    private String probePath(String path) {
        try {
            FileDescriptor fd = Os.open(path,
                OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC, 0);
            Os.close(fd);
            return "OPENED";
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.EACCES || e.errno == OsConstants.EPERM) return "DENIED";
            if (e.errno == OsConstants.ENOENT) return "NOT_FOUND";
            return "ERROR";
        } catch (Exception e) {
            return "ERROR";
        }
    }

    private final IRuntimeProbe.Stub api = new IRuntimeProbe.Stub() {
        @Override public Bundle probe() {
            enforcePeer();
            Bundle result = new Bundle();
            result.putInt("protocol", 2);
            result.putString("package", getPackageName());
            result.putInt("uid", Process.myUid());
            result.putInt("callerUid", Binder.getCallingUid());
            String own = new File(getFilesDir(), MARKER).getAbsolutePath();
            String target;
            try {
                target = new File(getPackageManager().getApplicationInfo(SHELL, 0).dataDir, "files/" + MARKER).getAbsolutePath();
            } catch (PackageManager.NameNotFoundException e) {
                throw new SecurityException("Shell unavailable");
            }
            String before = probePath(own);
            String cross = probePath(target);
            String after = probePath(own);
            result.putString("runtimePath", own);
            result.putString("shellPathProbed", target);
            result.putBoolean("markerReady", markerReady && "OPENED".equals(before) && "OPENED".equals(after));
            result.putString("runtimeToShell", cross);
            return result;
        }
    };

    @Override public IBinder onBind(Intent intent) {
        return intent != null && ACTION.equals(intent.getAction()) ? api : null;
    }

    @Override public void onDestroy() {
        markerReady = false;
        deleteFile(MARKER);
        super.onDestroy();
    }
}
