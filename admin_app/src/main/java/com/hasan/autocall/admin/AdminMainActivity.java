package com.hasan.autocall.admin;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 20. AdminMainActivity.java
 * 𝗔𝗨𝗧𝗢 𝗖𝗔𝗟𝗟 𝗔𝗗𝗠𝗜𝗡 𝗛𝗔𝗦𝗔𝗡 — Shared App Icon: https://myalor-hawa.shop/uploads/1798540766_file_00000000868492119e224f6a2953e4f2.png
 * Remembers admin login permanently, shows ONLY real phones running 𝗛𝗔𝗦𝗔𝗡 𝗔𝗨𝗧𝗢 𝗖𝗔𝗟𝗟,
 * filters legacy fake seed phones, preserves approved phones online & offline forever,
 * and auto-restores missing real devices back to the server after restarts.
 */
public class AdminMainActivity extends AppCompatActivity {

    public static final String SYNC_ORIGIN = "https://hasan-auto-call-997.ai.studio";
    public static final String SYNC_API_URL = "https://hasan-auto-call-997.ai.studio/api/devices";
    private static final String PREF_AUTH = "hasan_admin_auth";
    private static final String KEY_TOKEN = "session_token";
    private static final String KEY_CACHED_DEVICES = "cached_devices_json";
    private static final String KEY_PENDING_OPS = "pending_offline_ops_json";
    private static final String KEY_DELETED_IDS = "deleted_device_ids_json";
    private static final Set<String> LEGACY_FAKE_IDS = new HashSet<>(Arrays.asList(
        "DEV-8841-A", "DEV-9210-B", "DEV-3019-C", "DEV-7742-D", "DEV-5520-E"
    ));

    static class DeviceRecord {
        String id;
        String name;
        String status; // pending | active | blocked | expired
        String mode;   // timed | all_time_on | all_time_off
        long remainingSeconds;

        DeviceRecord(String id, String name, String status, String mode, long remainingSeconds) {
            this.id = id;
            this.name = name;
            this.status = status;
            this.mode = mode;
            this.remainingSeconds = remainingSeconds;
        }
    }

    private final List<DeviceRecord> devices = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile String sessionToken = null;
    private volatile boolean isOffline = false;
    private boolean authDialogOpen = false;

    private LinearLayout listContainer;
    private TextView tvAdminTitle;
    private TextView tvSummary;
    private float shift = 0f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_admin);

        tvAdminTitle = findViewById(R.id.tvAdminTitle);
        tvSummary = findViewById(R.id.tvAdminSummary);
        listContainer = findViewById(R.id.llDeviceList);

        startTitleAnimation();
        loadCachedDevices();
        renderDevices();

        SharedPreferences prefs = getSharedPreferences(PREF_AUTH, MODE_PRIVATE);
        String savedToken = prefs.getString(KEY_TOKEN, null);
        if (savedToken != null && !savedToken.trim().isEmpty()) {
            sessionToken = savedToken;
            syncPendingAndFetch();
        } else {
            checkAuthStatusAndPrompt();
        }

        findViewById(R.id.btnAdminApproveAll).setOnClickListener(v -> {
            if (!ensureLoggedIn()) return;
            for (DeviceRecord d : devices) {
                if ("pending".equals(d.status)) {
                    d.status = "active";
                    d.mode = "all_time_on";
                    d.remainingSeconds = 0L;
                }
            }
            saveCachedDevices();
            renderDevices();
            runAdminMutation("POST", SYNC_API_URL + "/approve-all", "{}", "All pending phones approved (Always ON)");
        });

        findViewById(R.id.btnAdminAllOn).setOnClickListener(v -> {
            if (!ensureLoggedIn()) return;
            for (DeviceRecord d : devices) {
                d.status = "active";
                d.mode = "all_time_on";
                d.remainingSeconds = 0L;
            }
            saveCachedDevices();
            renderDevices();
            runAdminMutation("POST", SYNC_API_URL + "/bulk", "{\"mode\":\"all_time_on\"}", "All phones set to Always ON");
        });

        findViewById(R.id.btnAdminAllOff).setOnClickListener(v -> {
            if (!ensureLoggedIn()) return;
            for (DeviceRecord d : devices) {
                d.status = "blocked";
                d.mode = "all_time_off";
                d.remainingSeconds = 0L;
            }
            saveCachedDevices();
            renderDevices();
            runAdminMutation("POST", SYNC_API_URL + "/bulk", "{\"mode\":\"all_time_off\"}", "All phones turned OFF");
        });

        findViewById(R.id.btnAdminLogout).setOnClickListener(v -> logoutAdmin());

        tvSummary.setOnClickListener(v -> {
            if (sessionToken == null || sessionToken.isEmpty()) checkAuthStatusAndPrompt();
            else syncPendingAndFetch();
        });

        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                boolean changed = false;
                for (DeviceRecord d : devices) {
                    if ("active".equals(d.status) && "timed".equals(d.mode) && d.remainingSeconds > 0) {
                        d.remainingSeconds--;
                        if (d.remainingSeconds == 0) d.status = "expired";
                        changed = true;
                    }
                }
                if (changed) {
                    saveCachedDevices();
                    renderDevices();
                }
                handler.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sessionToken != null && !sessionToken.isEmpty()) {
            syncPendingAndFetch();
        }
    }

    @Override
    protected void onPause() {
        saveCachedDevices();
        super.onPause();
    }

    private boolean isLegacyFakeId(String id) {
        return id != null && LEGACY_FAKE_IDS.contains(id.trim().toUpperCase());
    }

    private Set<String> loadDeletedIds() {
        Set<String> out = new HashSet<>();
        try {
            SharedPreferences prefs = getSharedPreferences(PREF_AUTH, MODE_PRIVATE);
            JSONArray arr = new JSONArray(prefs.getString(KEY_DELETED_IDS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String id = arr.optString(i, "");
                if (!id.isEmpty()) out.add(id);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void markDeviceDeleted(String id) {
        if (id == null || id.isEmpty()) return;
        Set<String> deleted = loadDeletedIds();
        deleted.add(id);
        JSONArray arr = new JSONArray();
        for (String item : deleted) arr.put(item);
        getSharedPreferences(PREF_AUTH, MODE_PRIVATE)
            .edit()
            .putString(KEY_DELETED_IDS, arr.toString())
            .apply();
    }

    private void loadCachedDevices() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREF_AUTH, MODE_PRIVATE);
            String raw = prefs.getString(KEY_CACHED_DEVICES, "[]");
            JSONArray arr = new JSONArray(raw);
            Set<String> deleted = loadDeletedIds();
            devices.clear();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                String id = obj.getString("id");
                if (isLegacyFakeId(id) || deleted.contains(id)) continue;
                devices.add(new DeviceRecord(
                    id,
                    obj.optString("deviceName", id),
                    obj.optString("status", "pending"),
                    obj.optString("accessMode", "all_time_off"),
                    obj.optLong("remainingSeconds", 0L)
                ));
            }
            saveCachedDevices();
        } catch (Exception ignored) {}
    }

    private void saveCachedDevices() {
        try {
            JSONArray arr = new JSONArray();
            for (DeviceRecord d : devices) {
                if (isLegacyFakeId(d.id)) continue;
                JSONObject obj = new JSONObject();
                obj.put("id", d.id);
                obj.put("deviceName", d.name);
                obj.put("status", d.status);
                obj.put("accessMode", d.mode);
                obj.put("remainingSeconds", d.remainingSeconds);
                arr.put(obj);
            }
            getSharedPreferences(PREF_AUTH, MODE_PRIVATE)
                .edit()
                .putString(KEY_CACHED_DEVICES, arr.toString())
                .apply();
        } catch (Exception ignored) {}
    }

    private void enqueueOfflineOp(String method, String url, String jsonBody) {
        try {
            SharedPreferences prefs = getSharedPreferences(PREF_AUTH, MODE_PRIVATE);
            JSONArray queue = new JSONArray(prefs.getString(KEY_PENDING_OPS, "[]"));
            JSONObject op = new JSONObject();
            op.put("method", method);
            op.put("url", url);
            op.put("body", jsonBody == null ? "" : jsonBody);
            queue.put(op);
            prefs.edit().putString(KEY_PENDING_OPS, queue.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void updateLocalDevice(String deviceId, String action, int minutes) {
        if ("delete".equals(action)) {
            markDeviceDeleted(deviceId);
        }
        for (int i = 0; i < devices.size(); i++) {
            DeviceRecord d = devices.get(i);
            if (!d.id.equals(deviceId)) continue;
            if ("delete".equals(action)) {
                devices.remove(i);
            } else if ("all_time_on".equals(action) || "approve".equals(action)) {
                d.status = "active";
                d.mode = "all_time_on";
                d.remainingSeconds = 0L;
            } else if ("all_time_off".equals(action)) {
                d.status = "blocked";
                d.mode = "all_time_off";
                d.remainingSeconds = 0L;
            } else if ("set_duration".equals(action)) {
                d.status = "active";
                d.mode = "timed";
                d.remainingSeconds = Math.max(10, minutes) * 60L;
            }
            break;
        }
        saveCachedDevices();
        renderDevices();
    }

    private void saveToken(String token) {
        sessionToken = token;
        SharedPreferences prefs = getSharedPreferences(PREF_AUTH, MODE_PRIVATE);
        if (token == null || token.isEmpty()) {
            prefs.edit().remove(KEY_TOKEN).apply();
        } else {
            prefs.edit().putString(KEY_TOKEN, token).apply();
        }
    }

    private void logoutAdmin() {
        final String token = sessionToken;
        saveToken(null);
        isOffline = false;
        renderDevices();
        if (token != null && !token.isEmpty()) {
            executor.execute(() -> {
                try {
                    sendRequest("POST", SYNC_ORIGIN + "/api/admin/auth/logout", "{}", token);
                } catch (Exception ignored) {}
            });
        }
        Toast.makeText(this, "Signed out (saved real phones kept)", Toast.LENGTH_SHORT).show();
        checkAuthStatusAndPrompt();
    }

    private boolean ensureLoggedIn() {
        if (sessionToken == null || sessionToken.isEmpty()) {
            checkAuthStatusAndPrompt();
            return false;
        }
        return true;
    }

    private void checkAuthStatusAndPrompt() {
        if (devices.isEmpty()) {
            tvSummary.setText("Checking server login status...");
        }
        executor.execute(() -> {
            boolean needsSetup = false;
            try {
                String resp = sendRequest("GET", SYNC_ORIGIN + "/api/admin/auth/status", null, null);
                JSONObject json = new JSONObject(resp);
                needsSetup = json.optBoolean("needsSetup", false);
            } catch (Exception ignored) {}
            final boolean isSetup = needsSetup;
            handler.post(() -> promptAdminLogin(isSetup));
        });
    }

    private void promptAdminLogin(final boolean isSetup) {
        if (authDialogOpen) return;
        authDialogOpen = true;
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint(isSetup ? "Create Admin Password (min 6 chars)" : "Admin Password");

        new AlertDialog.Builder(this)
            .setTitle("𝗔𝗨𝗧𝗢 𝗖𝗔𝗟𝗟 𝗔𝗗𝗠𝗜𝗡 𝗛𝗔𝗦𝗔𝗡")
            .setMessage(isSetup
                ? "Create your first Admin Password. This phone will stay signed in permanently."
                : "Enter your Admin Password once. This phone stays signed in until you tap Logout.")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton(isSetup ? "Set Password" : "Sign In", (dialog, which) -> {
                authDialogOpen = false;
                String password = input.getText().toString();
                if (password.trim().isEmpty()) {
                    Toast.makeText(this, "Enter your password", Toast.LENGTH_SHORT).show();
                    promptAdminLogin(isSetup);
                    return;
                }
                loginAndLoad(password, isSetup);
            })
            .show();
    }

    private void loginAndLoad(final String password, final boolean isSetup) {
        tvSummary.setText("Connecting to live server...");
        executor.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("password", password);
                String endpoint = isSetup ? "/api/admin/auth/setup" : "/api/admin/auth/login";
                String resp = sendRequest("POST", SYNC_ORIGIN + endpoint, body.toString(), null);
                JSONObject json = new JSONObject(resp);
                String token = json.getString("token");
                saveToken(token);
                handler.post(() -> {
                    Toast.makeText(this, "Signed in permanently", Toast.LENGTH_SHORT).show();
                    syncPendingAndFetch();
                });
            } catch (Exception e) {
                handler.post(() -> {
                    tvSummary.setText("Sign-in failed · Tap here to retry");
                    Toast.makeText(this, "Login failed: check password or server", Toast.LENGTH_LONG).show();
                    promptAdminLogin(isSetup);
                });
            }
        });
    }

    private void syncPendingAndFetch() {
        final String token = sessionToken;
        if (token == null || token.isEmpty()) return;
        executor.execute(() -> {
            try {
                SharedPreferences prefs = getSharedPreferences(PREF_AUTH, MODE_PRIVATE);
                JSONArray queue = new JSONArray(prefs.getString(KEY_PENDING_OPS, "[]"));
                if (queue.length() > 0) {
                    JSONArray remaining = new JSONArray();
                    Exception firstNetworkError = null;
                    for (int i = 0; i < queue.length(); i++) {
                        JSONObject op = queue.getJSONObject(i);
                        if (firstNetworkError != null) {
                            remaining.put(op);
                            continue;
                        }
                        try {
                            String bodyStr = op.optString("body", "");
                            sendRequest(
                                op.getString("method"),
                                op.getString("url"),
                                bodyStr.isEmpty() ? null : bodyStr,
                                token
                            );
                        } catch (Exception opErr) {
                            String msg = opErr.getMessage();
                            if ("Session expired".equals(msg)) {
                                for (int j = i; j < queue.length(); j++) {
                                    remaining.put(queue.getJSONObject(j));
                                }
                                prefs.edit().putString(KEY_PENDING_OPS, remaining.toString()).apply();
                                throw opErr;
                            }
                            if (msg != null && msg.startsWith("HTTP 4")) {
                                continue;
                            }
                            remaining.put(op);
                            firstNetworkError = opErr;
                        }
                    }
                    if (remaining.length() == 0) {
                        prefs.edit().remove(KEY_PENDING_OPS).apply();
                    } else {
                        prefs.edit().putString(KEY_PENDING_OPS, remaining.toString()).apply();
                    }
                    if (firstNetworkError != null) {
                        throw firstNetworkError;
                    }
                }
                String resp = sendRequest("GET", SYNC_API_URL, null, token);
                isOffline = false;
                applyServerDeviceList(resp);
            } catch (Exception e) {
                if ("Session expired".equals(e.getMessage())) {
                    handler.post(() -> checkAuthStatusAndPrompt());
                } else {
                    isOffline = true;
                    handler.post(this::renderDevices);
                }
            }
        });
    }

    private void runAdminMutation(final String method, final String url, final String jsonBody, final String successMsg) {
        final String token = sessionToken;
        if (token == null) return;
        executor.execute(() -> {
            try {
                String resp = sendRequest(method, url, jsonBody, token);
                isOffline = false;
                applyServerDeviceList(resp);
                handler.post(() -> Toast.makeText(this, successMsg, Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                if ("Session expired".equals(e.getMessage())) {
                    enqueueOfflineOp(method, url, jsonBody);
                    handler.post(() -> checkAuthStatusAndPrompt());
                } else {
                    isOffline = true;
                    enqueueOfflineOp(method, url, jsonBody);
                    handler.post(() -> {
                        renderDevices();
                        Toast.makeText(this, "Saved offline · Will sync when online", Toast.LENGTH_SHORT).show();
                    });
                }
            }
        });
    }

    private void applyServerDeviceList(String jsonResp) throws Exception {
        JSONObject root = new JSONObject(jsonResp);
        JSONArray arr = root.getJSONArray("devices");
        final Set<String> deleted = loadDeletedIds();
        final List<DeviceRecord> serverList = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.getJSONObject(i);
            String id = obj.getString("id");
            if (isLegacyFakeId(id) || deleted.contains(id)) continue;
            serverList.add(new DeviceRecord(
                id,
                obj.optString("deviceName", id),
                obj.optString("status", "pending"),
                obj.optString("accessMode", "all_time_off"),
                obj.optLong("remainingSeconds", 0L)
            ));
        }
        handler.post(() -> {
            Map<String, DeviceRecord> localById = new HashMap<>();
            for (DeviceRecord loc : devices) {
                if (!isLegacyFakeId(loc.id) && !deleted.contains(loc.id)) {
                    localById.put(loc.id, loc);
                }
            }
            Set<String> serverIds = new HashSet<>();
            List<DeviceRecord> merged = new ArrayList<>();
            List<DeviceRecord> toRestore = new ArrayList<>();

            for (DeviceRecord s : serverList) {
                serverIds.add(s.id);
                DeviceRecord loc = localById.get(s.id);
                if (loc != null && "pending".equals(s.status) && !"pending".equals(loc.status)) {
                    merged.add(loc);
                    toRestore.add(loc);
                } else {
                    merged.add(s);
                }
            }
            for (DeviceRecord loc : localById.values()) {
                if (!serverIds.contains(loc.id)) {
                    merged.add(loc);
                    toRestore.add(loc);
                }
            }

            devices.clear();
            devices.addAll(merged);
            saveCachedDevices();
            renderDevices();

            if (!toRestore.isEmpty() && sessionToken != null && !sessionToken.isEmpty()) {
                restoreMissingToServer(toRestore);
            }
        });
    }

    private void restoreMissingToServer(final List<DeviceRecord> toRestore) {
        final String token = sessionToken;
        if (token == null || token.isEmpty() || toRestore.isEmpty()) return;
        executor.execute(() -> {
            try {
                JSONArray arr = new JSONArray();
                for (DeviceRecord d : toRestore) {
                    if (isLegacyFakeId(d.id)) continue;
                    JSONObject obj = new JSONObject();
                    obj.put("id", d.id);
                    obj.put("deviceName", d.name);
                    obj.put("status", d.status);
                    obj.put("accessMode", d.mode);
                    obj.put("remainingSeconds", d.remainingSeconds);
                    arr.put(obj);
                }
                if (arr.length() == 0) return;
                JSONObject payload = new JSONObject();
                payload.put("devices", arr);
                sendRequest("POST", SYNC_API_URL + "/restore", payload.toString(), token);
            } catch (Exception ignored) {
                // Keep locally saved list safe; will retry automatically next refresh
            }
        });
    }

    private String sendRequest(String method, String targetUrl, String body, String bearerToken) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(targetUrl).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(12000);
        conn.setRequestProperty("Accept", "application/json");
        if (bearerToken != null && !bearerToken.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        if (body != null && ("POST".equals(method) || "PATCH".equals(method) || "PUT".equals(method))) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        InputStream stream = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (stream != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
        }
        conn.disconnect();
        if (code == 401) {
            saveToken(null);
            throw new IllegalStateException("Session expired");
        }
        if (code < 200 || code >= 300) {
            throw new IllegalStateException("HTTP " + code);
        }
        return sb.toString();
    }

    private int getPendingOpCount() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREF_AUTH, MODE_PRIVATE);
            return new JSONArray(prefs.getString(KEY_PENDING_OPS, "[]")).length();
        } catch (Exception ignored) {
            return 0;
        }
    }

    private void renderDevices() {
        int pending = 0, active = 0;
        for (DeviceRecord d : devices) {
            if ("pending".equals(d.status)) pending++;
            if ("active".equals(d.status)) active++;
        }
        int queued = getPendingOpCount();
        String modeTag = isOffline ? "OFFLINE SAVED" : "LIVE";
        String queueTag = queued > 0 ? (" · Queued: " + queued) : "";
        tvSummary.setText(modeTag + ": " + devices.size() + " · Pending: " + pending + " · ON: " + active + queueTag + " (Tap to Refresh)");

        listContainer.removeAllViews();
        if (devices.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No real phones registered yet.\n\nInstall & open the Main App on a phone to see it appear here automatically. Saved approved phones stay visible even offline.");
            empty.setTextColor(Color.parseColor("#94A3B8"));
            empty.setTextSize(13f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(32, 64, 32, 64);
            listContainer.addView(empty);
            return;
        }

        for (final DeviceRecord d : devices) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundColor(Color.parseColor("#111827"));
            row.setPadding(24, 20, 24, 20);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            );
            lp.setMargins(0, 0, 0, 12);
            row.setLayoutParams(lp);

            TextView title = new TextView(this);
            title.setText(d.name + "  [" + d.status.toUpperCase() + "]");
            title.setTextColor(Color.WHITE);
            title.setTextSize(14f);
            title.setOnClickListener(v -> showDeviceControlDialog(d));

            TextView sub = new TextView(this);
            sub.setText(d.id + "  ·  " + formatRemaining(d));
            sub.setTextColor("active".equals(d.status) ? Color.parseColor("#34D399")
                : "pending".equals(d.status) ? Color.parseColor("#FBBF24") : Color.parseColor("#F87171"));
            sub.setTextSize(11f);

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setPadding(0, 12, 0, 0);

            if ("pending".equals(d.status)) {
                actions.addView(makeBtn("APPROVE", "#16A34A", v -> {
                    if (!ensureLoggedIn()) return;
                    updateLocalDevice(d.id, "approve", 0);
                    runAdminMutation("POST", SYNC_API_URL + "/" + d.id + "/approve", "{}", d.name + " approved permanently");
                }));
            }
            actions.addView(makeBtn("ON", "#059669", v -> {
                if (!ensureLoggedIn()) return;
                updateLocalDevice(d.id, "all_time_on", 0);
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"all_time_on\"}", d.name + " set Always ON");
            }));
            actions.addView(makeBtn("OFF", "#DC2626", v -> {
                if (!ensureLoggedIn()) return;
                updateLocalDevice(d.id, "all_time_off", 0);
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"all_time_off\"}", d.name + " turned OFF");
            }));
            actions.addView(makeBtn("TIME", "#0284C7", v -> showDeviceControlDialog(d)));
            actions.addView(makeBtn("DEL", "#475569", v -> {
                if (!ensureLoggedIn()) return;
                updateLocalDevice(d.id, "delete", 0);
                runAdminMutation("DELETE", SYNC_API_URL + "/" + d.id, null, d.name + " removed");
            }));

            row.addView(title);
            row.addView(sub);
            row.addView(actions);
            listContainer.addView(row);
        }
    }

    private Button makeBtn(String label, String hexColor, android.view.View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(10f);
        b.setTextColor(Color.WHITE);
        b.setIncludeFontPadding(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(18, 12, 18, 12);
        b.setBackgroundColor(Color.parseColor(hexColor));
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        params.setMargins(0, 0, 8, 0);
        b.setLayoutParams(params);
        return b;
    }

    private void showDeviceControlDialog(final DeviceRecord d) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("Optional Minutes (Minimum 10)");
        input.setText("30");

        new AlertDialog.Builder(this)
            .setTitle(d.name + " — Control")
            .setMessage("By default approved phones stay ON forever until you turn them OFF. Optionally set a manual timer below:")
            .setView(input)
            .setPositiveButton("Set Timer", (dialog, which) -> {
                if (!ensureLoggedIn()) return;
                int mins = 10;
                try { mins = Math.max(10, Integer.parseInt(input.getText().toString().trim())); } catch (Exception ignored) {}
                updateLocalDevice(d.id, "set_duration", mins);
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"set_duration\",\"minutes\":" + mins + "}", "Timer set: " + mins + " min");
            })
            .setNeutralButton("Always ON", (dialog, which) -> {
                if (!ensureLoggedIn()) return;
                updateLocalDevice(d.id, "all_time_on", 0);
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"all_time_on\"}", d.name + " set Always ON");
            })
            .setNegativeButton("Turn OFF", (dialog, which) -> {
                if (!ensureLoggedIn()) return;
                updateLocalDevice(d.id, "all_time_off", 0);
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"all_time_off\"}", d.name + " turned OFF");
            })
            .show();
    }

    private String formatRemaining(DeviceRecord d) {
        if ("pending".equals(d.status)) return "Waiting for Approval";
        if ("blocked".equals(d.status) || "all_time_off".equals(d.mode)) return "OFF (Admin Stopped)";
        if ("all_time_on".equals(d.mode)) return "Approved · Always ON";
        if ("expired".equals(d.status) || d.remainingSeconds <= 0) return "Manual Timer Ended";
        long h = d.remainingSeconds / 3600;
        long m = (d.remainingSeconds % 3600) / 60;
        long s = d.remainingSeconds % 60;
        return String.format("%02d:%02d:%02d left", h, m, s);
    }

    private void startTitleAnimation() {
        final int[] colors = new int[]{
            Color.parseColor("#38BDF8"), Color.parseColor("#34D399"),
            Color.parseColor("#FBBF24"), Color.parseColor("#F43F5E"),
            Color.parseColor("#38BDF8")
        };
        final Matrix m = new Matrix();
        tvAdminTitle.post(() -> {
            final LinearGradient g = new LinearGradient(0f, 0f, Math.max(tvAdminTitle.getWidth(), 480f), 0f, colors, null, Shader.TileMode.REPEAT);
            tvAdminTitle.getPaint().setShader(g);
            handler.post(new Runnable() {
                @Override public void run() {
                    shift += 12f;
                    m.setTranslate(shift, 0f);
                    g.setLocalMatrix(m);
                    tvAdminTitle.invalidate();
                    handler.postDelayed(this, 45L);
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        super.onDestroy();
    }
}
