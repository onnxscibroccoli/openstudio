package dev.openstudio.bridge;

interface IAudioBridgeService {
    int openStreams(int sampleRate, boolean downlink, boolean uplink);
    byte[] readDownlink(int maxBytes);
    int writeUplink(in byte[] pcm);
    void closeStreams();
    int forceCommunicationRoute(int forceUse);
    int allowCapture(String packageName);
    String lastError();
    int serviceUid();
    void destroy() = 16777114;
}
