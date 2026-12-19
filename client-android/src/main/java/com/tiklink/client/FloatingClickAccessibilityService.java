package com.tiklink.client;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.Toast;

/** Draggable marker and one automatic tap after TikTok is foregrounded for a pending command. */
public class FloatingClickAccessibilityService extends AccessibilityService {
    public static FloatingClickAccessibilityService instance;

    private static final String TIKTOK_PACKAGE = "com.zhiliaoapp.musically";
    private static final String TIKTOK_LITE_PACKAGE = "com.zhiliaoapp.musically.go";
    private static final long AUTO_TAP_DELAY_MS = 6000L;
    private static final long RETRY_DELAY_MS = 1800L;
    private static final int MAX_AUTO_TAP_ATTEMPTS = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private TextView marker;
    private WindowManager.LayoutParams markerParams;
    private boolean gestureInProgress;
    private long lastTikTokEventAt;
    private long lastNonTikTokWindowEventAt;
    private float downRawX, downRawY;
    private int downWindowX, downWindowY;
    private boolean moved;
    private String scheduledCommandId = "";
    private Runnable scheduledAutoTap;

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        refreshOverlay();
    }

    /** Called by Client UI when the app is opened, or when position mode changes. */
    public void refreshOverlay() {
        android.content.SharedPreferences prefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        if (!prefs.getBoolean("overlay_enabled", true)
                || (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this))) {
            removeOverlay();
            return;
        }
        if (windowManager == null) windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (marker == null) createOverlay();
        else applyTouchMode();

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && root.getPackageName() != null
                && isTikTokPackage(root.getPackageName().toString())) {
            lastTikTokEventAt = System.currentTimeMillis();
            scheduleAutoTapForPendingCommand();
        }
    }

    /** Called after the command service launches a TikTok deep link, including when TikTok was already open. */
    public void notifyTikTokCommandLaunched() {
        handler.postDelayed(() -> confirmTikTokForeground(0), 700L);
    }

    private void confirmTikTokForeground(int check) {
        android.content.SharedPreferences prefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        if (!prefs.getBoolean("overlay_enabled", true) || !prefs.getBoolean("locked", false)
                || prefs.getString("pending_click_id", "").isEmpty()) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && root.getPackageName() != null
                && isTikTokPackage(root.getPackageName().toString())) {
            lastTikTokEventAt = System.currentTimeMillis();
            scheduleAutoTapForPendingCommand();
        } else if (check < 5) {
            handler.postDelayed(() -> confirmTikTokForeground(check + 1), 900L);
        }
    }

    /** Hides the floating marker when Client presses EXIT or Admin forces it offline. */
    public void hideOverlay() {
        if (scheduledAutoTap != null) handler.removeCallbacks(scheduledAutoTap);
        scheduledAutoTap = null;
        scheduledCommandId = "";
        removeOverlay();
    }

    private void createOverlay() {
        if (windowManager == null || marker != null) return;
        marker = new TextView(this);
        marker.setText("1");
        marker.setTextSize(16);
        marker.setTypeface(null, android.graphics.Typeface.BOLD);
        marker.setTextColor(Color.WHITE);
        marker.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xEFFF7900);
        circle.setStroke(dp(2), Color.WHITE);
        marker.setBackground(circle);
        marker.setElevation(dp(8));
        marker.setContentDescription("TikLink Auto One-Tap. Geser di mode edit. Tap otomatis saat TikTok dibuka dari perintah Admin.");
        marker.setOnTouchListener(this::handleMarkerTouch);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        markerParams = new WindowManager.LayoutParams(dp(48), dp(48), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        markerParams.gravity = Gravity.TOP | Gravity.START;

        android.content.SharedPreferences prefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        float fx = prefs.getFloat("x_fraction", 0.50f);
        float fy = prefs.getFloat("y_fraction", 0.45f);
        int[] size = screenSize();
        markerParams.x = Math.round(fx * Math.max(0, size[0] - dp(48)));
        markerParams.y = Math.round(fy * Math.max(0, size[1] - dp(48)));
        applyTouchMode();
        try {
            windowManager.addView(marker, markerParams);
        } catch (Exception e) {
            marker = null;
            markerParams = null;
        }
    }

    private boolean handleMarkerTouch(View view, MotionEvent event) {
        boolean locked = getSharedPreferences("tiklink_click", MODE_PRIVATE)
                .getBoolean("locked", false);
        if (locked) return true; // Locked marker is not touchable; taps pass through to TikTok.

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                downWindowX = markerParams.x;
                downWindowY = markerParams.y;
                moved = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (Math.abs(dx) > dp(3) || Math.abs(dy) > dp(3)) moved = true;
                if (moved) {
                    int[] size = screenSize();
                    markerParams.x = clamp(downWindowX + Math.round(dx), 0,
                            Math.max(0, size[0] - dp(48)));
                    markerParams.y = clamp(downWindowY + Math.round(dy), 0,
                            Math.max(0, size[1] - dp(48)));
                    try { windowManager.updateViewLayout(marker, markerParams); }
                    catch (Exception ignored) { }
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (moved) savePosition();
                return true;
            default:
                return true;
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        String packageName = event.getPackageName().toString();
        long now = System.currentTimeMillis();
        if (isTikTokPackage(packageName)) {
            lastTikTokEventAt = now;
            scheduleAutoTapForPendingCommand();
        } else if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Remember a later app switch so a stale TikTok event cannot trigger a tap
            // after the user has already left TikTok.
            lastNonTikTokWindowEventAt = now;
        }
    }

    /** Schedule once per command, only after a TikTok window event is received. */
    private void scheduleAutoTapForPendingCommand() {
        android.content.SharedPreferences prefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        if (!prefs.getBoolean("overlay_enabled", true)
                || !prefs.getBoolean("locked", false)) return;
        String commandId = prefs.getString("pending_click_id", "");
        String batchId = prefs.getString("pending_click_batch_id", "");
        String lastClicked = prefs.getString("last_click_command_id", "");
        if (commandId.isEmpty() || commandId.equals(lastClicked)
                || commandId.equals(scheduledCommandId) || gestureInProgress) return;

        scheduledCommandId = commandId;
        if (scheduledAutoTap != null) handler.removeCallbacks(scheduledAutoTap);
        scheduledAutoTap = () -> attemptAutoTap(commandId, batchId, 0);
        handler.postDelayed(scheduledAutoTap, AUTO_TAP_DELAY_MS);
    }

    private void attemptAutoTap(String commandId, String batchId, int attempt) {
        android.content.SharedPreferences prefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        String pendingId = prefs.getString("pending_click_id", "");
        if (!commandId.equals(pendingId)
                || !prefs.getBoolean("overlay_enabled", true)
                || !prefs.getBoolean("locked", false)) {
            scheduledCommandId = "";
            scheduledAutoTap = null;
            return;
        }
        if (gestureInProgress || marker == null || markerParams == null) {
            retryOrFail(commandId, batchId, attempt, "Floating Click belum siap.");
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        long now = System.currentTimeMillis();
        boolean tiktokForeground = root != null && root.getPackageName() != null
                && isTikTokPackage(root.getPackageName().toString());
        // On some Android/OEM versions getRootInActiveWindow() is null or reports
        // the overlay host even though Accessibility just delivered a TikTok window
        // event. Accept that recent event as a foreground signal unless a newer
        // non-TikTok window transition has happened.
        boolean recentTikTokWindowEvent = lastTikTokEventAt > lastNonTikTokWindowEventAt
                && now - lastTikTokEventAt <= 10000L;
        if (!tiktokForeground && !recentTikTokWindowEvent) {
            retryOrFail(commandId, batchId, attempt,
                    "TikTok tidak terdeteksi sebagai jendela aktif. Pastikan halaman LIVE tetap terbuka.");
            return;
        }
        dispatchOneTap(commandId, batchId, attempt);
    }

    private void dispatchOneTap(String commandId, String batchId, int attempt) {
        float[] point = getTargetPoint();
        Path path = new Path();
        path.moveTo(point[0], point[1]);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 100))
                .build();

        gestureInProgress = true;
        applyTouchMode();
        boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription description) {
                gestureInProgress = false;
                android.content.SharedPreferences prefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
                prefs.edit().putString("last_click_command_id", commandId)
                        .putString("last_click_result", "CLICKED")
                        .remove("pending_click_id")
                        .remove("pending_click_batch_id")
                        .remove("auto_tap_attempt_id")
                        .remove("auto_tap_attempt_count")
                        .putLong("last_click_at", System.currentTimeMillis()).apply();
                scheduledCommandId = "";
                scheduledAutoTap = null;
                applyTouchMode();
                sendClickResult(commandId, batchId, "CLICKED");
                Toast.makeText(FloatingClickAccessibilityService.this,
                        "TikLink Auto One-Tap berhasil.", Toast.LENGTH_SHORT).show();
            }

            @Override public void onCancelled(GestureDescription description) {
                gestureInProgress = false;
                retryOrFail(commandId, batchId, attempt, "Android membatalkan tap.");
            }
        }, handler);
        if (!accepted) {
            gestureInProgress = false;
            retryOrFail(commandId, batchId, attempt, "Android tidak menerima perintah tap.");
        }
    }

    private void retryOrFail(String commandId, String batchId, int attempt, String reason) {
        if (attempt + 1 < MAX_AUTO_TAP_ATTEMPTS) {
            scheduledAutoTap = () -> attemptAutoTap(commandId, batchId, attempt + 1);
            handler.postDelayed(scheduledAutoTap, RETRY_DELAY_MS);
            return;
        }
        scheduledCommandId = "";
        scheduledAutoTap = null;
        getSharedPreferences("tiklink_click", MODE_PRIVATE).edit()
                .putString("last_click_result", "FAILED").apply();
        sendClickResult(commandId, batchId, "FAILED");
        Toast.makeText(this, "Auto One-Tap gagal: " + reason, Toast.LENGTH_LONG).show();
    }

    private void savePosition() {
        int[] size = screenSize();
        float fx = markerParams.x / (float) Math.max(1, size[0] - dp(48));
        float fy = markerParams.y / (float) Math.max(1, size[1] - dp(48));
        getSharedPreferences("tiklink_click", MODE_PRIVATE).edit()
                .putFloat("x_fraction", clamp01(fx))
                .putFloat("y_fraction", clamp01(fy))
                .apply();
    }

    private void applyTouchMode() {
        if (marker == null || markerParams == null || windowManager == null) return;
        boolean locked = getSharedPreferences("tiklink_click", MODE_PRIVATE)
                .getBoolean("locked", false);
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (locked || gestureInProgress) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        markerParams.flags = flags;
        markerParams.alpha = gestureInProgress ? 0.60f : 0.95f;
        try { windowManager.updateViewLayout(marker, markerParams); }
        catch (Exception ignored) { }
    }

    private void sendClickResult(String commandId, String batchId, String result) {
        android.content.Intent done = new android.content.Intent("com.tiklink.client.CLICK_COMPLETED");
        done.setPackage(getPackageName());
        done.putExtra("commandId", commandId);
        done.putExtra("batchId", batchId == null ? "" : batchId);
        done.putExtra("result", result);
        sendBroadcast(done);
    }

    private void removeOverlay() {
        if (marker != null && windowManager != null) {
            try { windowManager.removeView(marker); } catch (Exception ignored) { }
        }
        marker = null;
        markerParams = null;
    }

    private float[] getTargetPoint() {
        if (marker != null && marker.getWindowToken() != null) {
            int[] location = new int[2];
            marker.getLocationOnScreen(location);
            return new float[]{location[0] + marker.getWidth() / 2f,
                    location[1] + marker.getHeight() / 2f};
        }
        int[] size = screenSize();
        android.content.SharedPreferences prefs = getSharedPreferences("tiklink_click", MODE_PRIVATE);
        float fx = prefs.getFloat("x_fraction", 0.50f);
        float fy = prefs.getFloat("y_fraction", 0.45f);
        return new float[]{fx * size[0], fy * size[1]};
    }

    private boolean isTikTokPackage(String packageName) {
        return TIKTOK_PACKAGE.equals(packageName) || TIKTOK_LITE_PACKAGE.equals(packageName)
                || packageName.startsWith("com.ss.android.ugc.trill");
    }

    private int[] screenSize() {
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        return new int[]{metrics.widthPixels, metrics.heightPixels};
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
    private float clamp01(float value) { return Math.max(0f, Math.min(1f, value)); }

    @Override public void onInterrupt() { }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        removeOverlay();
        if (instance == this) instance = null;
        super.onDestroy();
    }
}
