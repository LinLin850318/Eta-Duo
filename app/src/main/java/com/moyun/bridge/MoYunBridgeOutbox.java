package com.moyun.bridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

/** Bounded durable retry queue for events, snapshots and NoticeFlow messages while Bridge is offline or not yet granted. */
public final class MoYunBridgeOutbox {
    private static final String TAG = "MoYunBridgeOutbox";
    private static final String PREFS = "moyun_bridge_outbox_v1";
    private static final String KEY = "queue";
    private static final int MAX_ITEMS = 250;
    private static final int MAX_ITEM_BYTES = 60 * 1024;
    private static final Object LOCK = new Object();
    private MoYunBridgeOutbox() { }

    public static void enqueue(Context context, MoYunAppIntegration integration, JSONObject operation) {
        if (context == null || integration == null || operation == null) return;
        byte[] bytes = operation.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_ITEM_BYTES) { Log.w(TAG, "Dropping oversized operation"); return; }
        synchronized (LOCK) {
            SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray old = read(prefs);
            JSONArray next = new JSONArray();
            int start = Math.max(0, old.length() - MAX_ITEMS + 1);
            for (int i = start; i < old.length(); i++) next.put(old.optJSONObject(i));
            next.put(operation);
            prefs.edit().putString(KEY, next.toString()).apply();
        }
        flush(context, integration);
    }

    public static void flush(Context context, MoYunAppIntegration integration) {
        if (context == null || integration == null || !integration.isAvailable()) return;
        synchronized (LOCK) {
            SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray queue = read(prefs);
            while (queue.length() > 0) {
                JSONObject op = queue.optJSONObject(0);
                if (op == null) { queue = withoutFirst(queue); persist(prefs, queue); continue; }
                try {
                    String kind = op.getString("kind");
                    String target = op.getString("target");
                    if ("event".equals(kind)) {
                        integration.publishJson(target, op.getString("eventType"), op.getString("scope"), op.getJSONObject("payload"));
                    } else if ("sync".equals(kind)) {
                        integration.syncJson(target, op.getString("memoryId"), op.getJSONObject("payload"), op.optLong("ttlSeconds", 2_592_000L));
                    } else if ("notification".equals(kind)) {
                        integration.sendNotification(op.getString("title"), op.getString("body"), op.optString("category", "general"), op.optJSONObject("payload"), op.optLong("ttlSeconds", 604800L));
                    } else { Log.w(TAG, "Unknown outbox operation: " + kind); }
                    queue = withoutFirst(queue);
                    persist(prefs, queue);
                } catch (Exception notYetAuthorizedOrDisconnected) {
                    // Keep the head item. It will retry on next connection or business write.
                    Log.i(TAG, "Outbox paused until Bridge authorization/connection is available");
                    return;
                }
            }
        }
    }

    private static JSONArray read(SharedPreferences prefs) {
        try { return new JSONArray(prefs.getString(KEY, "[]")); }
        catch (Exception malformed) { return new JSONArray(); }
    }
    private static JSONArray withoutFirst(JSONArray source) {
        JSONArray result = new JSONArray(); for (int i = 1; i < source.length(); i++) result.put(source.opt(i)); return result;
    }
    private static void persist(SharedPreferences prefs, JSONArray queue) { prefs.edit().putString(KEY, queue.toString()).apply(); }
}
