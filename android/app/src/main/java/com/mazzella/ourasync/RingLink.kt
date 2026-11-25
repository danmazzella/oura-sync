package com.mazzella.ourasync

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelUuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import uniffi.oura_core.BleWriter
import uniffi.oura_core.RingSession
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.resume

/**
 * One GATT connection to the ring, bridged to oura-core's [RingSession]: Rust writes request
 * frames through [write], and every notification is pushed back with `pushFrame`. Auth, sync
 * and decoding all stay in Rust; this only moves bytes. Android port of open_health's
 * BLETransport.swift.
 */
@SuppressLint("MissingPermission") // callers check BLUETOOTH_SCAN/CONNECT first
class RingLink private constructor(private val log: (String) -> Unit) : BleWriter {

    companion object {
        val SERVICE: UUID = UUID.fromString("98ed0001-a541-11e4-b6a0-0002a5d5c51b")
        private val WRITE: UUID = UUID.fromString("98ed0002-a541-11e4-b6a0-0002a5d5c51b")
        // Ring 4 notifies on …0003; Ring 5 adds …0004-0006.
        private val NOTIFY = (3..6).map { UUID.fromString("98ed000$it-a541-11e4-b6a0-0002a5d5c51b") }.toSet()
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val HISTORY_FLUSH_BYTES = 32 * 1024

        fun adapter(ctx: Context): BluetoothAdapter =
            (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                ?.takeIf { it.isEnabled } ?: error("Bluetooth is off")

        /** Finds a ring advertising the Oura service (a reset ring has no "Oura" name). */
        suspend fun scan(ctx: Context, timeoutMs: Long = 20_000): BluetoothDevice {
            val scanner = adapter(ctx).bluetoothLeScanner ?: error("Bluetooth is off")
            return withTimeout(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    val cb = object : ScanCallback() {
                        override fun onScanResult(type: Int, r: ScanResult) {
                            scanner.stopScan(this)
                            if (cont.isActive) cont.resume(r.device)
                        }
                        override fun onScanFailed(code: Int) {
                            if (cont.isActive) cont.resumeWith(Result.failure(IllegalStateException("scan failed ($code)")))
                        }
                    }
                    scanner.startScan(
                        listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build()),
                        ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb,
                    )
                    cont.invokeOnCancellation { scanner.stopScan(cb) }
                }
            }
        }

        /** Connects, subscribes, and returns a link whose [session] is ready for pair/sync. */
        suspend fun open(ctx: Context, device: BluetoothDevice, bond: Boolean, log: (String) -> Unit): RingLink {
            if (bond) ensureBonded(ctx, device, log)
            val link = RingLink(log)
            try {
                link.connect(ctx, device)
            } catch (e: Throwable) {
                link.close("connect failed")
                throw e
            }
            return link
        }

        /** The ring only keeps talking to bonded centrals once it holds a key, so bond while it's fresh. */
        private suspend fun ensureBonded(ctx: Context, device: BluetoothDevice, log: (String) -> Unit) {
            if (device.bondState == BluetoothDevice.BOND_BONDED) return
            log("bonding with ${device.address}… (accept the pairing prompt if one appears)")
            val bonded = CompletableDeferred<Boolean>()
            val rx = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    if (d?.address != device.address) return
                    when (i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)) {
                        BluetoothDevice.BOND_BONDED -> bonded.complete(true)
                        BluetoothDevice.BOND_NONE -> bonded.complete(false)
                    }
                }
            }
            ctx.registerReceiver(rx, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED), Context.RECEIVER_EXPORTED)
            try {
                if (!device.createBond()) error("couldn't start bonding")
                if (!withTimeout(60_000) { bonded.await() }) error("bonding was rejected")
            } finally {
                ctx.unregisterReceiver(rx)
            }
        }
    }

    val session = RingSession(this)
    private val thread = HandlerThread("ring-gatt").apply { start() }
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var closed = false

    // One GATT op at a time: connect steps await `step`, Rust writes go through a queue
    // that waits for each write's acknowledgement.
    private var step: CompletableDeferred<Int>? = null
    private val writes = LinkedBlockingQueue<ByteArray>()
    private val writeAck = Semaphore(0)
    private var writer: Thread? = null

    // History arrives as thousands of tiny notifications; coalesce them so Rust's frame
    // channel can't lag. Only touched on the GATT handler thread.
    private val history = ByteArrayOutputStream()

    private suspend fun await(timeoutMs: Long = 15_000, what: String, start: () -> Boolean): Int {
        val d = CompletableDeferred<Int>().also { step = it }
        if (!start()) error("$what: request refused")
        val status = withTimeout(timeoutMs) { d.await() }
        if (status != BluetoothGatt.GATT_SUCCESS) error("$what failed (status $status)")
        return status
    }

    private suspend fun connect(ctx: Context, device: BluetoothDevice) {
        log("connecting to ${device.address}…")
        await(30_000, "connect") {
            gatt = device.connectGatt(ctx, false, callback, BluetoothDevice.TRANSPORT_LE,
                BluetoothDevice.PHY_LE_1M_MASK, Handler(thread.looper))
            gatt != null
        }
        val g = gatt!!
        await(what = "MTU request") { g.requestMtu(247) }
        // Reconnecting while the previous link is still tearing down can make Android
        // report an empty service list; give it a moment and look again.
        var svc: android.bluetooth.BluetoothGattService? = null
        for (attempt in 1..3) {
            await(what = "service discovery") { g.discoverServices() }
            svc = g.getService(SERVICE)
            if (svc != null) break
            log("ring services not ready, retrying…")
            kotlinx.coroutines.delay(1_500)
        }
        if (svc == null) error("not an Oura ring (service missing)")
        writeChar = svc.getCharacteristic(WRITE) ?: error("ring has no write characteristic")
        val notify = svc.characteristics.filter { it.uuid in NOTIFY }
        if (notify.isEmpty()) error("ring has no notify characteristics")
        for (c in notify) {
            g.setCharacteristicNotification(c, true)
            val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            await(what = "subscribe ${c.uuid}") {
                g.writeDescriptor(c.getDescriptor(CCCD), value) == BluetoothStatusCodes.SUCCESS
            }
        }
        writer = thread(name = "ring-writer", isDaemon = true) { drainWrites() }
        log("connected")
    }

    private fun drainWrites() {
        try {
            while (!closed) {
                val data = writes.take()
                val rc = gatt?.writeCharacteristic(writeChar!!, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                if (rc != BluetoothStatusCodes.SUCCESS || !writeAck.tryAcquire(10, TimeUnit.SECONDS)) {
                    close("write failed (rc=$rc)")
                    return
                }
            }
        } catch (_: InterruptedException) {
        }
    }

    /** Called by Rust: fire-and-forget; responses arrive as notifications. */
    override fun write(data: ByteArray) {
        if (!closed) writes.put(data)
    }

    @Synchronized
    fun close(reason: String) {
        if (closed) return
        closed = true
        session.cancel(reason)
        writer?.interrupt()
        gatt?.disconnect()
        gatt?.close()
        thread.quitSafely()
        step?.completeExceptionally(IllegalStateException(reason))
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when {
                newState == BluetoothProfile.STATE_CONNECTED -> step?.complete(status)
                else -> {
                    log("disconnected (status $status)")
                    step?.complete(if (status == BluetoothGatt.GATT_SUCCESS) -1 else status)
                    close("ring disconnected")
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { step?.complete(status) }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { step?.complete(status) }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { step?.complete(status) }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) writeAck.release() else close("write NAK (status $status)")
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (closed) return
            if (isHistoryPayload(value)) {
                history.write(value)
                if (history.size() >= HISTORY_FLUSH_BYTES) flushHistory()
                return
            }
            // A command reply or batch summary ends the history burst: keep byte order.
            flushHistory()
            session.pushFrame(value)
        }
    }

    private fun flushHistory() {
        if (history.size() == 0) return
        session.pushFrame(history.toByteArray())
        history.reset()
    }

    /** History packets are tags >= 0x41 or extended `0x2f … 0x43`; one notification may hold several. */
    private fun isHistoryPayload(d: ByteArray): Boolean {
        var off = 0
        while (off < d.size) {
            if (off + 2 > d.size) return false
            val tag = d[off].toInt() and 0xff
            val len = d[off + 1].toInt() and 0xff
            val end = off + 2 + len
            if (end > d.size) return false
            val hist = tag >= 0x41 || (tag == 0x2f && len >= 1 && (d[off + 2].toInt() and 0xff) == 0x43)
            if (!hist) return false
            off = end
        }
        return off > 0
    }
}
