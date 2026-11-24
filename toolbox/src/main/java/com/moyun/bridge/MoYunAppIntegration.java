package com.moyun.bridge;

import android.content.Context;
import android.os.RemoteException;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Application facade for explicitly granted cross-app events, notifications and encrypted sync records. */
public final class MoYunAppIntegration {
    public static final String DATA_SCOPE = "moyun.shared.data";
    public static final String NOTIFICATION_SCOPE = "moyun.shared.notifications";
    private final String appId;
    private final MoYunBridgeClient client;
    private final Map<String, IMoYunBridgeCallback> subscriptions = new ConcurrentHashMap<>();

    public interface EventListener { void onEvent(String sourceAppId, String eventType, String scope, JSONObject metadata, long createdAt); }
    public interface SyncedRecordListener { void onRecord(String sourceAppId, String memoryId, JSONObject record, long createdAt); }

    public MoYunAppIntegration(Context context, String appId) {
        if (context == null) throw new IllegalArgumentException("context is required");
        if (appId == null || !appId.matches("[a-z][a-z0-9-]{1,47}")) throw new IllegalArgumentException("stable appId is required");
        this.appId = appId;
        this.client = MoYunBridgeRegistry.get();
    }

    public boolean isAvailable() { return client != null && client.isConnected(); }
    public String appId() { return appId; }

    public void publishJson(String targetAppId, String eventType, String scope, JSONObject payload) throws RemoteException {
        requireTrusted();
        if (targetAppId == null || eventType == null || scope == null || payload == null) throw new IllegalArgumentException("target, event type, scope and payload are required");
        client.publishEvent(targetAppId, eventType, scope, payload.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Save one encrypted record under this app's identity, then notify one authorized recipient. */
    public void syncJson(String targetAppId, String memoryId, JSONObject value, long ttlSeconds) throws RemoteException, org.json.JSONException {
        requireTrusted();
        if (memoryId == null || !memoryId.matches("[A-Za-z0-9._-]{1,128}") || value == null) throw new IllegalArgumentException("valid memoryId and value are required");
        putJsonMemory(memoryId, DATA_SCOPE, value, ttlSeconds);
        JSONObject event = new JSONObject().put("memoryId", memoryId).put("ownerAppId", appId).put("memoryScope", DATA_SCOPE).put("schema", 1);
        publishJson(targetAppId, "data.changed", DATA_SCOPE, event);
    }

    /** Persist a NoticeFlow message and signal the NoticeFlow app to pull it. */
    public void sendNotification(String title, String body, String category, JSONObject data, long ttlSeconds) throws RemoteException, org.json.JSONException {
        requireTrusted();
        if (title == null || title.trim().isEmpty() || title.length() > 160 || body == null || body.length() > 4096) throw new IllegalArgumentException("invalid notification title/body");
        String id = "n-" + java.util.UUID.randomUUID().toString();
        JSONObject value = new JSONObject().put("id", id).put("sourceAppId", appId).put("title", title).put("body", body)
                .put("category", category == null ? "general" : category).put("createdAt", System.currentTimeMillis()).put("data", data == null ? new JSONObject() : data);
        putJsonMemory(id, NOTIFICATION_SCOPE, value, ttlSeconds);
        JSONObject event = new JSONObject().put("memoryId", id).put("ownerAppId", appId).put("memoryScope", NOTIFICATION_SCOPE).put("schema", 1);
        publishJson("noticeflow", "notification.created", NOTIFICATION_SCOPE, event);
    }

    public void subscribeJson(String sourceAppId, String eventType, String scope, EventListener listener) throws RemoteException {
        requireTrusted();
        if (sourceAppId == null || eventType == null || scope == null || listener == null) throw new IllegalArgumentException("subscription fields are required");
        String key = sourceAppId + "|" + eventType + "|" + scope;
        if (subscriptions.containsKey(key)) return;
        IMoYunBridgeCallback callback = new IMoYunBridgeCallback.Stub() {
            @Override public void onEvent(String source, String type, String eventScope, byte[] payload, long createdAt) {
                try { listener.onEvent(source, type, eventScope, new JSONObject(new String(payload, StandardCharsets.UTF_8)), createdAt); }
                catch (Exception ignored) { /* malformed or app callback failures never crash Binder */ }
            }
        };
        client.subscribeEvents(sourceAppId, eventType, scope, callback);
        subscriptions.put(key, callback);
    }

    public JSONObject getJsonMemory(String ownerAppId, String memoryId, String scope) throws RemoteException {
        requireTrusted(); byte[] bytes = client.getMemory(ownerAppId, memoryId, scope);
        if (bytes == null || bytes.length == 0) return null;
        try { return new JSONObject(new String(bytes, StandardCharsets.UTF_8)); }
        catch (Exception malformed) { throw new IllegalStateException("Stored memory is not valid JSON", malformed); }
    }

    public String[] listMemoryIds(String ownerAppId, String scope) throws RemoteException { requireTrusted(); return client.listMemoryIds(ownerAppId, scope); }
    public void putJsonMemory(String memoryId, String scope, JSONObject value, long ttlSeconds) throws RemoteException {
        requireTrusted();
        if (memoryId == null || memoryId.trim().isEmpty() || scope == null || value == null) throw new IllegalArgumentException("memory id, scope and value are required");
        if (ttlSeconds < 1 || ttlSeconds > 2_592_000L) throw new IllegalArgumentException("ttlSeconds must be between 1 and 30 days");
        client.putMemory(memoryId, scope, value.toString().getBytes(StandardCharsets.UTF_8), ttlSeconds);
    }
    public void deleteMemory(String ownerAppId, String memoryId, String scope) throws RemoteException { requireTrusted(); client.deleteMemory(ownerAppId, memoryId, scope); }

    private void requireTrusted() throws RemoteException {
        if (client == null || !client.isConnected()) throw new IllegalStateException("MoYun Bridge is not installed or connected");
        if (!client.isTrustedCaller()) throw new SecurityException("This app signer is not allowlisted by MoYun Bridge");
    }
}
