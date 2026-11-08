package com.moyun.bridge;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;

/** Receives authorized shared-data and NoticeFlow events and persists pulled records in app-private storage. */
final class MoYunBridgeInboxRuntime {
    private static final String TAG = "MoYunBridgeInbox";
    private static final String PREFS = "moyun_bridge_inbox_v1";
    private static final String CHANNEL = "moyun_cross_app";
    private static final String[] APPS = {"eta-duo","moyun-weather","moyun-log","noticeflow","xin-liu-notebook","moyun-console","moyun-literature","moyun-workbox"};
    private MoYunBridgeInboxRuntime() { }

    static void start(Context context, MoYunBridgeClient client) {
        Context app = context.getApplicationContext();
        String self = appIdForPackage(app.getPackageName());
        if (self == null) { Log.w(TAG, "Unknown app identity; inbox listener not started"); return; }
        MoYunAppIntegration integration = new MoYunAppIntegration(app, self);
        MoYunBridgeOutbox.flush(app, integration);
        for (String source : APPS) {
            if (source.equals(self)) continue;
            subscribe(app, integration, source, "business.event", "moyun.shared.events", false);
            subscribe(app, integration, source, "data.changed", MoYunAppIntegration.DATA_SCOPE, false);
            subscribe(app, integration, source, "notification.created", MoYunAppIntegration.NOTIFICATION_SCOPE, true);
            replay(app, integration, source, MoYunAppIntegration.DATA_SCOPE, false);
            replay(app, integration, source, MoYunAppIntegration.NOTIFICATION_SCOPE, true);
        }
    }

    private static void subscribe(Context context, MoYunAppIntegration integration, String source, String type, String eventScope, boolean notification) {
        try {
            integration.subscribeJson(source, type, eventScope, (sourceId, eventType, scope, metadata, createdAt) -> {
                String memoryId = metadata.optString("memoryId", "");
                String memoryScope = metadata.optString("memoryScope", eventScope);
                if (memoryId.isEmpty()) {
                    save(context, sourceId, eventScope, "event-" + createdAt + "-" + type.hashCode(), metadata, false);
                    return;
                }
                try {
                    JSONObject record = integration.getJsonMemory(sourceId, memoryId, memoryScope);
                    if (record != null) save(context, sourceId, memoryScope, memoryId, record, notification);
                } catch (Exception error) { Log.w(TAG, "Cannot pull shared record from " + sourceId, error); }
            });
        } catch (Exception deniedOrUnavailable) { Log.i(TAG, "Subscription unavailable for " + source + "/" + type + " (grant or connection required)"); }
    }

    private static void replay(Context context, MoYunAppIntegration integration, String source, String scope, boolean notification) {
        try {
            String[] ids = integration.listMemoryIds(source, scope);
            if (ids == null) return;
            for (String id : ids) {
                try {
                    JSONObject record = integration.getJsonMemory(source, id, scope);
                    if (record != null) save(context, source, scope, id, record, notification);
                } catch (Exception ignored) { }
            }
        } catch (Exception deniedOrUnavailable) { /* exact-scope read grant intentionally required */ }
    }

    private static void save(Context context, String source, String scope, String id, JSONObject record, boolean notification) {
        String key = source + "|" + scope + "|" + id;
        android.content.SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean isNew = !prefs.contains(key);
        prefs.edit().putString(key, record.toString()).apply();
        if (prefs.getAll().size() > 500) {
            for (String oldKey : prefs.getAll().keySet()) {
                if (oldKey.startsWith("eta-duo|") || oldKey.startsWith("moyun-" ) || oldKey.startsWith("noticeflow|") || oldKey.startsWith("xin-liu-")) { prefs.edit().remove(oldKey).apply(); break; }
            }
        }
        if (isNew && notification && "com.spark.noticeflow".equals(context.getPackageName())) postNotice(context, id, record);
    }

    private static void postNotice(Context context, String id, JSONObject record) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(new NotificationChannel(CHANNEL, "墨云跨应用通知", NotificationManager.IMPORTANCE_DEFAULT));
        String title = record.optString("title", "墨云消息");
        String body = record.optString("body", "收到一条跨应用消息");
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(context, CHANNEL) : new Notification.Builder(context);
        builder.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(body).setAutoCancel(true);
        manager.notify(id.hashCode(), builder.build());
    }

    private static String appIdForPackage(String name) {
        switch (name) {
            case "com.eta.duo.dlam": return "eta-duo";
            case "com.moyun.weather.dlam": return "moyun-weather";
            case "com.moyun.log.dlam": return "moyun-log";
            case "com.spark.noticeflow": return "noticeflow";
            case "com.notebook.dlam": return "xin-liu-notebook";
            case "com.moyun.console": return "moyun-console";
            case "com.moyun.literature": return "moyun-literature";
            case "com.dlam.work": return "moyun-workbox";
            default: return null;
        }
    }
}
