package dev.openstudio.bridge;

interface IAudioBridgeService {
    int openStreams(int sampleRate, boolean downlink, boolean uplink) = 0;
    byte[] readDownlink(int maxBytes) = 1;
    int writeUplink(in byte[] pcm) = 2;
    void closeStreams() = 3;
    int forceCommunicationRoute(int forceUse) = 4;
    int allowCapture(String packageName) = 5;
    String lastError() = 6;
    int serviceUid() = 7;
    void destroy() = 16777114;
}
