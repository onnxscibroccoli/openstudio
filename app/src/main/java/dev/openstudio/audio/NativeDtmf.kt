package dev.openstudio.audio

object NativeDtmf {
    @Volatile
    var loaded: Boolean = false
        private set

    init {
        try {
            System.loadLibrary("openstudio")
            loaded = true
        } catch (_: UnsatisfiedLinkError) {
            loaded = false
        }
    }

    fun tryCreate(sampleRate: Int): Long {
        if (!loaded) return 0L
        return try {
            nativeCreate(sampleRate)
        } catch (_: UnsatisfiedLinkError) {
            loaded = false
            0L
        }
    }

    fun process(handle: Long, pcm: ShortArray): Int = nativeProcess(handle, pcm)

    fun destroy(handle: Long) {
        if (handle != 0L && loaded) nativeDestroy(handle)
    }

    @JvmStatic external fun nativeCreate(sampleRate: Int): Long
    @JvmStatic external fun nativeProcess(handle: Long, pcm: ShortArray): Int
    @JvmStatic external fun nativeDestroy(handle: Long)
}
