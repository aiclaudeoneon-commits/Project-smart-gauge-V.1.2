package com.ecumonitor.app;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * BLE link to the ESP32 gauge using the Nordic UART Service (NUS).
 * ESP32 -> phone : notify on TX characteristic, JSON objects such as {"rpm":3200,"tps":12,...}
 * Objects may be split across several notifications; they are re-assembled by brace depth,
 * so a trailing newline is optional.
 */
@SuppressLint("MissingPermission")
class BleLink {
    interface Sink { void state(String st, String msg); void line(String json); }

    static final UUID SVC  = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID TX   = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context ctx;
    private final Sink sink;
    private final Handler h = new Handler(Looper.getMainLooper());
    private BluetoothAdapter ad;
    private BluetoothLeScanner sc;
    private BluetoothGatt gatt;
    private String prefix = "ecu";
    private boolean active = false, scanning = false, connecting = false;
    private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
    private int depth = 0;

    BleLink(Context c, Sink s) { ctx = c; sink = s; }

    private final Runnable scanTimeout = new Runnable() {
        public void run() {
            if (!scanning) return;
            stopScan();
            if (active && !connecting) sink.state("notfound", "ไม่พบอุปกรณ์ BLE");
        }
    };

    void start(String namePrefix) {
        cleanup();
        active = true;
        prefix = (namePrefix == null || namePrefix.trim().isEmpty()) ? "ecu" : namePrefix.trim().toLowerCase();
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        ad = bm == null ? null : bm.getAdapter();
        if (ad == null) { active = false; sink.state("off", "เครื่องนี้ไม่รองรับ Bluetooth"); return; }
        if (!ad.isEnabled()) { active = false; sink.state("off", "กรุณาเปิด Bluetooth"); return; }
        sc = ad.getBluetoothLeScanner();
        if (sc == null) { active = false; sink.state("off", "กรุณาเปิด Bluetooth"); return; }
        try {
            sink.state("scan", "SCAN…");
            ScanSettings st = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
            sc.startScan(null, st, scanCb);
            scanning = true;
            h.postDelayed(scanTimeout, 8000);
        } catch (Exception e) { active = false; sink.state("off", "สแกน Bluetooth ไม่ได้"); }
    }

    void stop() { active = false; cleanup(); }

    private void cleanup() {
        h.removeCallbacks(scanTimeout);
        stopScan();
        connecting = false;
        synchronized (buf) { buf.reset(); depth = 0; }
        if (gatt != null) { try { gatt.disconnect(); } catch (Exception e) { } try { gatt.close(); } catch (Exception e) { } gatt = null; }
    }

    private void stopScan() {
        if (scanning && sc != null) { try { sc.stopScan(scanCb); } catch (Exception e) { } }
        scanning = false;
    }

    private boolean matches(ScanResult r) {
        ScanRecord rec = r.getScanRecord();
        if (rec != null) {
            List<ParcelUuid> u = rec.getServiceUuids();
            if (u != null && u.contains(new ParcelUuid(SVC))) return true;
            String n = rec.getDeviceName();
            if (n != null && n.toLowerCase().contains(prefix)) return true;
        }
        String n2 = r.getDevice().getName();
        return n2 != null && n2.toLowerCase().contains(prefix);
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) {
            if (!active || connecting || !matches(r)) return;
            connecting = true;
            h.removeCallbacks(scanTimeout);
            stopScan();
            final BluetoothDevice d = r.getDevice();
            h.post(new Runnable() { public void run() {
                if (!active) return;
                sink.state("connecting", "CONNECTING…");
                gatt = d.connectGatt(ctx, false, gcb, BluetoothDevice.TRANSPORT_LE);
            } });
        }
        @Override public void onScanFailed(int code) {
            scanning = false;
            if (active) sink.state("notfound", "สแกน BLE ไม่สำเร็จ (" + code + ")");
        }
    };

    private final BluetoothGattCallback gcb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (!g.requestMtu(247)) g.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                try { g.close(); } catch (Exception e) { }
                if (gatt == g) gatt = null;
                connecting = false;
                if (active) sink.state("lost", "BLE หลุด");
            }
        }
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) { g.discoverServices(); }
        @SuppressWarnings("deprecation")
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService s = g.getService(SVC);
            BluetoothGattCharacteristic c = s == null ? null : s.getCharacteristic(TX);
            if (c == null) { sink.state("badsvc", "อุปกรณ์นี้ไม่มี service ข้อมูล (NUS)"); active = false; g.disconnect(); return; }
            g.setCharacteristicNotification(c, true);
            BluetoothGattDescriptor d = c.getDescriptor(CCCD);
            if (d == null) { sink.state("badsvc", "ไม่พบ descriptor แจ้งเตือน"); active = false; g.disconnect(); return; }
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            g.writeDescriptor(d);
        }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            sink.state("connected", "CONNECTED");
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) { rx(value); }
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) { rx(c.getValue()); }
    };

    private void rx(byte[] v) {
        if (v == null) return;
        String out = null;
        synchronized (buf) {
            for (byte b : v) {
                if (b == '{') { if (depth == 0) buf.reset(); depth++; buf.write(b); }
                else if (depth > 0) {
                    buf.write(b);
                    if (b == '}') {
                        depth--;
                        if (depth == 0) { out = new String(buf.toByteArray(), StandardCharsets.UTF_8); buf.reset(); if (out != null) sink.line(out); }
                    }
                    if (buf.size() > 4096) { buf.reset(); depth = 0; }
                }
            }
        }
    }
}
