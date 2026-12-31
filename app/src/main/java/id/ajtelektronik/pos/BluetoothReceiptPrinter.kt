package id.ajtelektronik.pos

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

@SuppressLint("MissingPermission")
internal class BluetoothReceiptPrinter(private val context: Context) : ReceiptPrinter {
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    private fun hasConnectPermission() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun <T> checkAdapter(action: (android.bluetooth.BluetoothAdapter) -> T): T {
        val bluetooth = adapter ?: throw PrinterFailure(PrinterProblem.UNSUPPORTED)
        if (!hasConnectPermission()) throw PrinterFailure(PrinterProblem.PERMISSION)
        try {
            if (!bluetooth.isEnabled) throw PrinterFailure(PrinterProblem.BLUETOOTH_OFF)
            return action(bluetooth)
        } catch (_: SecurityException) {
            throw PrinterFailure(PrinterProblem.PERMISSION)
        }
    }

    override fun availability() = try {
        checkAdapter { bluetooth ->
            PrinterAvailability(bluetooth.bondedDevices.filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
                .map { PairedPrinter(it.address, it.name ?: it.address) }
                .sortedWith(compareBy({ it.name.lowercase() }, { it.address })))
        }
    } catch (failure: PrinterFailure) {
        PrinterAvailability(problem = failure.problem)
    }

    override suspend fun send(address: String?, data: ByteArray, pause: Long, onConnected: () -> Unit) {
        if (address == null) throw PrinterFailure(PrinterProblem.NO_PRINTER)
        val writing = AtomicBoolean(false)
        try {
            val completed = withTimeoutOrNull(CONNECT_LIMIT + SendPacing.millis(data.size, pause)) {
                coroutineScope {
                    val socket = checkAdapter { bluetooth ->
                        val device = bluetooth.bondedDevices.firstOrNull { it.address == address }
                            ?: throw PrinterFailure(PrinterProblem.NOT_PAIRED)
                        // Android 12+ would require scan permission to cancel discovery. This app only uses bonded devices.
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) bluetooth.cancelDiscovery()
                        device.createRfcommSocketToServiceRecord(SPP)
                    }
                    try {
                        suspendCancellableCoroutine { continuation ->
                            continuation.invokeOnCancellation { socket.closeQuietly() }
                            launch(Dispatchers.IO) {
                                try {
                                    socket.connect()
                                    onConnected()
                                    checkPaper(socket)
                                    writing.set(true)
                                    // Kirim bertahap lalu tunggu sebentar sebelum menutup sambungan. Tanpa ini, struk panjang
                                    // terpotong: close() memutus Bluetooth saat sisa data masih di jalan, dan printer murah
                                    // dengan buffer kecil membuang data yang datang lebih cepat dari yang bisa dicetak.
                                    for (start in data.indices step SendPacing.CHUNK) {
                                        socket.outputStream.write(data, start, minOf(SendPacing.CHUNK, data.size - start))
                                        socket.outputStream.flush()
                                        delay(pause)
                                    }
                                    delay(SendPacing.LINGER)
                                    continuation.resume(Unit)
                                } catch (error: IOException) {
                                    continuation.resumeWithException(error)
                                } catch (error: PrinterFailure) {
                                    continuation.resumeWithException(error)
                                } catch (error: SecurityException) {
                                    continuation.resumeWithException(error)
                                }
                            }
                        }
                    } finally {
                        socket.closeQuietly()
                    }
                }
            }
            if (completed == null) throw PrinterFailure(if (writing.get()) PrinterProblem.UNKNOWN else PrinterProblem.OFFLINE)
        } catch (_: IOException) {
            throw PrinterFailure(if (writing.get()) PrinterProblem.UNKNOWN else PrinterProblem.OFFLINE)
        } catch (_: SecurityException) {
            throw PrinterFailure(if (writing.get()) PrinterProblem.UNKNOWN else PrinterProblem.PERMISSION)
        }
    }

    private suspend fun checkPaper(socket: BluetoothSocket) {
        socket.outputStream.write(byteArrayOf(0x10, 0x04, 0x04)) // DLE EOT 4: paper sensor.
        socket.outputStream.flush()
        val input = socket.inputStream
        val status = withTimeoutOrNull(350) {
            while (input.available() == 0) delay(25)
            input.read()
        } ?: return // Many compatible printers accept data without returning sensor status.
        if (status and 0x93 == 0x12 && status and 0x60 == 0x60) throw PrinterFailure(PrinterProblem.PAPER)
    }

    private fun BluetoothSocket.closeQuietly() { runCatching { close() } }

    private companion object {
        const val CONNECT_LIMIT = 10_000L
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

/** Laju kirim ke printer: 256 byte tiap 80 ms (sekitar 3 KB/detik, masih lebih cepat dari kecepatan cetak), lalu jeda 1,5 detik. */
internal object SendPacing {
    const val CHUNK = 256
    const val PAUSE = 80L
    /** Struk gambar: sekitar 10 KB/detik. Satu detik cetak memakai sampai 19 KB gambar, jadi buffer printer tidak menumpuk. */
    const val IMAGE_PAUSE = 25L
    const val LINGER = 1_500L

    /** Lama pengiriman [bytes] byte termasuk jeda akhir, untuk batas waktu. */
    fun millis(bytes: Int, pause: Long = PAUSE): Long = (bytes + CHUNK - 1) / CHUNK * pause + LINGER
}
