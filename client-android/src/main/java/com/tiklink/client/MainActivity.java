package com.tiklink.client;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.tiklink.core.FirebaseRest;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** TikLink Client dashboard; remote opening and one-tap handling run in services. */
public class MainActivity extends Activity {
    private static final int BG = Color.rgb(18, 18, 18);
    private static final int CARD = Color.rgb(36, 36, 36);
    private static final int ORANGE = Color.rgb(255, 121, 0);
    private static final int MUTED = Color.rgb(190, 190, 190);

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private FirebaseRest firebase;
    private LinearLayout root;
    private EditText nameInput;
    private TextView statusText, clickSetupText;
    private Button clickModeButton;
    private String deviceName = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        try {
            firebase = new FirebaseRest(this);
            if (!firebase.isConfigured()) {
                showConfigRequired();
                return;
            }
            android.content.SharedPreferences prefs = getSharedPreferences("tiklink_client", MODE_PRIVATE);
            String uid = prefs.getString("uid", null);
            String idToken = prefs.getString("idToken", null);
            String refreshToken = prefs.getString("refreshToken", null);
            deviceName = prefs.getString("deviceName", "");
            if (uid != null && idToken != null && refreshToken != null) {
                firebase.restore(idToken, refreshToken, uid);
                io.execute(() -> {
                    try {
                        Object raw = firebase.get("clients/" + uid);
                        if (raw instanceof JSONObject) {
                            JSONObject profile = (JSONObject) raw;
                            deviceName = profile.optString("name", deviceName);
                            // Opening Client again is the explicit action that brings this device online.
                            try {
                                JSONObject online = new JSONObject();
                                online.put("online", true);
                                online.put("status", "ONLINE");
                                online.put("lastSeen", System.currentTimeMillis());
                                online.put("forceOffline", false);
                                firebase.patch("clients/" + uid, online);
                            } catch (Exception ignored) { }
                            saveSession();
                            runOnUiThread(this::showClientDashboard);
                        } else {
                            runOnUiThread(this::showRegistration);
                        }
                    } catch (Exception e) {
                        runOnUiThread(() -> showRegistrationWithError(e.getMessage()));
                    }
                });
            } else {
                showRegistration();
            }
        } catch (Exception e) {
            showMessage("Gagal membaca firebase.properties: " + e.getMessage());
        }
    }

    private void base(String subtitle) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(22), dp(20), dp(28));
        root.setBackgroundColor(BG);
        scroll.addView(root);
        setContentView(scroll);
        root.addView(label("TikLink Client", 28, Color.WHITE, true));
        TextView sub = label(subtitle, 14, MUTED, false);
        sub.setPadding(0, dp(5), 0, dp(18));
        root.addView(sub);
    }

    private void showConfigRequired() {
        base("Orange Dark • Client Android");
        addCardText("Firebase belum dikonfigurasi. Periksa client-android/src/main/assets/firebase.properties, lalu build ulang APK.");
    }

    private void showMessage(String message) {
        base("TikLink Controller");
        addCardText(message);
    }

    private void showRegistration() {
        base("Daftarkan perangkat ini");
        addCardText("Masukkan nama perangkat. Firebase akan membuat Device ID unik. Biarkan aplikasi tetap aktif agar antrean dan status perangkat diperbarui.");
        nameInput = input("Nama perangkat, contoh: HP-01");
        if (!deviceName.isEmpty()) nameInput.setText(deviceName);
        addButton("DAFTARKAN CLIENT", v -> registerClient());
        statusText = label("Belum terdaftar.", 13, MUTED, false);
        root.addView(statusText);
    }

    private void showRegistrationWithError(String error) {
        showRegistration();
        if (statusText != null) statusText.setText("Sesi tidak dapat dipulihkan: " + error + "\nSilakan daftarkan ulang perangkat ini.");
    }

    private void registerClient() {
        deviceName = nameInput.getText().toString().trim();
        if (deviceName.isEmpty()) {
            toast("Nama perangkat wajib diisi.");
            return;
        }
        statusText.setText("Mendaftarkan Client ke Firebase...");
        io.execute(() -> {
            try {
                firebase.signUpAnonymously();
                long now = System.currentTimeMillis();
                JSONObject profile = new JSONObject();
                profile.put("name", deviceName);
                profile.put("deviceId", firebase.getUid());
                profile.put("platform", "Android");
                profile.put("createdAt", now);
                profile.put("lastSeen", now);
                profile.put("online", true);
                profile.put("status", "ONLINE");
                profile.put("forceOffline", false);
                firebase.put("clients/" + firebase.getUid(), profile);
                saveSession();
                runOnUiThread(this::showClientDashboard);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (statusText != null) statusText.setText("Registrasi gagal: " + e.getMessage());
                });
            }
        });
    }

    private void saveSession() {
        getSharedPreferences("tiklink_client", MODE_PRIVATE).edit()
                .putString("uid", firebase.getUid())
                .putString("idToken", firebase.getIdToken())
                .putString("refreshToken", firebase.getRefreshToken())
                .putString("deviceName", deviceName)
                .apply();
    }

    private void showClientDashboard() {
        getSharedPreferences("tiklink_click", MODE_PRIVATE).edit()
                .putBoolean("overlay_enabled", true).apply();
        base("Perangkat • " + deviceName);
        statusText = label("🟢 Client terdaftar • layanan perintah background siap", 14, MUTED, false);
        statusText.setPadding(0, 0, 0, dp(12));
        root.addView(statusText);

        addSectionTitle("Floating Click • One Tap");
        clickSetupText = label("Memeriksa izin Floating Click...", 13, MUTED, false);
        clickSetupText.setPadding(dp(13), dp(12), dp(13), dp(12));
        clickSetupText.setBackgroundColor(CARD);
        root.addView(clickSetupText);
        addButton("IZINKAN FLOATING WINDOW", v -> openOverlayPermissionSettings());
        addButtonSecondary("AKTIFKAN AKSESIBILITAS ONE-TAP", v -> openAccessibilitySettings());
        clickModeButton = addButtonSecondary("KUNCI POSISI AUTO ONE-TAP", v -> toggleClickMode());
        updateClickSetupStatus();

        addSectionTitle("Otomatisasi Perintah");
        addCardText("Client menerima perintah di background dan membuka tautan TikTok. Setelah TikTok terdeteksi sebagai aplikasi terdepan, TikLink menunggu sekitar 6 detik lalu menjalankan satu tap otomatis pada posisi titik oranye yang sudah dikunci. Pastikan titik berada di kontrol yang benar. Laporan dikirim ke Admin setelah Android mengonfirmasi gesture. Pengiriman komentar tetap dilakukan sendiri secara manual di TikTok.");

        addButtonSecondary("UBAH NAMA PERANGKAT", v -> changeDeviceName());
        addButtonSecondary("OFFLINEKAN PERANGKAT & EXIT", v -> confirmOfflineAndExit());
        requestNotificationPermissionIfNeeded();
        startBackgroundCommandService();
    }

    private void startBackgroundCommandService() {
        Intent service = new Intent(this, CommandPollingService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service);
            else startService(service);
        } catch (Exception e) {
            toast("Layanan background belum bisa dimulai: " + e.getMessage());
        }
    }

    private void openOverlayPermissionSettings() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception e) {
                toast("Tidak bisa membuka pengaturan Floating Window: " + e.getMessage());
            }
        } else {
            toast("Izin Floating Window sudah aktif.");
        }
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception e) {
            toast("Tidak bisa membuka pengaturan Accessibility: " + e.getMessage());
        }
    }

    private boolean isFloatingAccessibilityEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        String component = new android.content.ComponentName(this,
                FloatingClickAccessibilityService.class).flattenToString();
        return enabled.toLowerCase().contains(component.toLowerCase());
    }

    private void toggleClickMode() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            openOverlayPermissionSettings();
            return;
        }
        if (!isFloatingAccessibilityEnabled()) {
            toast("Aktifkan TikLink One-Tap di pengaturan Accessibility terlebih dahulu.");
            openAccessibilitySettings();
            return;
        }
        android.content.SharedPreferences prefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        boolean locked = prefs.getBoolean("locked", false);
        prefs.edit().putBoolean("locked", !locked).apply();
        if (FloatingClickAccessibilityService.instance != null) {
            FloatingClickAccessibilityService.instance.refreshOverlay();
        }
        updateClickSetupStatus();
        toast(!locked ? "Posisi dikunci. Satu tap akan dijalankan otomatis setelah TikTok terbuka dari perintah Admin." : "Mode EDIT aktif. Geser titik oranye untuk mengubah posisi.");
    }

    private void updateClickSetupStatus() {
        if (clickSetupText == null) return;
        boolean overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        boolean accessibility = isFloatingAccessibilityEnabled();
        boolean locked = getSharedPreferences("tiklink_click", MODE_PRIVATE).getBoolean("locked", false);
        clickSetupText.setText("Floating Window: " + (overlay ? "AKTIF" : "BELUM DIIZINKAN")
                + "\nAccessibility: " + (accessibility ? "AKTIF" : "BELUM AKTIF")
                + "\nPosisi: " + (locked ? "TERKUNCI • Auto One-Tap siap" : "MODE EDIT • titik bisa digeser")
                + "\n\nUrutan: izinkan Floating Window → aktifkan Accessibility → geser titik ke target → kunci posisi.");
        if (clickModeButton != null) {
            clickModeButton.setText(locked ? "BUKA MODE EDIT • GESER TITIK" : "KUNCI POSISI AUTO ONE-TAP");
            clickModeButton.setEnabled(overlay && accessibility);
        }
    }

    private void confirmOfflineAndExit() {
        new AlertDialog.Builder(this)
                .setTitle("Offline-kan perangkat?")
                .setMessage("TikLink Client akan berhenti menerima perintah dan Floating One-Tap akan disembunyikan. Buka aplikasi lagi untuk mengaktifkannya kembali.")
                .setNegativeButton("BATAL", (dialog, which) -> dialog.dismiss())
                .setPositiveButton("OFFLINE & EXIT", (dialog, which) -> offlineAndExit())
                .show();
    }

    private void offlineAndExit() {
        android.content.SharedPreferences clickPrefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        clickPrefs.edit().putBoolean("overlay_enabled", false)
                .remove("pending_click_id").remove("pending_click_batch_id")
                .remove("auto_tap_attempt_id").remove("auto_tap_attempt_count").apply();
        if (FloatingClickAccessibilityService.instance != null) {
            FloatingClickAccessibilityService.instance.hideOverlay();
        }

        io.execute(() -> {
            String error = null;
            try {
                JSONObject offline = new JSONObject();
                offline.put("online", false);
                offline.put("status", "OFFLINE");
                offline.put("lastSeen", 0L);
                offline.put("offlineAt", System.currentTimeMillis());
                // Keep the remote flag set until the next explicit app launch resets it.
                offline.put("forceOffline", true);
                firebase.patch("clients/" + firebase.getUid(), offline);
            } catch (Exception e) {
                error = e.getMessage();
            }
            final String result = error;
            runOnUiThread(() -> {
                stopService(new Intent(this, CommandPollingService.class));
                toast(result == null ? "Perangkat OFFLINE. Floating One-Tap disembunyikan." :
                        "One-Tap disembunyikan dan layanan dihentikan, tetapi status Firebase gagal diperbarui: " + result);
                finishAndRemoveTask();
            });
        });
    }

    private void changeDeviceName() {
        EditText edit = input("Nama perangkat baru");
        edit.setText(deviceName);
        addButton("SIMPAN NAMA", v -> {
            String newName = edit.getText().toString().trim();
            if (newName.isEmpty()) {
                toast("Nama tidak boleh kosong.");
                return;
            }
            io.execute(() -> {
                try {
                    JSONObject patch = new JSONObject();
                    patch.put("name", newName);
                    firebase.patch("clients/" + firebase.getUid(), patch);
                    deviceName = newName;
                    saveSession();
                    runOnUiThread(this::showClientDashboard);
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Gagal mengubah nama: " + e.getMessage()));
                }
            });
        });
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 402);
        }
    }

    private EditText input(String hint) {
        EditText edit = new EditText(this);
        edit.setTextColor(Color.WHITE);
        edit.setHintTextColor(MUTED);
        edit.setHint(hint);
        edit.setPadding(dp(13), dp(10), dp(13), dp(10));
        edit.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(7), 0, dp(7));
        root.addView(edit, lp);
        return edit;
    }

    private Button addButton(String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(Color.WHITE);
        button.setAllCaps(false);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.setMargins(0, dp(9), 0, dp(5));
        root.addView(button, lp);
        button.setOnClickListener(listener);
        return button;
    }

    private Button addButtonSecondary(String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(ORANGE);
        button.setAllCaps(false);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(CARD));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lp.setMargins(0, dp(5), 0, dp(5));
        root.addView(button, lp);
        button.setOnClickListener(listener);
        return button;
    }

    private void addSectionTitle(String text) {
        TextView title = label(text, 17, ORANGE, true);
        title.setPadding(0, dp(18), 0, dp(6));
        root.addView(title);
    }

    private void addCardText(String text) {
        TextView card = label(text, 14, Color.WHITE, false);
        card.setPadding(dp(15), dp(15), dp(15), dp(15));
        card.setBackgroundColor(CARD);
        root.addView(card);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override protected void onResume() {
        super.onResume();
        updateClickSetupStatus();
        if (FloatingClickAccessibilityService.instance != null) {
            FloatingClickAccessibilityService.instance.refreshOverlay();
        }
        if (firebase != null && statusText != null) startBackgroundCommandService();
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }
}
