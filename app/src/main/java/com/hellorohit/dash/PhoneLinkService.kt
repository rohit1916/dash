package com.hellorohit.dash

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import java.util.UUID

/**
 * The iPhone link.
 *
 * Every iPhone has three standard Bluetooth Low Energy services that any paired
 * accessory (smartwatches, car dashboards, bike computers) may use without an app:
 *  - ANCS: all notifications, with answer/decline actions for calls
 *  - AMS:  now-playing info and play/pause/skip/volume for whatever app is playing music
 *  - Battery Service: the phone's battery level
 *
 * Dash advertises itself as a Bluetooth accessory. When the iPhone connects and pairs,
 * Dash subscribes to those services. Audio and calls still go through the head unit's
 * normal Bluetooth (A2DP/HFP) connection, exactly as today.
 */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class PhoneLinkService : Service(), PhoneHub.Actions {

    companion object {
        val ANCS: UUID = UUID.fromString("7905F431-B5CE-4E99-A40F-4B1E122D00D0")
        val ANCS_NOTIFICATION_SOURCE: UUID = UUID.fromString("9FBF120D-6301-42D9-8C58-25E699A21DBD")
        val ANCS_CONTROL_POINT: UUID = UUID.fromString("69D1D8F3-45E1-49A8-9821-9BBDFDAAD9D9")
        val ANCS_DATA_SOURCE: UUID = UUID.fromString("22EAC6E9-24D6-4BB5-BE44-B36ACE7C7BFB")
        val AMS: UUID = UUID.fromString("89D3502B-0F36-433A-8EF4-C502AD55F8DC")
        val AMS_REMOTE_COMMAND: UUID = UUID.fromString("9B3C81D8-57B1-4A8A-B8DF-0E56F7CA51C2")
        val AMS_ENTITY_UPDATE: UUID = UUID.fromString("2F7CABCE-808D-411F-9A0C-BB92BA96C102")
        val BATTERY: UUID = UUID.fromString("0000180F-0000-1000-8000-00805f9b34fb")
        val BATTERY_LEVEL: UUID = UUID.fromString("00002A19-0000-1000-8000-00805f9b34fb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        val DASH_SERVICE: UUID = UUID.fromString("5A1D0001-6C6F-4B8E-9D1A-0D1A5E000001")
        val DASH_CHAR: UUID = UUID.fromString("5A1D0002-6C6F-4B8E-9D1A-0D1A5E000001")

        private const val CHANNEL = "phone_link"

        fun start(ctx: Context) {
            val i = Intent(ctx, PhoneLinkService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                // Some head units block background starts; the activity retries on resume.
            }
        }

        fun hasPermissions(ctx: Context): Boolean {
            if (Build.VERSION.SDK_INT < 31) return true
            return listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
                .all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private var manager: BluetoothManager? = null
    private var adapter: BluetoothAdapter? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var server: BluetoothGattServer? = null
    private var gatt: BluetoothGatt? = null
    private var phone: BluetoothDevice? = null
    private var advertising = false
    private var started = false

    // ---- GATT operation queue (Android allows one operation at a time) ----
    private val ops = ArrayDeque<() -> Boolean>()
    private var busy = false
    private var opSeq = 0

    // ---- ANCS state ----
    private val pending = HashMap<Int, Pair<Int, Int>>() // uid -> (category, flags)
    private val attrQueue = ArrayDeque<Int>()
    private var attrInFlight: Int? = null
    private val dataBuf = ByteArrayOutputStream()

    // =========================================================
    // Service lifecycle
    // =========================================================

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        PhoneHub.actions = this
        val f = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        registerReceiver(btReceiver, f)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!started) begin()
        return START_STICKY
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(btReceiver)
        } catch (e: Exception) {
        }
        stopAll()
        if (PhoneHub.actions === this) PhoneHub.actions = null
        super.onDestroy()
    }

    private fun goForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "iPhone link", NotificationManager.IMPORTANCE_MIN)
            )
            Notification.Builder(this, CHANNEL)
        } else {
            Notification.Builder(this).setPriority(Notification.PRIORITY_MIN)
        }
        val n = b.setContentTitle("Dash")
            .setContentText("Keeping your iPhone connected")
            .setSmallIcon(R.drawable.ic_bluetooth)
            .setOngoing(true)
            .build()
        try {
            startForeground(7, n)
        } catch (e: Exception) {
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val s = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                    if (s == BluetoothAdapter.STATE_ON) {
                        stopAll(); begin()
                    } else if (s == BluetoothAdapter.STATE_OFF) {
                        stopAll(); PhoneHub.setLink(PhoneHub.Link.BLUETOOTH_OFF)
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    val st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
                    if (d != null && d.address == phone?.address && st == BluetoothDevice.BOND_BONDED) {
                        h.postDelayed({ gatt?.discoverServices() }, 600)
                    }
                }
            }
        }
    }

    // =========================================================
    // Start: advertise as an accessory the iPhone can connect to
    // =========================================================

    private fun begin() {
        started = true
        manager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val a = manager?.adapter
        adapter = a
        if (a == null) {
            PhoneHub.setLink(PhoneHub.Link.NO_BLUETOOTH, "This screen doesn't expose Bluetooth to apps")
            return
        }
        if (!hasPermissions(this)) {
            PhoneHub.setLink(PhoneHub.Link.NEEDS_PERMISSION)
            started = false
            return
        }
        if (!a.isEnabled) {
            PhoneHub.setLink(PhoneHub.Link.BLUETOOTH_OFF)
            started = false // the bluetooth receiver restarts us when it turns on
            return
        }
        val adv = a.bluetoothLeAdvertiser
        if (adv == null) {
            PhoneHub.setLink(
                PhoneHub.Link.UNSUPPORTED,
                "This screen's Bluetooth chip can't act as a Bluetooth LE accessory"
            )
            return
        }
        advertiser = adv
        try {
            server = manager?.openGattServer(this, serverCallback)?.also { s ->
                val svc = BluetoothGattService(DASH_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
                svc.addCharacteristic(
                    BluetoothGattCharacteristic(
                        DASH_CHAR,
                        BluetoothGattCharacteristic.PROPERTY_READ,
                        BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED
                    )
                )
                s.addService(svc)
            }
        } catch (e: Exception) {
            server = null
        }
        startAdvertising(withName = true)
    }

    private fun startAdvertising(withName: Boolean) {
        val adv = advertiser ?: return
        if (advertising) return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder().setIncludeDeviceName(false)
        if (Build.VERSION.SDK_INT >= 31) {
            // "Solicitation" makes the iPhone list Dash in Settings › Bluetooth
            data.addServiceSolicitationUuid(ParcelUuid(ANCS))
        } else {
            data.addServiceUuid(ParcelUuid(DASH_SERVICE))
        }
        val scan = AdvertiseData.Builder().setIncludeDeviceName(withName).build()
        try {
            adv.startAdvertising(settings, data.build(), scan, object : AdvertiseCallback() {
                override fun onStartSuccess(s: AdvertiseSettings?) {
                    advertising = true
                    if (!PhoneHub.connected) PhoneHub.setLink(PhoneHub.Link.WAITING, adapterName())
                }

                override fun onStartFailure(errorCode: Int) {
                    advertising = false
                    if (errorCode == AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE && withName) {
                        startAdvertising(withName = false)
                    } else if (errorCode == AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED) {
                        advertising = true
                    } else {
                        PhoneHub.setLink(
                            PhoneHub.Link.UNSUPPORTED,
                            "Bluetooth LE advertising failed (code $errorCode)"
                        )
                    }
                }
            }.also { advCallback = it })
        } catch (e: Exception) {
            PhoneHub.setLink(PhoneHub.Link.UNSUPPORTED, "its Bluetooth can't run accessory mode")
            stopSelf()
        }
    }

    private var advCallback: AdvertiseCallback? = null

    private fun stopAdvertising() {
        try {
            advCallback?.let { advertiser?.stopAdvertising(it) }
        } catch (e: Exception) {
        }
        advertising = false
    }

    private fun adapterName(): String = try {
        adapter?.name ?: ""
    } catch (e: Exception) {
        ""
    }

    private fun stopAll() {
        stopAdvertising()
        try {
            gatt?.close()
        } catch (e: Exception) {
        }
        try {
            server?.close()
        } catch (e: Exception) {
        }
        gatt = null
        server = null
        phone = null
        resetSession()
        started = false
    }

    private fun resetSession() {
        ops.clear()
        busy = false
        pending.clear()
        attrQueue.clear()
        attrInFlight = null
        dataBuf.reset()
    }

    // =========================================================
    // iPhone connects to us (we are the accessory)…
    // =========================================================

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            h.post {
                if (newState == BluetoothProfile.STATE_CONNECTED && gatt == null) {
                    connectBack(device)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED && device.address == phone?.address) {
                    onPhoneGone()
                }
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic
        ) {
            try {
                server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, "Dash".toByteArray())
            } catch (e: Exception) {
            }
        }
    }

    // …and we connect back to it as a client to read ANCS / AMS / Battery
    private fun connectBack(device: BluetoothDevice) {
        phone = device
        PhoneHub.setLink(PhoneHub.Link.PAIRING, "Connecting…")
        gatt = if (Build.VERSION.SDK_INT >= 23) {
            device.connectGatt(this, false, clientCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(this, false, clientCallback)
        }
    }

    private fun onPhoneGone() {
        try {
            gatt?.close()
        } catch (e: Exception) {
        }
        gatt = null
        phone = null
        resetSession()
        PhoneHub.phoneName = null
        PhoneHub.setLink(PhoneHub.Link.WAITING, adapterName())
        stopAdvertising()
        h.postDelayed({ startAdvertising(withName = true) }, 500)
    }

    private val clientCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            h.post {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    var name: String? = null
                    try {
                        name = g.device.name
                    } catch (e: Exception) {
                    }
                    PhoneHub.phoneName = name ?: "iPhone"
                    if (g.device.bondState != BluetoothDevice.BOND_BONDED) {
                        // Shows "Bluetooth Pairing Request" on the iPhone
                        PhoneHub.setLink(PhoneHub.Link.PAIRING, "Tap Pair on your iPhone")
                        try {
                            g.device.createBond()
                        } catch (e: Exception) {
                        }
                    }
                    enqueue { g.requestMtu(185) }
                    enqueue { g.discoverServices() }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    onPhoneGone()
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            h.post { done() }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            h.post {
                done()
                if (status == BluetoothGatt.GATT_SUCCESS) subscribe(g)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            h.post {
                done()
                if (status != BluetoothGatt.GATT_SUCCESS && g.device.bondState != BluetoothDevice.BOND_BONDED) {
                    // Encryption needed: pair first, then we re-run discovery (see bond receiver)
                    try {
                        g.device.createBond()
                    } catch (e: Exception) {
                    }
                }
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            h.post { done() }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            val v = c.value?.copyOf()
            h.post {
                done()
                if (status == BluetoothGatt.GATT_SUCCESS && v != null) onData(c.uuid, v)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val v = c.value?.copyOf() ?: return
            h.post { onData(c.uuid, v) }
        }
    }

    // =========================================================
    // Subscribe to the iPhone's services
    // =========================================================

    private fun subscribe(g: BluetoothGatt) {
        val ancs = g.getService(ANCS)
        val ams = g.getService(AMS)
        val batt = g.getService(BATTERY)
        if (ancs == null && ams == null) {
            PhoneHub.setLink(PhoneHub.Link.PAIRING, "Waiting for iPhone to allow notifications…")
            return
        }
        // Apple asks for Data Source before Notification Source
        ancs?.getCharacteristic(ANCS_DATA_SOURCE)?.let { subscribeTo(g, it) }
        ancs?.getCharacteristic(ANCS_NOTIFICATION_SOURCE)?.let { subscribeTo(g, it) }
        ams?.getCharacteristic(AMS_REMOTE_COMMAND)?.let { subscribeTo(g, it) }
        ams?.getCharacteristic(AMS_ENTITY_UPDATE)?.let { eu ->
            subscribeTo(g, eu)
            // Player: name, playback info, volume.  Track: artist, album, title.
            write(g, eu, byteArrayOf(0, 0, 1, 2))
            write(g, eu, byteArrayOf(2, 0, 1, 2))
        }
        batt?.getCharacteristic(BATTERY_LEVEL)?.let { lvl ->
            enqueue { g.readCharacteristic(lvl) }
            subscribeTo(g, lvl)
        }
        enqueue {
            PhoneHub.setLink(PhoneHub.Link.CONNECTED)
            false
        }
    }

    private fun subscribeTo(g: BluetoothGatt, c: BluetoothGattCharacteristic) = enqueue {
        try {
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(CCCD) ?: return@enqueue false
            d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            g.writeDescriptor(d)
        } catch (e: Exception) {
            false
        }
    }

    private fun write(g: BluetoothGatt, c: BluetoothGattCharacteristic, bytes: ByteArray) = enqueue {
        try {
            c.value = bytes
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            g.writeCharacteristic(c)
        } catch (e: Exception) {
            false
        }
    }

    /** Queue a GATT operation. The lambda returns true if it started something that will call back. */
    private fun enqueue(op: () -> Boolean) {
        ops.add(op)
        next()
    }

    private fun next() {
        if (busy) return
        while (ops.isNotEmpty()) {
            val op = ops.removeFirst()
            if (op()) {
                busy = true
                val seq = ++opSeq
                h.postDelayed({ if (busy && seq == opSeq) done() }, 5000) // safety timeout
                return
            }
        }
    }

    private fun done() {
        busy = false
        next()
    }

    // =========================================================
    // Incoming data
    // =========================================================

    private fun onData(uuid: UUID, v: ByteArray) {
        when (uuid) {
            ANCS_NOTIFICATION_SOURCE -> onNotificationSource(v)
            ANCS_DATA_SOURCE -> onDataSource(v)
            AMS_ENTITY_UPDATE -> onEntityUpdate(v)
            BATTERY_LEVEL -> if (v.isNotEmpty()) {
                PhoneHub.battery = v[0].toInt() and 0xFF
                PhoneHub.changed()
            }
        }
    }

    private fun le32(b: ByteArray, i: Int): Int =
        (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
            ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)

    private fun uidBytes(uid: Int) = byteArrayOf(
        uid.toByte(), (uid shr 8).toByte(), (uid shr 16).toByte(), (uid shr 24).toByte()
    )

    private fun onNotificationSource(v: ByteArray) {
        if (v.size < 8) return
        val event = v[0].toInt()
        val flags = v[1].toInt() and 0xFF
        val category = v[2].toInt() and 0xFF
        val uid = le32(v, 4)
        val preExisting = flags and 0x04 != 0
        when (event) {
            0 -> if (!preExisting || category == PhoneHub.CAT_INCOMING_CALL) {
                pending[uid] = category to flags
                attrQueue.add(uid)
                pumpAttributes()
            }
            2 -> PhoneHub.remove(uid)
        }
    }

    /** Ask the iPhone for app, title and message of one notification. */
    private fun pumpAttributes() {
        if (attrInFlight != null) return
        val g = gatt ?: return
        val cp = g.getService(ANCS)?.getCharacteristic(ANCS_CONTROL_POINT) ?: return
        val uid = attrQueue.pollFirst() ?: return
        attrInFlight = uid
        dataBuf.reset()
        val cmd = byteArrayOf(0) + uidBytes(uid) +
            byteArrayOf(0) +                              // App identifier
            byteArrayOf(1, 64, 0) +                       // Title, max 64 bytes
            byteArrayOf(3, 200.toByte(), 0)               // Message, max 200 bytes
        write(g, cp, cmd)
        h.postDelayed({
            if (attrInFlight == uid) {
                attrInFlight = null
                dataBuf.reset()
                pumpAttributes()
            }
        }, 4000)
    }

    private fun onDataSource(v: ByteArray) {
        dataBuf.write(v, 0, v.size)
        val b = dataBuf.toByteArray()
        if (b.size < 5) return
        if (b[0].toInt() != 0) {
            dataBuf.reset(); return
        }
        val uid = le32(b, 1)
        var i = 5
        val attrs = HashMap<Int, String>()
        repeat(3) {
            if (i + 3 > b.size) return // wait for the next fragment
            val id = b[i].toInt() and 0xFF
            val len = (b[i + 1].toInt() and 0xFF) or ((b[i + 2].toInt() and 0xFF) shl 8)
            if (i + 3 + len > b.size) return
            attrs[id] = String(b, i + 3, len, Charsets.UTF_8)
            i += 3 + len
        }
        dataBuf.reset()
        attrInFlight = null
        val (category, flags) = pending.remove(uid) ?: (0 to 0)
        val appId = attrs[0] ?: ""
        PhoneHub.add(
            PhoneNotification(
                uid = uid,
                appId = appId,
                appName = AppNames.name(appId),
                title = attrs[1] ?: "",
                message = attrs[3] ?: "",
                category = category,
                canPositive = flags and 0x08 != 0,
                canNegative = flags and 0x10 != 0,
                time = System.currentTimeMillis()
            )
        )
        pumpAttributes()
    }

    private fun onEntityUpdate(v: ByteArray) {
        if (v.size < 3) return
        val entity = v[0].toInt()
        val attr = v[1].toInt()
        val value = String(v, 3, v.size - 3, Charsets.UTF_8)
        when (entity) {
            0 -> when (attr) {
                0 -> PhoneHub.mediaApp = value
                1 -> PhoneHub.mediaPlaying = value.substringBefore(',').trim() == "1"
            }
            2 -> when (attr) {
                0 -> PhoneHub.mediaArtist = value
                1 -> PhoneHub.mediaAlbum = value
                2 -> PhoneHub.mediaTitle = value
            }
        }
        PhoneHub.changed()
    }

    // =========================================================
    // Actions from the screen
    // =========================================================

    override fun media(cmd: Int) {
        h.post {
            val g = gatt ?: return@post
            val rc = g.getService(AMS)?.getCharacteristic(AMS_REMOTE_COMMAND) ?: return@post
            write(g, rc, byteArrayOf(cmd.toByte()))
        }
    }

    override fun notificationAction(uid: Int, positive: Boolean) {
        h.post {
            val g = gatt ?: return@post
            val cp = g.getService(ANCS)?.getCharacteristic(ANCS_CONTROL_POINT) ?: return@post
            write(g, cp, byteArrayOf(2) + uidBytes(uid) + byteArrayOf(if (positive) 0 else 1))
        }
    }
}
