package cl.smartriego.app

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

internal class RiegoBluetooth(
    private val status: (String) -> Unit,
    private val received: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()
    private var socket: BluetoothSocket? = null
    var connected = false
        private set

    fun connect(device: BluetoothDevice) {
        disconnect()
        val selected = try {
            device.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805f9b34fb"))
        } catch (_: IOException) {
            status("No se pudo abrir el enlace Bluetooth")
            return
        } catch (_: SecurityException) {
            status("Falta el permiso Dispositivos cercanos")
            return
        }

        socket = selected
        status("Conectando al HC-05…")
        Thread({
            try {
                selected.connect()
                main.post {
                    if (socket === selected) {
                        connected = true
                        status("Bluetooth conectado · Esperando datos")
                    }
                }
                selected.inputStream.bufferedReader(Charsets.US_ASCII).useLines { lines ->
                    lines.forEach { line -> main.post { if (socket === selected) received(line.trim()) } }
                }
            } catch (_: IOException) {
                // Closing the socket also interrupts a pending read.
            } catch (_: SecurityException) {
                // Report a disconnected state on the UI thread.
            } finally {
                runCatching { selected.close() }
                main.post {
                    if (socket === selected) {
                        disconnect()
                        status("Bluetooth desconectado")
                    }
                }
            }
        }, "HC-05").start()
    }

    fun send(id: String, action: String, onFailure: () -> Unit) {
        val selected = socket
        if (selected == null || !connected) {
            onFailure()
            return
        }
        writer.execute {
            try {
                selected.outputStream.write(("$id $action\n").toByteArray(Charsets.US_ASCII))
            } catch (_: IOException) {
                main.post { if (socket === selected) onFailure() }
            }
        }
    }

    fun disconnect() {
        val old = socket
        socket = null
        connected = false
        runCatching { old?.close() }
    }

    fun close() {
        disconnect()
        writer.shutdownNow()
    }
}

internal data class Reading(
    val humidity: Int, val on: Boolean, val mode: String, val threshold: Int
) {
    companion object {
        private val frame = Regex("""SEQUEDAD=(\d{1,3});BOMBA=([01]);MODO=(AUTO|MANUAL);UMBRAL=(\d{1,3})""")

        fun parse(line: String): Reading? {
            val fields = frame.matchEntire(line)?.groupValues ?: return null
            val dryness = fields[1].toInt()
            val threshold = fields[4].toInt()
            if (dryness !in 0..100 || threshold !in 0..100) return null
            return Reading(100 - dryness, fields[2] == "1", fields[3], threshold)
        }
    }
}
