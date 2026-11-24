package com.moyun.bridge;

import com.moyun.bridge.IMoYunBridgeCallback;

/** Cross-app API. Every call is checked against package signature and explicit exact-scope grants. */
interface IMoYunBridge {
    String getProtocolVersion();
    boolean isTrustedCaller();

    byte[] encryptData(String scope, in byte[] plaintext);
    byte[] decryptData(String ownerAppId, String scope, in byte[] envelope);

    void publishEvent(String targetAppId, String eventType, String scope, in byte[] payload);
    void subscribeEvents(String sourceAppId, String eventType, String scope, IMoYunBridgeCallback callback);
    void unsubscribeEvents(String sourceAppId, String eventType, String scope, IMoYunBridgeCallback callback);

    void putMemory(String memoryId, String scope, in byte[] content, long ttlSeconds);
    byte[] getMemory(String ownerAppId, String memoryId, String scope);
    String[] listMemoryIds(String ownerAppId, String scope);
    void deleteMemory(String ownerAppId, String memoryId, String scope);
}
