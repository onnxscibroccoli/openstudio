package dev.openstudio.shizuku

/** Platform-free lifecycle. Call from the main thread; permission prompts are user initiated. */
internal class BridgeConnection(
    private val backend: Backend,
    private val publish: (State, String) -> Unit,
) {
    interface Backend {
        fun alive(): Boolean
        fun supported(): Boolean
        fun granted(): Boolean
        fun deniedPermanently(): Boolean
        fun requestPermission()
        fun bind()
        fun unbind()
    }

    enum class State { STOPPED, UNSUPPORTED, PERMISSION_REQUIRED, DENIED, REQUESTING, BINDING, READY, ERROR }
    var state = State.STOPPED
        private set
    private var registered = false

    private fun update(next: State, message: String) {
        state = next
        publish(next, message)
    }

    fun refresh() = guarded {
        when {
            !backend.alive() -> binderDied()
            !backend.supported() -> update(State.UNSUPPORTED, "Update Shizuku to API v11 or newer.")
            !backend.granted() -> {
                release()
                if (state != State.REQUESTING) {
                    update(State.PERMISSION_REQUIRED, "Tap Connect Shizuku to authorize OpenStudio.")
                }
            }
            state != State.READY && state != State.BINDING -> {
                release()
                update(State.BINDING, "Connecting to the Shizuku service…")
                registered = true
                backend.bind()
            }
        }
    }

    fun requestPermission() = guarded {
        if (!backend.alive() || !backend.supported() || backend.granted()) {
            refresh()
        } else if (state != State.REQUESTING) {
            if (backend.deniedPermanently()) {
                update(State.DENIED, "Authorization denied. Allow OpenStudio in Shizuku’s authorized apps, then retry.")
            } else {
                update(State.REQUESTING, "Waiting for your Shizuku permission decision…")
                backend.requestPermission()
            }
        }
    }

    fun permissionResult(granted: Boolean) {
        if (granted) refresh() else {
            release()
            update(State.DENIED, "Shizuku permission denied. You can retry Connect Shizuku.")
        }
    }

    fun connected(uid: Int) = guarded {
        if (state != State.BINDING || !backend.alive() || !backend.granted()) {
            release()
            refresh()
        } else {
            update(State.READY, "Shizuku connected (UID $uid). Cellular audio capability is separate.")
        }
    }

    fun binderDied() {
        registered = false // The dead server cannot retain a client connection.
        update(State.STOPPED, "Shizuku is not running. Start it in the Shizuku app, then return here.")
    }

    fun disconnected() {
        release()
        update(State.ERROR, "Shizuku service disconnected. Tap Connect Shizuku to retry.")
    }

    fun timedOut() {
        if (state == State.BINDING) fail("Shizuku service connection timed out. Tap Connect Shizuku to retry.")
    }

    fun fail(message: String) {
        release()
        update(State.ERROR, message)
    }

    private fun release() {
        if (registered) {
            registered = false
            try { backend.unbind() } catch (_: Exception) { /* Dead Binder cleanup is best effort. */ }
        }
    }

    private inline fun guarded(block: () -> Unit) {
        try { block() } catch (e: Exception) {
            fail("Shizuku connection failed (${e.javaClass.simpleName}). Tap Connect Shizuku to retry.")
        }
    }
}
