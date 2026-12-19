package com.tiklink.client;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;

import com.tiklink.core.FirebaseRest;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Keeps the Client command queue alive while TikTok is the foreground app.
 * Uses the existing authenticated Realtime Database REST API; no new Firebase
 * project or server credential is required.
 */
public class CommandPollingService extends Service {
    private static final String CHANNEL_ID = "tiklink_background";
    private static final int NOTIFICATION_ID = 7201;
    private static final long POLL_INTERVAL_MS = 5000L;
    private static final long HEARTBEAT_INTERVAL_MS = 15000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private volatile boolean pollInFlight;
    private volatile boolean stopping;
    private boolean pollStarted;
    private FirebaseRest firebase;
    private String uid;
    private String deviceName;
    private long lastHeartbeat;
    private long nextOpenAttemptAt;
    private Runnable pollRunnable;
    private BroadcastReceiver clickCompletedReceiver;
    private boolean receiverRegistered;

    @Override public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startAsForeground();
        try {
            firebase = new FirebaseRest(this);
            android.content.SharedPreferences prefs = getSharedPreferences("tiklink_client", MODE_PRIVATE);
            uid = prefs.getString("uid", null);
            deviceName = prefs.getString("deviceName", "Client");
            String idToken = prefs.getString("idToken", null);
            String refreshToken = prefs.getString("refreshToken", null);
            if (uid != null && idToken != null && refreshToken != null) {
                firebase.restore(idToken, refreshToken, uid);
            }
        } catch (Exception ignored) {
            firebase = null;
        }
        pollRunnable = this::schedulePoll;
        clickCompletedReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (firebase == null || uid == null || intent == null) return;
                String commandId = intent.getStringExtra("commandId");
                String batchId = intent.getStringExtra("batchId");
                String result = intent.getStringExtra("result");
                if (commandId == null || commandId.isEmpty()) return;
                if (batchId == null || batchId.isEmpty()) batchId = getSharedPreferences("tiklink_click", MODE_PRIVATE)
                        .getString("pending_click_batch_id", "");
                if (batchId == null || batchId.isEmpty()) return;
                String reportStatus = "CLICKED".equalsIgnoreCase(result) ? "CLICKED" : "FAILED";
                android.content.SharedPreferences pending = getSharedPreferences("tiklink_pending_report", MODE_PRIVATE);
                pending.edit().putString("batchId", batchId).putString("commandId", commandId)
                        .putString("status", reportStatus).putLong("updatedAt", System.currentTimeMillis()).apply();
                io.execute(() -> {
                    try {
                        flushPendingTapReport();
                        persistSession();
                        if ("CLICKED".equals(reportStatus)) {
                            showStatusNotification("One-Tap terkirim", "Laporan One-Tap berhasil dikirim ke Admin.");
                        } else {
                            showStatusNotification("Auto One-Tap belum berhasil", "Periksa posisi titik, izin Accessibility, lalu kirim ulang perintah setelah pengaturan benar.");
                        }
                    } catch (Exception ignored) {
                        showStatusNotification("Laporan tertunda", "TikLink akan mengirim laporan One-Tap lagi saat tersambung.");
                    }
                });
            }
        };
        IntentFilter filter = new IntentFilter("com.tiklink.client.CLICK_COMPLETED");
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(clickCompletedReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(clickCompletedReceiver, filter);
        }
        receiverRegistered = true;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startAsForeground();
        if (firebase == null || uid == null || firebase.getIdToken() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        stopping = false;
        if (!pollStarted) {
            pollStarted = true;
            handler.removeCallbacks(pollRunnable);
            handler.post(pollRunnable);
        }
        return START_STICKY;
    }

    private void startAsForeground() {
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Intent openApp = new Intent(this, MainActivity.class);
        openApp.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, 7202, openApp,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification notification = builder
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle("TikLink Client aktif")
                .setContentText("Menunggu perintah Admin di latar belakang")
                .setOngoing(true)
                .setContentIntent(pending)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                        "TikLink • Layanan Background", NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("Menjaga penerimaan perintah TikLink saat TikTok sedang terbuka.");
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void schedulePoll() {
        if (stopping) return;
        if (pollInFlight) {
            handler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
            return;
        }
        pollInFlight = true;
        io.execute(() -> {
            try {
                pollOnce();
                persistSession();
            } catch (Exception e) {
                showStatusNotification("Koneksi tertunda", "TikLink akan mencoba lagi otomatis.");
            } finally {
                pollInFlight = false;
                if (!stopping) handler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
            }
        });
    }

    private void pollOnce() throws Exception {
        long now = System.currentTimeMillis();

        // Admin can request a device to go offline. Client EXIT uses the same state.
        Object profileRaw = firebase.get("clients/" + uid);
        JSONObject profile = profileRaw instanceof JSONObject ? (JSONObject) profileRaw : new JSONObject();
        if (profile.optBoolean("forceOffline", false)) {
            markOfflineAndStop();
            return;
        }

        if (now - lastHeartbeat >= HEARTBEAT_INTERVAL_MS) {
            JSONObject heartbeat = new JSONObject();
            heartbeat.put("lastSeen", now);
            heartbeat.put("online", true);
            heartbeat.put("status", "ONLINE");
            firebase.patch("clients/" + uid, heartbeat);
            lastHeartbeat = now;
        }

        flushPendingTapReport();
        clearPendingTapIfCommandReleased();

        Object raw = firebase.get("commands/" + uid);
        JSONObject commands = raw instanceof JSONObject ? (JSONObject) raw : new JSONObject();
        String selectedKey = null;
        JSONObject selected = null;
        long selectedTime = Long.MAX_VALUE;
        Iterator<String> keys = commands.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject command = commands.optJSONObject(key);
            if (command == null) continue;
            String status = command.optString("status", "PENDING");
            if ("DONE".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status)
                    || "EXCLUDED".equalsIgnoreCase(status)) continue;
            long createdAt = command.optLong("createdAt", Long.MAX_VALUE);
            if (selected == null || createdAt < selectedTime
                    || (createdAt == selectedTime && key.compareTo(selectedKey) < 0)) {
                selectedKey = key;
                selected = command;
                selectedTime = createdAt;
            }
        }

        // The command remains OPENED after this Client taps. Admin releases the whole
        // batch only after all remaining targets have tapped or timed out offline.
        if (selected == null || !"PENDING".equalsIgnoreCase(selected.optString("status", "PENDING"))) return;
        if (now < nextOpenAttemptAt) return;
        String lastStarted = getSharedPreferences("tiklink_click", MODE_PRIVATE)
                .getString("last_started_command_id", "");
        if (selectedKey.equals(lastStarted)) {
            // The launch was already accepted locally; recover the database status
            // without launching the same LIVE a second time after a network hiccup.
            JSONObject recovered = new JSONObject();
            recovered.put("status", "OPENED");
            recovered.put("openedAt", System.currentTimeMillis());
            recovered.put("clickStatus", "WAITING_FOR_TIKTOK");
            firebase.patch("commands/" + uid + "/" + selectedKey, recovered);
            return;
        }
        openTikTokCommand(selectedKey, selected);
    }

    private void markOfflineAndStop() {
        if (stopping) return;
        stopping = true;
        try {
            JSONObject offline = new JSONObject();
            offline.put("online", false);
            offline.put("status", "OFFLINE");
            offline.put("lastSeen", 0L);
            offline.put("offlineAt", System.currentTimeMillis());
            firebase.patch("clients/" + uid, offline);
        } catch (Exception ignored) { }

        getSharedPreferences("tiklink_click", MODE_PRIVATE).edit()
                .putBoolean("overlay_enabled", false)
                .remove("pending_click_id")
                .remove("pending_click_batch_id")
                .apply();
        if (FloatingClickAccessibilityService.instance != null) {
            FloatingClickAccessibilityService.instance.hideOverlay();
        }
        showStatusNotification("Perangkat di-offline-kan", "TikLink Client berhenti menerima perintah.");
        handler.post(() -> {
            try { stopForeground(true); } catch (Exception ignored) { }
            stopSelf();
        });
    }

    private void openTikTokCommand(String commandId, JSONObject command) throws Exception {
        String url = command.optString("url", "").trim();
        String text = command.optString("text", "");
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null
                || !(host.equalsIgnoreCase("tiktok.com") || host.toLowerCase().endsWith(".tiktok.com"))) {
            showStatusNotification("Link tidak valid", "Admin perlu mengirim tautan TikTok HTTPS.");
            nextOpenAttemptAt = System.currentTimeMillis() + 30000L;
            return;
        }

        // Background Activity Launch is restricted by Android. The user must grant
        // Display over other apps permission; this is also used for the movable marker.
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            showStatusNotification("Izin Floating Click diperlukan",
                    "Buka TikLink Client dan izinkan Floating Window terlebih dahulu.");
            nextOpenAttemptAt = System.currentTimeMillis() + 15000L;
            return;
        }
        android.content.SharedPreferences clickPrefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        if (!clickPrefs.getBoolean("locked", false)) {
            showStatusNotification("Kunci posisi Floating Click",
                    "Geser titik oranye di TikLink Client, lalu kunci posisinya sebelum menerima perintah.");
            nextOpenAttemptAt = System.currentTimeMillis() + 15000L;
            return;
        }
        String enabledServices = android.provider.Settings.Secure.getString(getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String accessibilityComponent = new android.content.ComponentName(this,
                FloatingClickAccessibilityService.class).flattenToString();
        if (enabledServices == null || !enabledServices.toLowerCase().contains(accessibilityComponent.toLowerCase())) {
            showStatusNotification("Aktifkan Accessibility One-Tap",
                    "Aktifkan TikLink One-Tap Floating Click di pengaturan Accessibility.");
            nextOpenAttemptAt = System.currentTimeMillis() + 15000L;
            return;
        }

        clickPrefs.edit().putString("pending_click_id", commandId)
                .putString("pending_click_batch_id", command.optString("batchId", ""))
                .putString("last_started_command_id", commandId).apply();

        Intent view = new Intent(Intent.ACTION_VIEW, uri);
        view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            // Prefer the full TikTok app when installed; fall back to the system link handler.
            Intent tiktok = new Intent(view);
            tiktok.setPackage("com.zhiliaoapp.musically");
            if (tiktok.resolveActivity(getPackageManager()) != null) view = tiktok;
            startActivity(view);
            notifyAccessibilityTapPending(0);
        } catch (Exception e) {
            clickPrefs.edit().remove("pending_click_id")
                    .remove("last_started_command_id").apply();
            nextOpenAttemptAt = System.currentTimeMillis() + 15000L;
            showStatusNotification("TikTok belum bisa dibuka", "Periksa instalasi TikTok dan izin Android.");
            return;
        }

        // Mark OPENED only after Android accepted the launch request.
        JSONObject update = new JSONObject();
        update.put("status", "OPENED");
        update.put("openedAt", System.currentTimeMillis());
        update.put("clickStatus", "WAITING_FOR_TIKTOK");
        firebase.patch("commands/" + uid + "/" + commandId, update);
        if (!text.isEmpty()) {
            try {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("TikLink comment", text));
            } catch (Exception ignored) {
                // Clipboard access can be restricted by some Android builds while backgrounded.
            }
        }
        persistSession();
        showStatusNotification("TikTok dibuka", "Auto One-Tap akan berjalan setelah TikTok tetap terbuka beberapa detik.");
        nextOpenAttemptAt = 0L;
    }

    private void notifyAccessibilityTapPending(int attempt) {
        handler.postDelayed(() -> {
            if (stopping) return;
            FloatingClickAccessibilityService service = FloatingClickAccessibilityService.instance;
            if (service != null) {
                service.notifyTikTokCommandLaunched();
            } else if (attempt < 8) {
                notifyAccessibilityTapPending(attempt + 1);
            } else {
                showStatusNotification("Accessibility belum tersambung",
                        "Aktifkan TikLink One-Tap di Accessibility, buka Client, lalu kirim ulang perintah.");
            }
        }, attempt == 0 ? 900L : 700L);
    }

    private void flushPendingTapReport() throws Exception {
        android.content.SharedPreferences pending = getSharedPreferences("tiklink_pending_report", MODE_PRIVATE);
        String batchId = pending.getString("batchId", "");
        String commandId = pending.getString("commandId", "");
        String status = pending.getString("status", "");
        long updatedAt = pending.getLong("updatedAt", 0L);
        if (batchId.isEmpty() || commandId.isEmpty() || status.isEmpty()) return;
        JSONObject report = new JSONObject();
        report.put("status", status);
        report.put("updatedAt", updatedAt > 0L ? updatedAt : System.currentTimeMillis());
        report.put("commandId", commandId);
        report.put("deviceName", deviceName == null ? "Client" : deviceName);
        firebase.put("oneTapReports/" + batchId + "/" + uid, report);
        pending.edit().clear().apply();
    }

    private void clearPendingTapIfCommandReleased() throws Exception {
        android.content.SharedPreferences clickPrefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        String pendingId = clickPrefs.getString("pending_click_id", "");
        if (pendingId.isEmpty()) return;
        Object raw = firebase.get("commands/" + uid + "/" + pendingId);
        if (!(raw instanceof JSONObject)) return;
        String status = ((JSONObject) raw).optString("status", "");
        if ("DONE".equalsIgnoreCase(status) || "EXCLUDED".equalsIgnoreCase(status)
                || "FAILED".equalsIgnoreCase(status)) {
            clickPrefs.edit().remove("pending_click_id").remove("pending_click_batch_id").apply();
        }
    }

    private void persistSession() {
        if (firebase == null || firebase.getUid() == null) return;
        getSharedPreferences("tiklink_client", MODE_PRIVATE).edit()
                .putString("uid", firebase.getUid())
                .putString("idToken", firebase.getIdToken())
                .putString("refreshToken", firebase.getRefreshToken())
                .putString("deviceName", deviceName == null ? "Client" : deviceName)
                .apply();
    }

    private void showStatusNotification(String title, String message) {
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle(title)
                .setContentText(message)
                .setAutoCancel(true);
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID + 1, builder.build());
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        // START_STICKY allows Android to recreate the running foreground service
        // if it reclaims the app process. A user force-stop still stops it by design.
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (receiverRegistered && clickCompletedReceiver != null) {
            try { unregisterReceiver(clickCompletedReceiver); } catch (Exception ignored) { }
        }
        io.shutdownNow();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
