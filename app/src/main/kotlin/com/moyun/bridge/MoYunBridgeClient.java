package com.moyun.bridge;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.RemoteException;

/** Explicit binder client. Call bind/unbind from an app lifecycle owner; do not block the UI thread. */
public final class MoYunBridgeClient {
    public interface Listener { void onConnected(MoYunBridgeClient client); void onDisconnected(); void onError(String reason); }
    private final Context appContext;
    private final Listener listener;
    private IMoYunBridge remote;
    private boolean binding;
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            remote = IMoYunBridge.Stub.asInterface(binder);
            binding = false;
            if (listener != null) listener.onConnected(MoYunBridgeClient.this);
        }
        @Override public void onServiceDisconnected(ComponentName name) { remote = null; binding = false; if (listener != null) listener.onDisconnected(); }
        @Override public void onBindingDied(ComponentName name) { remote = null; binding = false; if (listener != null) listener.onError("Bridge binding died; rebind after service update"); }
        @Override public void onNullBinding(ComponentName name) { remote = null; binding = false; if (listener != null) listener.onError("Bridge returned a null binding"); }
    };

    public MoYunBridgeClient(Context context, Listener listener) {
        this.appContext = context.getApplicationContext(); this.listener = listener;
    }

    public static boolean isInstalled(Context context) {
        try { context.getPackageManager().getPackageInfo(BridgeContract.PACKAGE_NAME, 0); return true; }
        catch (PackageManager.NameNotFoundException missing) { return false; }
    }

    public boolean bind() {
        if (binding || remote != null) return true;
        Intent intent = new Intent().setComponent(new ComponentName(BridgeContract.PACKAGE_NAME, BridgeContract.SERVICE_CLASS));
        binding = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE);
        if (!binding && listener != null) listener.onError("Bridge is not installed, disabled, or unavailable");
        return binding;
    }

    public void unbind() {
        if (binding || remote != null) { try { appContext.unbindService(connection); } catch (IllegalArgumentException ignored) {} }
        binding = false; remote = null;
    }

    public boolean isConnected() { return remote != null; }
    public String protocolVersion() throws RemoteException { return requireRemote().getProtocolVersion(); }
    public boolean isTrustedCaller() throws RemoteException { return requireRemote().isTrustedCaller(); }
    public byte[] encrypt(String scope, byte[] plaintext) throws RemoteException { return requireRemote().encryptData(scope, plaintext); }
    public byte[] decrypt(String ownerAppId, String scope, byte[] envelope) throws RemoteException { return requireRemote().decryptData(ownerAppId, scope, envelope); }
    public void publishEvent(String targetAppId, String type, String scope, byte[] payload) throws RemoteException { requireRemote().publishEvent(targetAppId, type, scope, payload); }
    public void subscribeEvents(String sourceAppId, String type, String scope, IMoYunBridgeCallback callback) throws RemoteException { requireRemote().subscribeEvents(sourceAppId, type, scope, callback); }
    public void unsubscribeEvents(String sourceAppId, String type, String scope, IMoYunBridgeCallback callback) throws RemoteException { requireRemote().unsubscribeEvents(sourceAppId, type, scope, callback); }
    public void putMemory(String id, String scope, byte[] content, long ttlSeconds) throws RemoteException { requireRemote().putMemory(id, scope, content, ttlSeconds); }
    public byte[] getMemory(String ownerAppId, String id, String scope) throws RemoteException { return requireRemote().getMemory(ownerAppId, id, scope); }
    public String[] listMemoryIds(String ownerAppId, String scope) throws RemoteException { return requireRemote().listMemoryIds(ownerAppId, scope); }
    public void deleteMemory(String ownerAppId, String id, String scope) throws RemoteException { requireRemote().deleteMemory(ownerAppId, id, scope); }

    private IMoYunBridge requireRemote() { if (remote == null) throw new IllegalStateException("MoYun Bridge is not connected"); return remote; }
}
