package com.hchen.superlyricx.service.core;

import android.os.Binder;
import android.os.RemoteException;

import androidx.annotation.NonNull;

import com.hchen.superlyricapi.BuildConfig;
import com.hchen.superlyricapi.v4.ILyricFrameListener;
import com.hchen.superlyricapi.v4.ISuperLyricService;
import com.hchen.superlyricx.service.config.SlxLog;

/**
 * Pure 4.0 Binder facade (`super_lyric.v4`): resolves caller identity, checks access, and forwards to {@link LyricRuntime}.
 */
public final class SuperLyricV4Service extends ISuperLyricService.Stub {
    private static final String TAG = "SLX-ServiceV4";

    @NonNull
    private final LyricRuntime mCore;

    public SuperLyricV4Service(@NonNull LyricRuntime core) {
        mCore = core;
    }

    @Override
    public int publish(byte[] frame) throws RemoteException {
        if (!canUseV4Binder()) return LyricRuntime.RESULT_REJECTED_NOT_REGISTERED;
        try {
            Caller caller = caller();
            return mCore.publishFrame(caller.pid, caller.packageName, caller.uid, frame);
        } catch (Throwable t) {
            SlxLog.e(TAG, "publish failed", t);
            return LyricRuntime.RESULT_REJECTED;
        }
    }

    @Override
    public void clear() throws RemoteException {
        if (!canUseV4Binder()) return;
        try {
            Caller caller = caller();
            mCore.clearFrame(caller.pid, caller.packageName);
        } catch (Throwable t) {
            SlxLog.e(TAG, "clear failed", t);
        }
    }

    @Override
    public int registerListener(ILyricFrameListener listener) throws RemoteException {
        if (!canUseV4Binder() || listener == null) return FrameBroadcaster.REGISTER_REJECTED;
        try {
            Caller caller = caller();
            return mCore.registerFrameListener(listener, caller.uid, caller.pid, caller.packageName);
        } catch (Throwable t) {
            SlxLog.e(TAG, "registerListener failed", t);
            return FrameBroadcaster.REGISTER_REJECTED;
        }
    }

    @Override
    public void unregisterListener(ILyricFrameListener listener) throws RemoteException {
        if (!canUseV4Binder() || listener == null) return;
        try {
            Caller caller = caller();
            mCore.unregisterFrameListener(listener, caller.pid, caller.packageName);
        } catch (Throwable t) {
            SlxLog.e(TAG, "unregisterListener failed", t);
        }
    }

    @Override
    public byte[] latest() throws RemoteException {
        if (!canUseV4Binder()) return null;
        try {
            return mCore.latestFrame();
        } catch (Throwable t) {
            SlxLog.e(TAG, "latest failed", t);
            return null;
        }
    }

    @Override
    public int getApiVersion() throws RemoteException {
        return canUseV4Binder() ? BuildConfig.API_VERSION : 0;
    }

    private Caller caller() {
        int pid = Binder.getCallingPid();
        return new Caller(pid, Binder.getCallingUid(), mCore.packageNameForPid(pid));
    }

    private static boolean canUseV4Binder() {
        return AccessPolicy.allowsV4(Binder.getCallingUid());
    }

    private record Caller(int pid, int uid, @NonNull String packageName) {
    }
}
