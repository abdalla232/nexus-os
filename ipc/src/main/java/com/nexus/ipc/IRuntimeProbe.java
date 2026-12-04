package com.nexus.ipc;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Small fixed Binder contract, compiled with javac instead of a host AIDL binary.
 * Both APKs compile this same source. No command, file path or other input.
 */
public interface IRuntimeProbe extends IInterface {
    Bundle probe() throws RemoteException;

    abstract class Stub extends Binder implements IRuntimeProbe {
        private static final String DESCRIPTOR = "com.nexus.ipc.IRuntimeProbe";
        private static final int PROBE = IBinder.FIRST_CALL_TRANSACTION;

        protected Stub() { attachInterface(this, DESCRIPTOR); }

        public static IRuntimeProbe asInterface(IBinder remote) {
            if (remote == null) throw new IllegalArgumentException("Missing Binder");
            return new Proxy(remote);
        }

        @Override public IBinder asBinder() { return this; }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != PROBE) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(DESCRIPTOR);
            if (reply == null || (flags & IBinder.FLAG_ONEWAY) != 0 || data.dataAvail() != 0) {
                throw new SecurityException("Invalid probe transaction");
            }
            // Implementation MUST enforce calling UID/package/signature on every invocation.
            Bundle result = probe();
            if (result == null) throw new IllegalStateException("Missing result");
            reply.writeNoException();
            result.writeToParcel(reply, 0);
            return true;
        }

        private static final class Proxy implements IRuntimeProbe {
            private final IBinder remote;
            Proxy(IBinder remote) { this.remote = remote; }
            @Override public IBinder asBinder() { return remote; }
            @Override public Bundle probe() throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    if (!remote.transact(PROBE, data, reply, 0)) {
                        throw new RemoteException("Probe transaction unavailable");
                    }
                    reply.readException();
                    return Bundle.CREATOR.createFromParcel(reply);
                } finally {
                    reply.recycle();
                    data.recycle();
                }
            }
        }
    }
}
