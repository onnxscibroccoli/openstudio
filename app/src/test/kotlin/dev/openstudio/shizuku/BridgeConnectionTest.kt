package dev.openstudio.shizuku

import org.junit.Assert.*
import org.junit.Test

class BridgeConnectionTest {
    private class Fake : BridgeConnection.Backend {
        var alive = true
        var supported = true
        var granted = false
        var permanent = false
        var requests = 0
        var binds = 0
        var unbinds = 0
        var throwBind = false
        override fun alive() = alive
        override fun supported() = supported
        override fun granted() = granted
        override fun deniedPermanently() = permanent
        override fun requestPermission() { requests++ }
        override fun bind() { binds++; if (throwBind) error("dead binder") }
        override fun unbind() { unbinds++ }
    }
    private val backend = Fake()
    private val connection = BridgeConnection(backend) { _, _ -> }

    @Test fun startupNeverPromptsWithoutUserAction() {
        repeat(3) { connection.refresh() }
        assertEquals(0, backend.requests)
        assertEquals(0, backend.binds)
        assertEquals(BridgeConnection.State.PERMISSION_REQUIRED, connection.state)
    }
    @Test fun permissionRequestIsSingleAndGrantBindsOnce() {
        repeat(3) { connection.requestPermission() }
        assertEquals(1, backend.requests)
        backend.granted = true
        connection.permissionResult(true)
        connection.refresh()
        assertEquals(1, backend.binds)
        connection.connected(2000)
        connection.refresh()
        assertEquals(BridgeConnection.State.READY, connection.state)
        assertEquals(1, backend.binds)
    }
    @Test fun denialDoesNotBindOrReprompt() {
        connection.requestPermission()
        connection.permissionResult(false)
        assertEquals(BridgeConnection.State.DENIED, connection.state)
        assertEquals(0, backend.binds)
        assertEquals(1, backend.requests)
    }
    @Test fun permanentDenialDoesNotPrompt() {
        backend.permanent = true
        connection.requestPermission()
        assertEquals(BridgeConnection.State.DENIED, connection.state)
        assertEquals(0, backend.requests)
    }
    @Test fun binderDeathAndRestartReconnect() {
        backend.granted = true
        connection.refresh()
        connection.connected(2000)
        backend.alive = false
        connection.binderDied()
        assertEquals(BridgeConnection.State.STOPPED, connection.state)
        backend.alive = true
        connection.refresh()
        assertEquals(2, backend.binds)
        connection.connected(2000)
        assertEquals(BridgeConnection.State.READY, connection.state)
    }
    @Test fun timeoutCleansConnectionAndAllowsRetry() {
        backend.granted = true
        connection.refresh()
        connection.timedOut()
        assertEquals(BridgeConnection.State.ERROR, connection.state)
        assertEquals(1, backend.unbinds)
        connection.requestPermission()
        assertEquals(2, backend.binds)
    }
    @Test fun lateConnectionAfterTimeoutIsNotReady() {
        backend.granted = true
        connection.refresh()
        connection.timedOut()
        connection.connected(2000)
        assertNotEquals(BridgeConnection.State.READY, connection.state)
    }
    @Test fun permissionRevocationDropsReadyService() {
        backend.granted = true
        connection.refresh()
        connection.connected(2000)
        backend.granted = false
        connection.refresh()
        assertEquals(1, backend.unbinds)
        assertEquals(BridgeConnection.State.PERMISSION_REQUIRED, connection.state)
    }
    @Test fun bindExceptionIsRecoverable() {
        backend.granted = true
        backend.throwBind = true
        connection.refresh()
        assertEquals(BridgeConnection.State.ERROR, connection.state)
        backend.throwBind = false
        connection.requestPermission()
        connection.connected(2000)
        assertEquals(BridgeConnection.State.READY, connection.state)
    }
    @Test fun stoppedOrUnsupportedServerCannotRequestOrBind() {
        backend.alive = false
        connection.requestPermission()
        assertEquals(BridgeConnection.State.STOPPED, connection.state)
        backend.alive = true
        backend.supported = false
        connection.requestPermission()
        assertEquals(BridgeConnection.State.UNSUPPORTED, connection.state)
        assertEquals(0, backend.binds)
        assertEquals(0, backend.requests)
    }
}
