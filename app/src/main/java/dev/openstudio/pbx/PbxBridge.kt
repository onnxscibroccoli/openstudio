package dev.openstudio.pbx

class PbxBridge private constructor() {
    companion object {
        @Volatile
        var loaded: Boolean = false
            private set

        @Volatile
        var boundPort: Int = -1
            private set

        init {
            try {
                System.loadLibrary("openstudio")
                loaded = true
            } catch (_: UnsatisfiedLinkError) {
                loaded = false
            }
        }

        fun start(port: Int = 5060): Int {
            if (!loaded) return -1
            boundPort = nativeStart(port)
            if (boundPort > 0) {
                nativeUpsertExtension("1000", "1000", "Handset")
                nativeUpsertExtension("1001", "1001", "Agent")
                nativeUpsertExtension("1002", "1002", "Voicemail")
            }
            return boundPort
        }

        fun stop() {
            if (loaded) nativeStop()
            boundPort = -1
        }

        @JvmStatic external fun nativeStart(port: Int): Int
        @JvmStatic external fun nativeStop()
        @JvmStatic external fun nativeUpsertExtension(user: String, password: String, display: String): Int
        @JvmStatic external fun nativeExtensionRegistered(user: String): Boolean
        @JvmStatic external fun nativeOpenCellular(tag: String): Int
        @JvmStatic external fun nativeInviteExtension(user: String): Int
        @JvmStatic external fun nativeBridge(a: Int, b: Int): Int
        @JvmStatic external fun nativeUnbridge(channel: Int)
        @JvmStatic external fun nativeHangup(channel: Int)
        @JvmStatic external fun nativePushDownlink(channel: Int, pcm: ShortArray): Int
        @JvmStatic external fun nativeInjectUplink(channel: Int, pcm: ShortArray): Int
        @JvmStatic external fun nativePullUplink(channel: Int, dst: ShortArray): Int
        @JvmStatic external fun nativePollEvent(): String
        @JvmStatic external fun nativeLastError(): String
    }
}
