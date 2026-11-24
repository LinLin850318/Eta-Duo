package com.moyun.bridge;

/** One-way event callback; payloads are bounded JSON/data, never executable code. */
oneway interface IMoYunBridgeCallback {
    void onEvent(String sourceAppId, String eventType, String scope, in byte[] payload, long createdAtEpochMillis);
}
