package com.moyun.bridge;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.util.Log;

/** Optional, non-exported process initializer. It only binds; it never grants data capabilities. */
public final class MoYunBridgeInitProvider extends ContentProvider {
    private static final String TAG = "MoYunBridgeInit";
    private MoYunBridgeClient client;

    @Override public boolean onCreate() {
        if (getContext() == null) return false;
        client = new MoYunBridgeClient(getContext(), new MoYunBridgeClient.Listener() {
            @Override public void onConnected(MoYunBridgeClient connected) {
                boolean trusted = false;
                try { trusted = connected.isTrustedCaller(); }
                catch (Exception error) { Log.i(TAG, "Bridge connected but caller is not authorized", error); }
                Log.i(TAG, trusted ? "Bridge connected and caller allowlisted" :
                        "Bridge connected; no capabilities granted (default-deny policy)");
                MoYunBridgeInboxRuntime.start(getContext(), connected);
            }
            @Override public void onDisconnected() { Log.i(TAG, "Bridge disconnected"); }
            @Override public void onError(String reason) { Log.i(TAG, reason); }
        });
        MoYunBridgeRegistry.install(client);
        if (MoYunBridgeClient.isInstalled(getContext())) client.bind();
        return true;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
