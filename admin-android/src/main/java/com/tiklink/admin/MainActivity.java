package com.tiklink.admin;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.tiklink.core.FirebaseRest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Iterator;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** TikLink Admin Android. All TikTok posting actions remain manual in TikTok. */
public class MainActivity extends Activity {
    private static final int BG = Color.rgb(18, 18, 18);
    private static final int CARD = Color.rgb(36, 36, 36);
    private static final int ORANGE = Color.rgb(255, 121, 0);
    private static final int MUTED = Color.rgb(190, 190, 190);

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean refreshInFlight = new AtomicBoolean(false);
    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() {
            if (firebase != null && infoText != null && devicesContainer != null) refreshClients();
            handler.postDelayed(this, 3000L);
        }
    };

    private FirebaseRest firebase;
    private LinearLayout root;
    private EditText emailInput, passwordInput, urlInput, commentInput;
    private TextView infoText, devicesText, readinessText;
    private LinearLayout devicesContainer;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        try {
            firebase = new FirebaseRest(this);
            if (!firebase.isConfigured()) showConfigRequired();
            else showLogin();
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
        root.addView(label("TikLink Admin", 28, Color.WHITE, true));
        TextView sub = label(subtitle, 14, MUTED, false);
        sub.setPadding(0, dp(5), 0, dp(18));
        root.addView(sub);
    }

    private void showConfigRequired() {
        base("Orange Dark • Admin Android");
        addCardText("Firebase belum dikonfigurasi. Periksa admin-android/src/main/assets/firebase.properties, lalu build ulang APK.");
    }

    private void showMessage(String message) {
        base("TikLink Controller");
        addCardText(message);
    }

    private void showLogin() {
        base("Masuk sebagai administrator");
        addCardText("Gunakan akun Email/Password Firebase yang UID-nya sudah terdaftar pada /admins dengan nilai true.");
        emailInput = input("Email Admin", false);
        passwordInput = input("Password Admin", true);
        addButton("LOGIN", v -> login());
        infoText = label("Siap menghubungkan ke Firebase.", 12, MUTED, false);
        infoText.setPadding(0, dp(10), 0, 0);
        root.addView(infoText);
    }

    private void login() {
        String email = emailInput.getText().toString().trim();
        String password = passwordInput.getText().toString();
        if (email.isEmpty() || password.isEmpty()) {
            toast("Email dan password wajib diisi.");
            return;
        }
        setInfo("Menghubungkan ke Firebase...");
        io.execute(() -> {
            try {
                firebase.signInWithPassword(email, password);
                Object role = firebase.get("admins/" + firebase.getUid());
                if (!(role instanceof Boolean) || !((Boolean) role)) {
                    throw new Exception("Akun belum menjadi Admin. Tambahkan /admins/" + firebase.getUid() + " = true di Firebase.");
                }
                runOnUiThread(this::showDashboard);
            } catch (Exception e) {
                runOnUiThread(() -> setInfo("Login gagal: " + e.getMessage()));
            }
        });
    }

    private void showDashboard() {
        base("Dashboard • Kirim antrean ke Client");
        infoText = label("Memuat perangkat...", 14, MUTED, false);
        root.addView(infoText);

        readinessText = label("ONE-TAP • Belum ada sesi pengiriman.", 15, Color.WHITE, true);
        readinessText.setPadding(dp(14), dp(14), dp(14), dp(14));
        readinessText.setBackgroundColor(CARD);
        LinearLayout.LayoutParams readinessLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        readinessLp.setMargins(0, dp(12), 0, dp(8));
        root.addView(readinessText, readinessLp);

        addSectionTitle("Perintah baru");
        urlInput = input("URL TikTok LIVE", false);
        commentInput = input("Teks untuk disiapkan di Client", false);
        commentInput.setMinLines(3);
        commentInput.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        addButton("SEND ALL", v -> sendAll());
        addButtonSecondary("REFRESH PERANGKAT", v -> refreshClients());

        addSectionTitle("Perangkat terdaftar");
        devicesText = label("Memuat perangkat terdaftar...", 13, MUTED, false);
        devicesText.setPadding(0, dp(8), 0, dp(8));
        root.addView(devicesText);
        devicesContainer = new LinearLayout(this);
        devicesContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(devicesContainer);

        requestNotificationPermissionIfNeeded();
        refreshClients();
        handler.removeCallbacks(refreshRunnable);
        handler.postDelayed(refreshRunnable, 3000L);
    }

    private void refreshClients() {
        if (firebase == null || !refreshInFlight.compareAndSet(false, true)) return;
        io.execute(() -> {
            try {
                // Read the device directory first. Batch/report errors must not hide
                // client cards when the Admin still has permission to read /clients.
                Object raw = firebase.get("clients");
                JSONObject clients = raw instanceof JSONObject ? (JSONObject) raw : new JSONObject();
                long now = System.currentTimeMillis();
                final long onlineWindowMs = 30000L;

                String batchId = "";
                String finalBatchStatus = "";
                String batchWarning = "";
                JSONObject membersForRows = new JSONObject();
                JSONObject reportsForRows = new JSONObject();
                int successCount = 0;
                int excludedCount = 0;
                int waitingCount = 0;
                int targetCount = 0;

                try {
                    Object batchRaw = firebase.get("currentBatch");
                    JSONObject batch = batchRaw instanceof JSONObject ? (JSONObject) batchRaw : new JSONObject();
                    batchId = batch.optString("id", "");
                    finalBatchStatus = batch.optString("status", "");
                    JSONArray targets = batch.optJSONArray("targetIds");
                    targetCount = targets == null ? 0 : targets.length();
                    JSONObject members = batch.optJSONObject("members");
                    if (members == null) members = new JSONObject();
                    membersForRows = members;
                    JSONObject reports = new JSONObject();
                    if (!batchId.isEmpty()) {
                        Object reportRaw = firebase.get("oneTapReports/" + batchId);
                        if (reportRaw instanceof JSONObject) reports = (JSONObject) reportRaw;
                    }
                    reportsForRows = reports;

                    if ("RUNNING".equalsIgnoreCase(finalBatchStatus) && targets != null) {
                        for (int i = 0; i < targets.length(); i++) {
                            String uid = targets.optString(i, "");
                            if (uid.isEmpty()) continue;
                            JSONObject member = members.optJSONObject(uid);
                            if (member == null || !"WAITING".equalsIgnoreCase(member.optString("state", "WAITING"))) continue;

                            JSONObject report = reports.optJSONObject(uid);
                            String reportStatus = report == null ? "" : report.optString("status", "");
                            JSONObject client = clients.optJSONObject(uid);
                            long lastSeen = client == null ? 0L : client.optLong("lastSeen", 0L);
                            boolean explicitlyOnline = client != null
                                    && client.optBoolean("online", true)
                                    && !client.optBoolean("forceOffline", false);

                            if ("CLICKED".equalsIgnoreCase(reportStatus)) {
                                JSONObject update = new JSONObject();
                                update.put("state", "CLICKED");
                                update.put("clickedAt", report.optLong("updatedAt", now));
                                members.put(uid, mergeJson(member, update));
                                firebase.patch("currentBatch/members/" + uid, update);
                            } else if (!explicitlyOnline || lastSeen <= 0L || now - lastSeen >= onlineWindowMs) {
                                JSONObject update = new JSONObject();
                                update.put("state", "EXCLUDED");
                                update.put("excludedAt", now);
                                update.put("excludeReason", client != null && client.optBoolean("forceOffline", false)
                                        ? "ADMIN_FORCED_OFFLINE" : "HEARTBEAT_TIMEOUT");
                                members.put(uid, mergeJson(member, update));
                                firebase.patch("currentBatch/members/" + uid, update);
                                String commandId = member.optString("commandId", "");
                                if (!commandId.isEmpty()) {
                                    JSONObject commandUpdate = new JSONObject();
                                    commandUpdate.put("status", "EXCLUDED");
                                    commandUpdate.put("clickStatus", "EXCLUDED");
                                    commandUpdate.put("excludedAt", now);
                                    firebase.patch("commands/" + uid + "/" + commandId, commandUpdate);
                                }
                            }
                        }
                    }

                    boolean allTerminal = targets != null && targets.length() > 0;
                    if (targets != null) {
                        for (int i = 0; i < targets.length(); i++) {
                            JSONObject member = members.optJSONObject(targets.optString(i, ""));
                            String state = member == null ? "WAITING" : member.optString("state", "WAITING");
                            if ("CLICKED".equalsIgnoreCase(state)) successCount++;
                            else if ("EXCLUDED".equalsIgnoreCase(state)) excludedCount++;
                            else { waitingCount++; allTerminal = false; }
                        }
                    }

                    if ("RUNNING".equalsIgnoreCase(finalBatchStatus) && allTerminal) {
                        finalBatchStatus = successCount > 0 ? "COMPLETED" : "NO_ACTIVE_CLIENTS";
                        JSONObject completion = new JSONObject();
                        completion.put("status", finalBatchStatus);
                        completion.put("completedAt", now);
                        completion.put("successCount", successCount);
                        completion.put("excludedCount", excludedCount);
                        completion.put("waitingCount", 0);
                        firebase.patch("currentBatch", completion);

                        for (int i = 0; i < targets.length(); i++) {
                            String uid = targets.optString(i, "");
                            JSONObject member = members.optJSONObject(uid);
                            if (member == null) continue;
                            String state = member.optString("state", "WAITING");
                            String commandId = member.optString("commandId", "");
                            if (commandId.isEmpty()) continue;
                            JSONObject commandUpdate = new JSONObject();
                            if ("CLICKED".equalsIgnoreCase(state)) {
                                commandUpdate.put("status", "DONE");
                                commandUpdate.put("clickStatus", "CLICKED");
                                commandUpdate.put("completedAt", now);
                            } else if ("EXCLUDED".equalsIgnoreCase(state)) {
                                commandUpdate.put("status", "EXCLUDED");
                                commandUpdate.put("clickStatus", "EXCLUDED");
                                commandUpdate.put("excludedAt", now);
                            }
                            if (commandUpdate.length() > 0) firebase.patch("commands/" + uid + "/" + commandId, commandUpdate);
                        }
                        waitingCount = 0;
                    }
                } catch (Exception batchError) {
                    batchWarning = batchError.getMessage() == null ? batchError.toString() : batchError.getMessage();
                }

                int totalOnline = 0;
                ArrayList<JSONObject> deviceRows = new ArrayList<>();
                Iterator<String> keys = clients.keys();
                while (keys.hasNext()) {
                    String uid = keys.next();
                    JSONObject client = clients.optJSONObject(uid);
                    if (client == null) continue;
                    String name = client.optString("name", "Client");
                    long lastSeen = client.optLong("lastSeen", 0L);
                    boolean isOnline = client.optBoolean("online", true)
                            && !client.optBoolean("forceOffline", false)
                            && lastSeen > 0L && now - lastSeen < onlineWindowMs;
                    String tapState = "—";
                    JSONObject rowMember = membersForRows.optJSONObject(uid);
                    if (rowMember != null) {
                        String state = rowMember.optString("state", "WAITING");
                        if ("CLICKED".equalsIgnoreCase(state)) tapState = "BERHASIL";
                        else if ("EXCLUDED".equalsIgnoreCase(state)) tapState = "OFFLINE • DIKELUARKAN";
                        else if ("WAITING".equalsIgnoreCase(state)) {
                            JSONObject rowReport = reportsForRows.optJSONObject(uid);
                            tapState = rowReport != null && "FAILED".equalsIgnoreCase(rowReport.optString("status", ""))
                                    ? "GAGAL • MENUNGGU PERCOBAAN ULANG" : "MENUNGGU";
                        }
                    }
                    JSONObject row = new JSONObject();
                    row.put("uid", uid);
                    row.put("name", name);
                    row.put("online", isOnline);
                    row.put("tapState", tapState);
                    row.put("lastSeen", lastSeen);
                    deviceRows.add(row);
                    if (isOnline) totalOnline++;
                }

                final int totalCount = clients.length();
                final int onlineCount = totalOnline;
                final int successFinal = successCount;
                final int excludedFinal = excludedCount;
                final int waitingFinal = waitingCount;
                final int targetFinal = targetCount;
                final String batchIdFinal = batchId;
                final String statusFinal = finalBatchStatus;
                final String warningFinal = batchWarning;
                final ArrayList<JSONObject> rowsForUi = deviceRows;
                final String summary = "Terdaftar: " + totalCount + " • Online: " + onlineCount
                        + " • Offline: " + (totalCount - onlineCount);

                runOnUiThread(() -> {
                    setInfo(summary);
                    if (devicesText != null) devicesText.setText(summary + " • Perbarui otomatis setiap 3 detik.");
                    renderDeviceRows(rowsForUi);
                    if (readinessText != null) {
                        if (!warningFinal.isEmpty()) {
                            readinessText.setText("⚠️ Daftar Client terbaca, tetapi status batch gagal dimuat: " + warningFinal);
                        } else if (batchIdFinal.isEmpty()) {
                            readinessText.setText("ONE-TAP • Belum ada sesi pengiriman.");
                        } else if ("COMPLETED".equalsIgnoreCase(statusFinal)) {
                            readinessText.setText("✅ ALL ONETAP COMPLETED • " + successFinal + " berhasil • "
                                    + excludedFinal + " offline dikeluarkan.");
                        } else if ("NO_ACTIVE_CLIENTS".equalsIgnoreCase(statusFinal)) {
                            readinessText.setText("⚠️ Tidak ada Client aktif yang menyelesaikan One-Tap.");
                        } else {
                            readinessText.setText("ONE-TAP • " + successFinal + "/" + targetFinal
                                    + " berhasil • " + excludedFinal + " offline dikeluarkan • "
                                    + waitingFinal + " menunggu.");
                        }
                    }
                    if ("COMPLETED".equalsIgnoreCase(statusFinal)) {
                        maybeNotifyBatchCompleted(batchIdFinal, successFinal, excludedFinal);
                    }
                });
            } catch (Exception e) {
                String error = e.getMessage() == null ? e.toString() : e.getMessage();
                runOnUiThread(() -> {
                    setInfo("Gagal memuat perangkat: " + error);
                    if (devicesText != null) devicesText.setText("Firebase gagal membaca daftar Client. " + error
                            + "\nPeriksa Rules /clients (Admin harus punya akses baca).");
                    if (devicesContainer != null) {
                        devicesContainer.removeAllViews();
                        TextView problem = label("Tidak dapat membaca perangkat. Pastikan rules Firebase 1.5.1 sudah di-Publish dan UID Admin bernilai true di /admins.",
                                13, Color.WHITE, false);
                        problem.setPadding(dp(12), dp(12), dp(12), dp(12));
                        problem.setBackgroundColor(CARD);
                        devicesContainer.addView(problem);
                    }
                    if (readinessText != null) readinessText.setText("🔴 GAGAL MEMBACA FIREBASE\n" + error);
                });
            } finally {
                refreshInFlight.set(false);
            }
        });
    }

    private void renderDeviceRows(ArrayList<JSONObject> rows) {
        if (devicesContainer == null) return;
        devicesContainer.removeAllViews();
        if (rows == null || rows.isEmpty()) {
            TextView empty = label("Belum ada perangkat terdaftar. Pastikan Client dan Admin memakai Firebase project yang sama, Anonymous Auth aktif, serta Rules sudah di-Publish.",
                    13, MUTED, false);
            empty.setPadding(dp(12), dp(14), dp(12), dp(14));
            empty.setBackgroundColor(CARD);
            devicesContainer.addView(empty);
            return;
        }
        for (JSONObject row : rows) {
            String uid = row.optString("uid", "");
            String name = row.optString("name", "Client");
            boolean online = row.optBoolean("online", false);
            String tapState = row.optString("tapState", "—");

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(13), dp(11), dp(13), dp(11));
            card.setBackgroundColor(CARD);
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.setMargins(0, dp(5), 0, dp(5));
            devicesContainer.addView(card, cardLp);

            TextView title = label((online ? "🟢 ONLINE" : "🔴 OFFLINE") + " • " + name,
                    15, Color.WHITE, true);
            card.addView(title);
            TextView details = label("UID: " + uid + "\nOne-Tap: " + tapState, 11, MUTED, false);
            details.setPadding(0, dp(5), 0, dp(5));
            card.addView(details);

            Button offlineButton = new Button(this);
            offlineButton.setAllCaps(false);
            offlineButton.setText(online ? "OFFLINEKAN PERANGKAT" : "SUDAH OFFLINE");
            offlineButton.setEnabled(online);
            offlineButton.setTextColor(online ? Color.WHITE : MUTED);
            offlineButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(online ? ORANGE : BG));
            card.addView(offlineButton, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
            offlineButton.setOnClickListener(v -> confirmForceOffline(uid, name));
        }
    }

    private void confirmForceOffline(String uid, String name) {
        new AlertDialog.Builder(this)
                .setTitle("Offline-kan Client?")
                .setMessage("Perangkat " + name + " akan berhenti menerima perintah dan Floating One-Tap akan disembunyikan. Perangkat kembali online saat aplikasi Client dibuka lagi.")
                .setNegativeButton("BATAL", (dialog, which) -> dialog.dismiss())
                .setPositiveButton("OFFLINEKAN", (dialog, which) -> forceClientOffline(uid, name))
                .show();
    }

    private void forceClientOffline(String uid, String name) {
        io.execute(() -> {
            try {
                JSONObject patch = new JSONObject();
                patch.put("forceOffline", true);
                patch.put("online", false);
                patch.put("status", "OFFLINE");
                patch.put("lastSeen", 0L);
                patch.put("offlineRequestedAt", System.currentTimeMillis());
                firebase.patch("clients/" + uid, patch);
                runOnUiThread(() -> {
                    toast(name + " diminta OFFLINE.");
                    refreshClients();
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Gagal offline-kan Client: " + e.getMessage()));
            }
        });
    }

    private JSONObject mergeJson(JSONObject original, JSONObject update) throws Exception {
        JSONObject merged = new JSONObject(original.toString());
        Iterator<String> keys = update.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            merged.put(key, update.get(key));
        }
        return merged;
    }

    private void maybeNotifyBatchCompleted(String batchId, int successCount, int excludedCount) {
        if (batchId == null || batchId.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        android.content.SharedPreferences prefs = getSharedPreferences("tiklink_admin", MODE_PRIVATE);
        Set<String> notified = new HashSet<>(prefs.getStringSet("notified_batches", new HashSet<>()));
        if (notified.contains(batchId)) return;

        String channelId = "tiklink_one_tap_complete";
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(channelId,
                    "TikLink • Semua One-Tap selesai", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("Notifikasi dikirim setelah seluruh Client aktif selesai One-Tap atau dikeluarkan karena offline.");
            manager.createNotificationChannel(channel);
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, 908,
                intent, PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, channelId) : new Notification.Builder(this);
        Notification notification = builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("✅ TikLink • Semua One-Tap selesai")
                .setContentText(successCount + " berhasil • " + excludedCount + " Client offline dikeluarkan.")
                .setAutoCancel(true).setContentIntent(pending).build();
        manager.notify(908, notification);
        notified.add(batchId);
        prefs.edit().putStringSet("notified_batches", notified).apply();
    }

    private void sendAll() {
        String url = urlInput.getText().toString().trim();
        String text = commentInput.getText().toString().trim();
        if (!isTikTokUrl(url)) { toast("Masukkan URL TikTok HTTPS yang valid."); return; }
        if (text.isEmpty()) { toast("Teks belum diisi."); return; }

        setInfo("Menyiapkan Client aktif...");
        readinessText.setText("🟠 MENGIRIM PERINTAH • Memeriksa Client aktif...");
        io.execute(() -> {
            try {
                Object previousRaw = firebase.get("currentBatch");
                JSONObject previous = previousRaw instanceof JSONObject ? (JSONObject) previousRaw : new JSONObject();
                if ("RUNNING".equalsIgnoreCase(previous.optString("status", ""))) {
                    throw new Exception("Sesi sebelumnya masih berjalan. Tunggu semua One-Tap selesai atau Client offline dikeluarkan.");
                }
                // Release unfinished commands from the older 1.3.x queue format so
                // they cannot block the first 1.4.0 group batch.
                String previousId = previous.optString("id", "");
                JSONArray previousTargets = previous.optJSONArray("targetIds");
                JSONObject previousMembers = previous.optJSONObject("members");
                for (int i = 0; previousTargets != null && i < previousTargets.length(); i++) {
                    String oldUid = previousTargets.optString(i, "");
                    JSONObject oldMember = previousMembers == null ? null : previousMembers.optJSONObject(oldUid);
                    String oldCommandId = oldMember == null ? "" : oldMember.optString("commandId", "");
                    if (oldCommandId.isEmpty()) {
                        Object oldQueueRaw = firebase.get("commands/" + oldUid);
                        if (oldQueueRaw instanceof JSONObject) {
                            JSONObject oldQueue = (JSONObject) oldQueueRaw;
                            Iterator<String> oldKeys = oldQueue.keys();
                            while (oldKeys.hasNext()) {
                                String candidateId = oldKeys.next();
                                JSONObject candidate = oldQueue.optJSONObject(candidateId);
                                if (candidate != null && previousId.equals(candidate.optString("batchId", ""))) {
                                    oldCommandId = candidateId;
                                    break;
                                }
                            }
                        }
                    }
                    if (!oldCommandId.isEmpty()) {
                        JSONObject oldCommandRaw = (JSONObject) firebase.get("commands/" + oldUid + "/" + oldCommandId);
                        if (oldCommandRaw != null) {
                            String oldStatus = oldCommandRaw.optString("status", "");
                            if ("PENDING".equalsIgnoreCase(oldStatus) || "OPENED".equalsIgnoreCase(oldStatus)) {
                                JSONObject release = new JSONObject();
                                release.put("status", "EXCLUDED");
                                release.put("clickStatus", "EXCLUDED");
                                release.put("excludedAt", System.currentTimeMillis());
                                firebase.patch("commands/" + oldUid + "/" + oldCommandId, release);
                            }
                        }
                    }
                }

                Object raw = firebase.get("clients");
                JSONObject clients = raw instanceof JSONObject ? (JSONObject) raw : new JSONObject();
                long now = System.currentTimeMillis();
                JSONArray targetIds = new JSONArray();
                JSONObject members = new JSONObject();
                String batchId = UUID.randomUUID().toString().replace("-", "");
                int sent = 0;
                Iterator<String> keys = clients.keys();
                while (keys.hasNext()) {
                    String uid = keys.next();
                    JSONObject profile = clients.optJSONObject(uid);
                    if (profile == null) continue;
                    long lastSeen = profile.optLong("lastSeen", 0L);
                    if (!profile.optBoolean("online", true) || profile.optBoolean("forceOffline", false)
                            || lastSeen <= 0L || now - lastSeen >= 30000L) continue;

                    String commandId = UUID.randomUUID().toString().replace("-", "");
                    JSONObject command = new JSONObject();
                    command.put("url", url);
                    command.put("text", text);
                    command.put("status", "PENDING");
                    command.put("batchId", batchId);
                    command.put("commandId", commandId);
                    command.put("createdAt", now + sent);
                    firebase.put("commands/" + uid + "/" + commandId, command);

                    JSONObject member = new JSONObject();
                    member.put("commandId", commandId);
                    member.put("state", "WAITING");
                    member.put("includedAt", now);
                    members.put(uid, member);
                    targetIds.put(uid);
                    sent++;
                }
                if (sent == 0) throw new Exception("Tidak ada Client ONLINE. Client dianggap aktif jika heartbeat kurang dari 30 detik.");

                JSONObject batch = new JSONObject();
                batch.put("id", batchId);
                batch.put("createdAt", now);
                batch.put("url", url);
                batch.put("targetCount", sent);
                batch.put("targetIds", targetIds);
                batch.put("members", members);
                batch.put("status", "RUNNING");
                firebase.put("currentBatch", batch);

                final int totalSent = sent;
                runOnUiThread(() -> {
                    setInfo("Perintah terkirim ke " + totalSent + " Client ONLINE.");
                    readinessText.setText("🟠 MENUNGGU AUTO ONE-TAP • " + totalSent
                            + " Client aktif. Setiap Client melakukan satu tap otomatis setelah TikTok terbuka. "
                            + "Admin menerima satu pesan setelah semua selesai atau offline dikeluarkan.");
                    toast("Perintah terkirim ke " + totalSent + " Client aktif.");
                    refreshClients();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    setInfo("Pengiriman gagal: " + e.getMessage());
                    readinessText.setText("🔴 PENGIRIMAN GAGAL\n" + e.getMessage());
                    toast("Pengiriman gagal: " + e.getMessage());
                });
            }
        });
    }

    private boolean isTikTokUrl(String value) {
        try {
            Uri uri = Uri.parse(value);
            String host = uri.getHost();
            return "https".equalsIgnoreCase(uri.getScheme()) && host != null
                    && (host.equalsIgnoreCase("tiktok.com") || host.endsWith(".tiktok.com"));
        } catch (Exception e) {
            return false;
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 904);
        }
    }

    private EditText input(String hint, boolean password) {
        EditText edit = new EditText(this);
        edit.setTextColor(Color.WHITE);
        edit.setHintTextColor(MUTED);
        edit.setHint(hint);
        edit.setSingleLine(!password);
        if (password) edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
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

    private void setInfo(String text) {
        if (infoText != null) infoText.setText(text);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override protected void onResume() {
        super.onResume();
        if (firebase != null && infoText != null && devicesText != null) refreshClients();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(refreshRunnable);
        io.shutdownNow();
        super.onDestroy();
    }
}
