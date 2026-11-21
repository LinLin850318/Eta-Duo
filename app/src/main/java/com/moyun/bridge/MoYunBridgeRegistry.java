package com.moyun.bridge;

import android.content.Context;

/** Process-wide access to the optional bridge connection bootstrapped by the SDK provider. */
public final class MoYunBridgeRegistry {
    private static volatile MoYunBridgeClient client;
    private MoYunBridgeRegistry() { }

    static void install(MoYunBridgeClient value) { client = value; }
    static void clear(MoYunBridgeClient value) { if (client == value) client = null; }

    /** Returns null when the bridge SDK provider has not initialized in this process. */
    public static MoYunBridgeClient get() { return client; }

    /** The plugin is optional; this check never downloads or installs an APK. */
    public static boolean isPluginInstalled(Context context) {
        return MoYunBridgeClient.isInstalled(context);
    }
}
