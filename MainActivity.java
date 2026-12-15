package com.ecumonitor.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.Manifest;
import android.app.AlertDialog;
import android.provider.Settings;
import android.content.pm.PackageManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.Collections;
import android.view.View;
import android.view.WindowManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import org.json.JSONObject;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    WebView w;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (android.os.Build.VERSION.SDK_INT >= 28)
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        w = new WebView(this);
        w.setBackgroundColor(0xFF07080B);
        setContentView(w);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        w.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String u) { if (lk != null) push(lk); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return open(r.getUrl());
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onCreateWindow(WebView v, boolean d, boolean u, Message m) {
                WebView t = new WebView(MainActivity.this);
                t.setWebViewClient(new WebViewClient() {
                    @Override public boolean shouldOverrideUrlLoading(WebView x, WebResourceRequest r) {
                        open(r.getUrl());
                        return true;
                    }
                });
                ((WebView.WebViewTransport) m.obj).setWebView(t);
                m.sendToTarget();
                return true;
            }
        });
        ble = new BleLink(this, new BleLink.Sink() {
            public void state(String st, String m) { js("ECU.ble(" + JSONObject.quote(st) + "," + JSONObject.quote(m) + ")"); }
            public void line(String j) { js("ECU.rx(" + JSONObject.quote(j) + ")"); }
        });
        w.addJavascriptInterface(new Bridge(), "Native");
        w.loadUrl("file:///android_asset/index.html");
    }

    // ---- real GPS from the phone, pushed into the page ----
    LocationManager lm; boolean gpsOn = false, permBusy = false; Location lk; AlertDialog dlg;
    void js(final String s) { if (w != null) w.post(new Runnable() { public void run() { w.evaluateJavascript(s, null); } }); }
    void push(Location l) {
        long age = Math.max(0, System.currentTimeMillis() - l.getTime());
        js("ECU.gps({lat:" + l.getLatitude() + ",lon:" + l.getLongitude() + ",spd:" + (l.hasSpeed() ? l.getSpeed() * 3.6 : 0)
            + ",hdg:" + (l.hasBearing() ? l.getBearing() : -1) + ",alt:" + (l.hasAltitude() ? l.getAltitude() : 0)
            + ",acc:" + (l.hasAccuracy() ? l.getAccuracy() : 999) + ",age:" + age + "})");
    }
    final LocationListener locL = new LocationListener() {
        public void onLocationChanged(Location l) { lk = l; push(l); }
        public void onProviderEnabled(String p) { startGps(); }
        public void onProviderDisabled(String p) { gate("กรุณาเปิดตำแหน่ง (GPS) ในการตั้งค่าเครื่อง", new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); }
        public void onStatusChanged(String p, int s, Bundle b) {}
    };
    final GnssStatus.Callback gnss = new GnssStatus.Callback() {
        @Override public void onSatelliteStatusChanged(GnssStatus s) {
            int used = 0; ArrayList<Integer> cn = new ArrayList<Integer>();
            for (int i = 0; i < s.getSatelliteCount(); i++) if (s.usedInFix(i)) { used++; cn.add((int) s.getCn0DbHz(i)); }
            Collections.sort(cn, Collections.reverseOrder());
            StringBuilder b = new StringBuilder("[");
            for (int i = 0; i < cn.size() && i < 12; i++) b.append(i > 0 ? "," : "").append(cn.get(i));
            js("ECU.sat(" + used + "," + b + "])");
        }
    };
    // the app cannot run without location: this dialog cannot be dismissed, and is checked again on every return to the app
    void gate(String msg, final Intent it) {
        if (dlg != null && dlg.isShowing()) return;
        dlg = new AlertDialog.Builder(this).setTitle("ต้องเปิดตำแหน่ง").setMessage(msg).setCancelable(false)
            .setPositiveButton("ไปที่การตั้งค่า", new android.content.DialogInterface.OnClickListener() {
                public void onClick(android.content.DialogInterface d, int i) { try { startActivity(it); } catch (Exception e) { } }
            }).create();
        dlg.show();
    }
    void startGps() {
        if (permBusy) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            if (!permAsked) { permAsked = true; permBusy = true;
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1); return; }
            gate("ต้องอนุญาตตำแหน่งแบบแม่นยำ เพื่อวัดความเร็วและแสดงแผนที่ ไปที่ สิทธิ์ > ตำแหน่ง แล้วเลือก อนุญาต",
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            return;
        }
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            gate("กรุณาเปิดตำแหน่ง (GPS) ในการตั้งค่าเครื่อง แล้วกลับมาที่แอป", new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            return;
        }
        if (dlg != null && dlg.isShowing()) dlg.dismiss();
        if (gpsOn) return;
        try {
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (lk == null || l.getTime() > lk.getTime())) lk = l;
            }
            if (lk != null) push(lk);
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, locL);
            lm.registerGnssStatusCallback(gnss, new Handler(Looper.getMainLooper()));
            gpsOn = true;
        } catch (Exception e) { }
    }
    boolean permAsked = false;
    @Override protected void onResume() { super.onResume(); startGps(); }
    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) {
        if (c == 2) {
            blePermBusy = false;
            boolean ok = r.length > 0;
            for (int x : r) if (x != PackageManager.PERMISSION_GRANTED) ok = false;
            if (ok) ble.start(bleName);
            else js("ECU.ble('denied','ต้องอนุญาต Bluetooth/อุปกรณ์ใกล้เคียง ในการตั้งค่าแอป')");
            return;
        }
        permBusy = false; startGps();
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        if (lm != null) { try { lm.removeUpdates(locL); lm.unregisterGnssStatusCallback(gnss); } catch (Exception e) { } }
        gpsOn = false;
        if (ble != null) ble.stop();
        wifi(false);
    }


    // ---- BLE + Wi-Fi bridge exposed to the page as window.Native ----
    BleLink ble; String bleName = "ECU"; boolean blePermBusy = false;
    ConnectivityManager.NetworkCallback wcb;

    class Bridge {
        @JavascriptInterface public boolean isNative() { return true; }
        @JavascriptInterface public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
        }
        @JavascriptInterface public void bleConnect(final String name) {
            runOnUiThread(new Runnable() { public void run() { bleStart(name); } });
        }
        @JavascriptInterface public void bleStop() {
            runOnUiThread(new Runnable() { public void run() { ble.stop(); } });
        }
        @JavascriptInterface public void bindWifi(final boolean on) {
            runOnUiThread(new Runnable() { public void run() { wifi(on); } });
        }
    }

    void bleStart(String name) {
        bleName = name;
        String[] need = Build.VERSION.SDK_INT >= 31
            ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
            : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        ArrayList<String> miss = new ArrayList<String>();
        for (String x : need) if (checkSelfPermission(x) != PackageManager.PERMISSION_GRANTED) miss.add(x);
        if (!miss.isEmpty()) {
            if (blePermBusy) return;
            blePermBusy = true;
            requestPermissions(miss.toArray(new String[0]), 2);
            return;
        }
        ble.start(name);
    }

    // The ESP32 Wi-Fi has no internet, so Android would send traffic over mobile data.
    // Binding the process to the Wi-Fi network makes ws://192.168.4.1 reachable.
    void wifi(boolean on) {
        try {
            final ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (!on) {
                if (wcb != null) { try { cm.unregisterNetworkCallback(wcb); } catch (Exception e) { } wcb = null; }
                cm.bindProcessToNetwork(null);
                return;
            }
            if (wcb != null) return;
            NetworkRequest rq = new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
            wcb = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { cm.bindProcessToNetwork(n); }
                @Override public void onLost(Network n) { cm.bindProcessToNetwork(null); }
            };
            cm.requestNetwork(rq, wcb);
        } catch (Exception e) { }
    }

    // Links to Google Maps (and any web link) open in the phone's own app
    boolean open(Uri u) {
        if ("file".equals(u.getScheme())) return false;
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { }
        return true;
    }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) w.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    // Back closes the admin screens first; otherwise the app goes to background
    @Override public void onBackPressed() {
        w.evaluateJavascript("window.ECUback?ECUback():false", new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) { if (!"true".equals(v)) moveTaskToBack(true); }
        });
    }
}
