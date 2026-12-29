package org.nixbox;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.*;
import android.hardware.camera2.*;
import android.location.*;
import android.media.*;
import android.net.Uri;
import android.net.wifi.*;
import android.os.*;
import android.speech.tts.*;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * The Android API for Linux programs, as Termux:API offers it: the termux-* commands in /usr/bin (termux-location, termux-sensor,
 * termux-tts-speak, termux-vibrate, termux-torch, termux-wifi-*, termux-volume, termux-toast, termux-dialog, termux-fingerprint, ...)
 * call these through the bridge and print JSON like Termux's. Only calls Android 11 (API 30) has, or guarded ones.
 * Permissions (location) are asked while NixBox is on screen; dialogs and the fingerprint need NixBox on screen.
 */
final class Api {
    private Api() { }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** The answer, or null when cmd is not an API call. */
    static String call(Context c, String root, String cmd, List<String> a) throws Exception {
        switch (cmd) {
        case "location": return location(c, arg(a, 0, "gps"), arg(a, 1, "once"));
        case "sensor-list": { JSONArray l = new JSONArray(); for (Sensor s : c.getSystemService(SensorManager.class).getSensorList(Sensor.TYPE_ALL)) l.put(s.getName()); return new JSONObject().put("sensors", l).toString(2); }
        case "sensor": return sensor(c, arg(a, 0, ""), num(arg(a, 1, "1"), 1), num(arg(a, 2, "1000"), 1000));
        case "tts": return tts(c, arg(a, 0, ""), arg(a, 1, ""), dbl(arg(a, 2, "1"), 1), dbl(arg(a, 3, "1"), 1), arg(a, 4, ""), arg(a, 5, "NOTIFICATION"));
        case "tts-engines": return engines(c);
        case "vibrate": { int ms = Math.max(1, Math.min(10000, num(arg(a, 0, "1000"), 1000))); boolean force = "1".equals(arg(a, 1, "0"));
            Vibrator v = c.getSystemService(Vibrator.class); if (v == null || !v.hasVibrator()) throw new IOException("this phone cannot vibrate");
            AudioManager am = c.getSystemService(AudioManager.class); if (!force && am.getRingerMode() == AudioManager.RINGER_MODE_SILENT) return "";
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)); return ""; }
        case "torch": { boolean on = "on".equals(arg(a, 0, "on")); CameraManager cm = c.getSystemService(CameraManager.class);
            for (String id : cm.getCameraIdList()) { Boolean f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE); if (f != null && f) { cm.setTorchMode(id, on); return ""; } }
            throw new IOException("this phone has no flash"); }
        case "camera-info": { CameraManager cm = c.getSystemService(CameraManager.class); JSONArray l = new JSONArray();
            for (String id : cm.getCameraIdList()) { CameraCharacteristics ch = cm.getCameraCharacteristics(id); Integer face = ch.get(CameraCharacteristics.LENS_FACING); Boolean f = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                android.util.Size[] sz = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) != null ? ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP).getOutputSizes(android.graphics.ImageFormat.JPEG) : null;
                JSONObject o = new JSONObject().put("id", id).put("facing", face == null ? "unknown" : face == CameraCharacteristics.LENS_FACING_FRONT ? "front" : face == CameraCharacteristics.LENS_FACING_BACK ? "back" : "external").put("flash", f != null && f);
                if (sz != null && sz.length > 0) { android.util.Size m = sz[0]; for (android.util.Size s : sz) if ((long) s.getWidth() * s.getHeight() > (long) m.getWidth() * m.getHeight()) m = s; o.put("jpeg_largest", m.getWidth() + "x" + m.getHeight()); }
                l.put(o); } return l.toString(2); }
        case "wifi-info": return wifiInfo(c);
        case "wifi-scan": return wifiScan(c);
        case "wifi-enable": {     // Android 10+ no longer lets apps switch Wi-Fi: open Android's own Wi-Fi panel instead
            if (!Main.visible) throw new IOException("Android lets only you switch Wi-Fi: open NixBox and run it again; it shows Android's Wi-Fi panel");
            onMain(() -> { c.startActivity(new Intent(android.provider.Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return ""; }); return "Android's Wi-Fi panel is open"; }
        case "volume": return volume(c, a);
        case "brightness": { int v = num(arg(a, 0, ""), -1); if (!android.provider.Settings.System.canWrite(c)) {
                if (Main.visible) onMain(() -> { c.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return ""; });
                throw new IOException("allow \"Modify system settings\" for NixBox CLI (Android shows it while NixBox is on screen), then run it again"); }
            ContentResolver r = c.getContentResolver();
            if ("auto".equals(arg(a, 0, ""))) { android.provider.Settings.System.putInt(r, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC); return ""; }
            if (v < 0 || v > 255) throw new IOException("usage: termux-brightness 0..255|auto");
            android.provider.Settings.System.putInt(r, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            android.provider.Settings.System.putInt(r, android.provider.Settings.System.SCREEN_BRIGHTNESS, v); return ""; }
        case "toast": { String t = arg(a, 0, ""); boolean shrt = "1".equals(arg(a, 1, "0")); onMain(() -> { Toast.makeText(c, t, shrt ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show(); return ""; }); return ""; }
        case "dialog": return dialog(arg(a, 0, "text"), arg(a, 1, "NixBox"), arg(a, 2, ""), arg(a, 3, ""));
        case "fingerprint": return fingerprint(arg(a, 0, "NixBox"), arg(a, 1, "Confirm it is you"));
        case "telephony": { TelephonyManager t = c.getSystemService(TelephonyManager.class); JSONObject o = new JSONObject();
            o.put("network_operator_name", t.getNetworkOperatorName()).put("network_country_iso", t.getNetworkCountryIso()).put("sim_operator_name", t.getSimOperatorName())
             .put("sim_country_iso", t.getSimCountryIso()).put("sim_state", simState(t.getSimState())).put("phone_type", t.getPhoneType() == TelephonyManager.PHONE_TYPE_GSM ? "gsm" : t.getPhoneType() == TelephonyManager.PHONE_TYPE_CDMA ? "cdma" : "none")
             .put("network_roaming", t.isNetworkRoaming()).put("data_enabled", t.isDataEnabled());
            return o.toString(2); }
        case "audio-info": { AudioManager m = c.getSystemService(AudioManager.class); JSONObject o = new JSONObject();
            o.put("sample_rate", m.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)).put("frames_per_buffer", m.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER))
             .put("music_active", m.isMusicActive()).put("wired_headset", m.isWiredHeadsetOn()).put("bluetooth_a2dp", m.isBluetoothA2dpOn()).put("speakerphone", m.isSpeakerphoneOn())
             .put("ringer_mode", m.getRingerMode() == AudioManager.RINGER_MODE_NORMAL ? "normal" : m.getRingerMode() == AudioManager.RINGER_MODE_VIBRATE ? "vibrate" : "silent");
            return o.toString(2); }
        case "download": { String url = arg(a, 0, ""); if (!url.matches("(?i)^https?://.+")) throw new IOException("usage: termux-download [-t title] [-d description] URL (http or https)");
            DownloadManager dm = c.getSystemService(DownloadManager.class); String name = Uri.parse(url).getLastPathSegment();
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url)).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name == null || name.isEmpty() ? "download" : name);
            if (!arg(a, 1, "").isEmpty()) r.setTitle(arg(a, 1, "")); if (!arg(a, 2, "").isEmpty()) r.setDescription(arg(a, 2, ""));
            return "download " + dm.enqueue(r) + ": to Download/" + (name == null ? "download" : name); }
        case "media-scan": { List<String> paths = new ArrayList<>(); for (String p : a) { if (p.isEmpty()) continue; File f = Shared.guest(root, p); paths.add(f.getAbsolutePath()); }
            if (paths.isEmpty()) throw new IOException("usage: termux-media-scan FILE..."); MediaScannerConnection.scanFile(c, paths.toArray(new String[0]), null, null); return "scanning " + paths.size() + " file(s)"; }
        case "wallpaper": { File f = Shared.guest(root, arg(a, 0, "")); if (!f.isFile()) throw new FileNotFoundException(arg(a, 0, "") + ": no such file");
            WallpaperManager w = WallpaperManager.getInstance(c); try (InputStream in = new FileInputStream(f)) { w.setStream(in, null, true, "1".equals(arg(a, 1, "0")) ? WallpaperManager.FLAG_LOCK : WallpaperManager.FLAG_SYSTEM); } return ""; }
        case "notify-remove": { c.getSystemService(NotificationManager.class).cancel("linux", num(arg(a, 0, "0"), 0)); return ""; }
        case "wake": { boolean on = "lock".equals(arg(a, 0, "lock")); c.startService(new Intent(c, Box.class).setAction(on ? "lock" : "unlock")); return ""; }
        case "widget-refresh": onMain(() -> { Widget.refresh(c); return ""; }); return "";
        }
        return null;
    }

    // ---- helpers ----
    static String arg(List<String> a, int i, String d) { return i < a.size() && !a.get(i).isEmpty() ? a.get(i) : d; }
    static int num(String s, int d) { try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return d; } }
    static double dbl(String s, double d) { try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return d; } }
    static <T> T onMain(Callable<T> f) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) return f.call();
        FutureTask<T> t = new FutureTask<>(f); MAIN.post(t);
        try { return t.get(20, TimeUnit.SECONDS); } catch (ExecutionException e) { throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e; }
    }
    private static void need(Context c, String why, String... perms) throws IOException {
        for (String p : perms) if (c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) return;
        if (Main.ask(perms)) return;
        throw new IOException(Main.visible ? why + " was not allowed" : "NixBox may not use " + why + " yet: open NixBox and run it again (Android asks you there), or Settings > Allow location");
    }

    private static String location(Context c, String provider, String mode) throws Exception {
        need(c, "the location", Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
        LocationManager lm = c.getSystemService(LocationManager.class);
        String p = provider.equals("network") ? LocationManager.NETWORK_PROVIDER : provider.equals("passive") ? LocationManager.PASSIVE_PROVIDER : LocationManager.GPS_PROVIDER;
        if (!lm.isProviderEnabled(p) && !p.equals(LocationManager.PASSIVE_PROVIDER)) throw new IOException("the " + provider + " location is off on this phone (Settings > Location)");
        Location l;
        if (mode.equals("last")) l = lm.getLastKnownLocation(p);
        else {     // Android 11's getCurrentLocation (API 30): one fresh fix, at most 60 s
            CompletableFuture<Location> f = new CompletableFuture<>(); CancellationSignal cancel = new CancellationSignal();
            onMain(() -> { lm.getCurrentLocation(p, cancel, c.getMainExecutor(), f::complete); return null; });
            try { l = f.get(60, TimeUnit.SECONDS); } catch (TimeoutException e) { cancel.cancel(); throw new IOException("no fix in 60 s (under a roof GPS may not see satellites; try -p network)"); }
        }
        if (l == null) throw new IOException("no location known");
        JSONObject o = new JSONObject().put("latitude", l.getLatitude()).put("longitude", l.getLongitude()).put("altitude", l.getAltitude()).put("accuracy", l.getAccuracy())
            .put("vertical_accuracy", l.hasVerticalAccuracy() ? l.getVerticalAccuracyMeters() : 0.0).put("bearing", l.getBearing()).put("speed", l.getSpeed())
            .put("elapsedMs", (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1_000_000).put("provider", l.getProvider());
        return o.toString(2);
    }

    private static String sensor(Context c, String names, int count, int delayMs) throws Exception {
        SensorManager sm = c.getSystemService(SensorManager.class); List<Sensor> want = new ArrayList<>();
        for (Sensor s : sm.getSensorList(Sensor.TYPE_ALL)) for (String n : names.split(",")) if (!n.trim().isEmpty() && s.getName().toLowerCase(Locale.ROOT).contains(n.trim().toLowerCase(Locale.ROOT)) && !want.contains(s)) want.add(s);
        if (want.isEmpty()) throw new IOException("no sensor named " + names + " (termux-sensor -l lists them)");
        count = Math.max(1, Math.min(100, count)); delayMs = Math.max(10, Math.min(60000, delayMs));
        JSONArray rounds = new JSONArray(); Map<Sensor, float[]> last = new ConcurrentHashMap<>();
        SensorEventListener l = new SensorEventListener() { public void onSensorChanged(SensorEvent e) { last.put(e.sensor, e.values.clone()); } public void onAccuracyChanged(Sensor s, int a) { } };
        HandlerThread t = new HandlerThread("sensor"); t.start(); Handler h = new Handler(t.getLooper());
        try {
            for (Sensor s : want) sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL, h);
            for (int i = 0; i < count; i++) {
                long end = SystemClock.uptimeMillis() + (i == 0 ? 3000 : delayMs);
                while (SystemClock.uptimeMillis() < end && (i > 0 || last.size() < want.size())) SystemClock.sleep(20);
                if (i > 0) while (SystemClock.uptimeMillis() < end) SystemClock.sleep(20);
                JSONObject o = new JSONObject();
                for (Sensor s : want) { float[] v = last.get(s); JSONArray va = new JSONArray(); if (v != null) for (float x : v) va.put((double) x); o.put(s.getName(), new JSONObject().put("values", va)); }
                rounds.put(o);
            }
        } finally { sm.unregisterListener(l); t.quitSafely(); }
        return (count == 1 ? rounds.get(0) : rounds).toString();
    }

    private static String tts(Context c, String text, String lang, double pitch, double rate, String engine, String stream) throws Exception {
        if (text.isEmpty()) throw new IOException("usage: termux-tts-speak [-l LANG] [-p PITCH] [-r RATE] [-e ENGINE] TEXT (or text on stdin)");
        CountDownLatch ready = new CountDownLatch(1), done = new CountDownLatch(1); int[] status = { TextToSpeech.ERROR }; TextToSpeech[] t = new TextToSpeech[1];
        onMain(() -> { t[0] = engine.isEmpty() ? new TextToSpeech(c, s -> { status[0] = s; ready.countDown(); }) : new TextToSpeech(c, s -> { status[0] = s; ready.countDown(); }, engine); return null; });
        try {
            if (!ready.await(15, TimeUnit.SECONDS) || status[0] != TextToSpeech.SUCCESS) throw new IOException("no text-to-speech engine answered (install or enable one in Android's settings)");
            TextToSpeech s = t[0];
            if (!lang.isEmpty()) { int r = s.setLanguage(Locale.forLanguageTag(lang.replace('_', '-'))); if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) throw new IOException("the engine has no voice for " + lang); }
            s.setPitch((float) pitch); s.setSpeechRate((float) rate);
            s.setOnUtteranceProgressListener(new UtteranceProgressListener() { public void onStart(String id) { } public void onDone(String id) { done.countDown(); } public void onError(String id) { done.countDown(); } });
            Bundle p = new Bundle(); p.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, stream.equalsIgnoreCase("MUSIC") ? AudioManager.STREAM_MUSIC : stream.equalsIgnoreCase("ALARM") ? AudioManager.STREAM_ALARM : AudioManager.STREAM_NOTIFICATION);
            int max = TextToSpeech.getMaxSpeechInputLength(), parts = 0;
            for (int i = 0; i < text.length(); i += max) s.speak(text.substring(i, Math.min(text.length(), i + max)), TextToSpeech.QUEUE_ADD, p, "nixbox" + (parts++));
            // wait for the last part: about the time the text takes, at most 5 minutes
            long end = SystemClock.uptimeMillis() + 300_000; for (int i = 0; i < parts && SystemClock.uptimeMillis() < end; i++) { done.await(Math.max(1, end - SystemClock.uptimeMillis()), TimeUnit.MILLISECONDS); }
            while (s.isSpeaking() && SystemClock.uptimeMillis() < end) SystemClock.sleep(100);
        } finally { TextToSpeech s = t[0]; if (s != null) MAIN.post(s::shutdown); }
        return "";
    }
    private static String engines(Context c) throws Exception {
        CountDownLatch ready = new CountDownLatch(1); TextToSpeech[] t = new TextToSpeech[1];
        onMain(() -> { t[0] = new TextToSpeech(c, s -> ready.countDown()); return null; });
        try { ready.await(15, TimeUnit.SECONDS); JSONArray l = new JSONArray(); String def = t[0].getDefaultEngine();
            for (TextToSpeech.EngineInfo e : t[0].getEngines()) l.put(new JSONObject().put("name", e.name).put("label", e.label).put("default", e.name.equals(def)));
            return l.toString(2); }
        finally { MAIN.post(t[0]::shutdown); }
    }

    @SuppressWarnings("deprecation") private static String wifiInfo(Context c) throws Exception {
        WifiManager w = c.getApplicationContext().getSystemService(WifiManager.class); WifiInfo i = w.getConnectionInfo();     // deprecated in Android 12, the call Android 11 has
        boolean loc = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        int ip = i.getIpAddress(); JSONObject o = new JSONObject();
        o.put("enabled", w.isWifiEnabled()).put("ssid", loc ? i.getSSID().replace("\"", "") : "(allow location to see it)").put("bssid", loc ? i.getBSSID() : "")
         .put("ip", String.format(Locale.ROOT, "%d.%d.%d.%d", ip & 255, ip >> 8 & 255, ip >> 16 & 255, ip >> 24 & 255)).put("link_speed_mbps", i.getLinkSpeed())
         .put("frequency_mhz", i.getFrequency()).put("rssi", i.getRssi()).put("supplicant_state", String.valueOf(i.getSupplicantState()));
        return o.toString(2);
    }
    private static String wifiScan(Context c) throws Exception {
        need(c, "the location (Android requires it for Wi-Fi scans)", Manifest.permission.ACCESS_FINE_LOCATION);
        WifiManager w = c.getApplicationContext().getSystemService(WifiManager.class); JSONArray l = new JSONArray();
        for (ScanResult r : w.getScanResults()) l.put(new JSONObject().put("bssid", r.BSSID).put("ssid", r.SSID).put("frequency_mhz", r.frequency).put("rssi", r.level)
            .put("channel_bandwidth_mhz", r.channelWidth == ScanResult.CHANNEL_WIDTH_20MHZ ? "20" : r.channelWidth == ScanResult.CHANNEL_WIDTH_40MHZ ? "40" : r.channelWidth == ScanResult.CHANNEL_WIDTH_80MHZ ? "80" : "160"));
        return l.toString(2);
    }
    private static final String[] STREAMS = { "call", "system", "ring", "music", "alarm", "notification" };
    private static final int[] STREAM_IDS = { AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_RING, AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM, AudioManager.STREAM_NOTIFICATION };
    private static String volume(Context c, List<String> a) throws Exception {
        AudioManager m = c.getSystemService(AudioManager.class);
        if (a.size() >= 2 && !a.get(0).isEmpty()) {
            int i = Arrays.asList(STREAMS).indexOf(a.get(0)); if (i < 0) throw new IOException("stream is one of " + String.join(", ", STREAMS));
            int v = num(a.get(1), -1), max = m.getStreamMaxVolume(STREAM_IDS[i]); if (v < 0 || v > max) throw new IOException(a.get(0) + " takes 0.." + max);
            m.setStreamVolume(STREAM_IDS[i], v, 0); return "";
        }
        JSONArray l = new JSONArray(); for (int i = 0; i < STREAMS.length; i++) l.put(new JSONObject().put("stream", STREAMS[i]).put("volume", m.getStreamVolume(STREAM_IDS[i])).put("max_volume", m.getStreamMaxVolume(STREAM_IDS[i])));
        return l.toString(2);
    }
    private static String simState(int s) {
        switch (s) { case TelephonyManager.SIM_STATE_ABSENT: return "absent"; case TelephonyManager.SIM_STATE_READY: return "ready"; case TelephonyManager.SIM_STATE_PIN_REQUIRED: return "pin_required";
            case TelephonyManager.SIM_STATE_PUK_REQUIRED: return "puk_required"; case TelephonyManager.SIM_STATE_NETWORK_LOCKED: return "network_locked"; default: return "unknown"; }
    }

    /** termux-dialog: text (one line), confirm, or a password; the answer as Termux gives it: {"code":-1,"text":"..."}; -2 is Cancel. */
    private static String dialog(String type, String title, String hint, String values) throws Exception {
        Main m = Main.shown; if (m == null) throw new IOException("a dialog needs NixBox on screen: open it and run this again");
        CompletableFuture<JSONObject> f = new CompletableFuture<>();
        onMain(() -> {
            AlertDialog.Builder b = new AlertDialog.Builder(m).setTitle(title);
            if (type.equals("confirm")) b.setMessage(hint.isEmpty() ? "Go on?" : hint).setPositiveButton("Yes", (d, w) -> f.complete(answer(-1, "yes"))).setNegativeButton("No", (d, w) -> f.complete(answer(-1, "no")));
            else if (type.equals("radio") || type.equals("sheet")) { String[] items = values.split(","); b.setItems(items, (d, w) -> f.complete(answer(-1, items[w].trim()))); }
            else { EditText in = new EditText(m); in.setHint(hint); in.setSingleLine(!type.equals("multiline"));
                if (type.equals("password")) in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                if (type.equals("number")) in.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
                b.setView(in).setPositiveButton("OK", (d, w) -> f.complete(answer(-1, in.getText().toString()))); }
            b.setOnCancelListener(d -> f.complete(answer(-2, ""))); if (!type.equals("confirm")) b.setNegativeButton("Cancel", (d, w) -> f.complete(answer(-2, "")));
            b.show(); return null; });
        try { return f.get(10, TimeUnit.MINUTES).toString(); } catch (TimeoutException e) { return answer(-2, "").toString(); }
    }
    private static JSONObject answer(int code, String text) { try { return new JSONObject().put("code", code).put("text", text); } catch (JSONException e) { throw new RuntimeException(e); } }

    /** termux-fingerprint: Android's biometric prompt (API 28+); {"auth_result":"AUTH_RESULT_SUCCESS"} as Termux prints. */
    private static String fingerprint(String title, String text) throws Exception {
        Main m = Main.shown; if (m == null) throw new IOException("the fingerprint prompt needs NixBox on screen: open it and run this again");
        CompletableFuture<String> f = new CompletableFuture<>(); CancellationSignal cancel = new CancellationSignal();
        onMain(() -> {
            android.hardware.biometrics.BiometricPrompt p = new android.hardware.biometrics.BiometricPrompt.Builder(m).setTitle(title).setDescription(text)
                .setNegativeButton("Cancel", m.getMainExecutor(), (d, w) -> f.complete("AUTH_RESULT_FAILURE")).build();
            p.authenticate(cancel, m.getMainExecutor(), new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) { f.complete("AUTH_RESULT_SUCCESS"); }
                @Override public void onAuthenticationError(int code, CharSequence s) { f.complete("AUTH_RESULT_FAILURE"); }
            }); return null; });
        String r; try { r = f.get(2, TimeUnit.MINUTES); } catch (TimeoutException e) { cancel.cancel(); r = "AUTH_RESULT_FAILURE"; }
        return new JSONObject().put("auth_result", r).toString(2);
    }
}
