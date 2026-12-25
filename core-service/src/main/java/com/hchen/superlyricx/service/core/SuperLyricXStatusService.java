package com.hchen.superlyricx.service.core;

import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hchen.superlyricx.service.config.SlxPrefs;

/**
 * Module-private Binder (`super_lyric.x.status`) exposed only to `com.hchen.superlyricx`
 * so the Home UI can query live engine status and trigger cache clearing without extending
 * the public SuperLyricApi 3.x/4.0 AIDL surface.
 */
public final class SuperLyricXStatusService extends Binder {
    @NonNull
    private final LyricRuntime mRuntime;
    @NonNull
    private final Runnable mReloadConfig;

    public SuperLyricXStatusService(@NonNull LyricRuntime runtime, @NonNull Runnable reloadConfig) {
        mRuntime = runtime;
        mReloadConfig = reloadConfig;
    }

    @Override
    protected boolean onTransact(int code, @NonNull Parcel data, @Nullable Parcel reply, int flags)
        throws RemoteException {
        if (!AccessPolicy.isModuleUid(Binder.getCallingUid())) {
            return false;
        }
        return switch (code) {
            case SlxPrefs.TX_GET_STATUS_JSON -> {
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeString(mRuntime.currentEngineStatus().toJson());
                }
                yield true;
            }
            case SlxPrefs.TX_CLEAR_CACHE -> {
                boolean ok = mRuntime.clearCaches();
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeInt(ok ? 1 : 0);
                }
                yield true;
            }
            case SlxPrefs.TX_RELOAD_CONFIG -> {
                mReloadConfig.run();
                if (reply != null) {
                    reply.writeNoException();
                }
                yield true;
            }
            case SlxPrefs.TX_RELOAD_PLUGINS -> {
                mRuntime.reloadPlugins();
                if (reply != null) {
                    reply.writeNoException();
                }
                yield true;
            }
            case SlxPrefs.TX_GET_PLUGIN_RUNTIME_STATES -> {
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeString(mRuntime.getPluginRuntimeStatesJson());
                }
                yield true;
            }
            default -> super.onTransact(code, data, reply, flags);
        };
    }
}
