package dev.openstudio.audio

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothServerSocket
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hands-free control channel for a paired loopback dongle.
 * Audio itself is the SCO PCM device, not this RFCOMM socket.
 */
class HfpAtCommandEmulator(private val adapter: BluetoothAdapter) {
    private val running = AtomicBoolean(false)
    private var server: BluetoothServerSocket? = null
    private var thread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        thread = Thread {
            try {
                val socket = adapter.listenUsingRfcommWithServiceRecord("OpenStudioHF", HFP_UUID)
                server = socket
                while (running.get()) {
                    val client = socket.accept()
                    val reader = BufferedReader(InputStreamReader(client.inputStream))
                    val writer = BufferedWriter(OutputStreamWriter(client.outputStream))
                    fun send(line: String) {
                        writer.write(line)
                        writer.write("\r\n")
                        writer.flush()
                    }
                    while (running.get()) {
                        val line = reader.readLine() ?: break
                        handle(line.trim(), ::send)
                    }
                    runCatching { client.close() }
                }
            } catch (_: SecurityException) {
                running.set(false)
            } catch (_: Throwable) {
                running.set(false)
            }
        }.also { it.name = "openstudio-hfp"; it.start() }
    }

    fun stop() {
        running.set(false)
        runCatching { server?.close() }
        thread?.join(400)
        thread = null
        server = null
    }

    private fun handle(line: String, send: (String) -> Unit) {
        val upper = line.uppercase()
        when {
            upper.startsWith("AT+BRSF") -> {
                send("+BRSF: 23")
                send("OK")
            }
            upper.startsWith("AT+CIND=?") -> {
                send("+CIND: (\"call\",(0,1)),(\"callsetup\",(0-3)),(\"service\",(0,1)),(\"signal\",(0-5)),(\"roam\",(0,1)),(\"battchg\",(0-5)),(\"callheld\",(0-2))")
                send("OK")
            }
            upper.startsWith("AT+CIND?") -> {
                send("+CIND: 1,0,1,5,0,5,0")
                send("OK")
            }
            upper.startsWith("AT+CMER") || upper.startsWith("AT+CLIP") || upper.startsWith("AT+NREC") ||
                upper.startsWith("AT+VGS") || upper.startsWith("AT+VGM") || upper.startsWith("AT+BAC") ||
                upper.startsWith("AT+BCS") || upper == "ATA" || upper.startsWith("AT+CHUP") -> send("OK")
            upper.startsWith("AT+CHLD=?") -> {
                send("+CHLD: (0,1,1x,2,2x,3)")
                send("OK")
            }
            upper == "AT" || upper.startsWith("AT+") -> send("OK")
            else -> send("ERROR")
        }
    }

    companion object {
        val HFP_UUID: UUID = UUID.fromString("0000111E-0000-1000-8000-00805F9B34FB")
    }
}
