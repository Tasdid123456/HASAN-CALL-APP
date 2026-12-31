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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 20. AdminMainActivity.java
 * 𝗔𝗨𝗧𝗢 𝗖𝗔𝗟𝗟 𝗔𝗗𝗠𝗜𝗡 𝗛𝗔𝗦𝗔𝗡 — Shared App Icon: https://myalor-hawa.shop/uploads/1798540766_file_00000000868492119e224f6a2953e4f2.png
 * Remembers admin login permanently, shows ONLY real phones running 𝗛𝗔𝗦𝗔𝗡 𝗔𝗨𝗧𝗢 𝗖𝗔𝗟𝗟,
 * and approves devices permanently (Always ON until Admin explicitly turns OFF).
 */
public class AdminMainActivity extends AppCompatActivity {

    public static final String SYNC_ORIGIN = "https://hasan-auto-call-997.ai.studio";
    public static final String SYNC_API_URL = "https://hasan-auto-call-997.ai.studio/api/devices";
    private static final String PREF_AUTH = "hasan_admin_auth";
    private static final String KEY_TOKEN = "session_token";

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
        renderDevices();

        SharedPreferences prefs = getSharedPreferences(PREF_AUTH, MODE_PRIVATE);
        String savedToken = prefs.getString(KEY_TOKEN, null);
        if (savedToken != null && !savedToken.trim().isEmpty()) {
            sessionToken = savedToken;
            tvSummary.setText("Saved login active · Syncing live phones...");
            fetchDevicesFromServer();
        } else {
            checkAuthStatusAndPrompt();
        }

        findViewById(R.id.btnAdminApproveAll).setOnClickListener(v -> {
            if (!ensureLoggedIn()) return;
            runAdminMutation("POST", SYNC_API_URL + "/approve-all", "{}", "All pending phones approved (Always ON)");
        });

        findViewById(R.id.btnAdminAllOn).setOnClickListener(v -> {
            if (!ensureLoggedIn()) return;
            runAdminMutation("POST", SYNC_API_URL + "/bulk", "{\"mode\":\"all_time_on\"}", "All phones set to Always ON");
        });

        findViewById(R.id.btnAdminAllOff).setOnClickListener(v -> {
            if (!ensureLoggedIn()) return;
            runAdminMutation("POST", SYNC_API_URL + "/bulk", "{\"mode\":\"all_time_off\"}", "All phones turned OFF");
        });

        findViewById(R.id.btnAdminLogout).setOnClickListener(v -> logoutAdmin());

        tvSummary.setOnClickListener(v -> {
            if (sessionToken == null || sessionToken.isEmpty()) checkAuthStatusAndPrompt();
            else fetchDevicesFromServer();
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
                if (changed) renderDevices();
                handler.postDelayed(this, 1000L);
            }
        }, 1000L);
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
        devices.clear();
        renderDevices();
        if (token != null && !token.isEmpty()) {
            executor.execute(() -> {
                try {
                    sendRequest("POST", SYNC_ORIGIN + "/api/admin/auth/logout", "{}", token);
                } catch (Exception ignored) {}
            });
        }
        Toast.makeText(this, "Signed out", Toast.LENGTH_SHORT).show();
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
        tvSummary.setText("Checking server login status...");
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
                    fetchDevicesFromServer();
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

    private void fetchDevicesFromServer() {
        final String token = sessionToken;
        if (token == null) return;
        executor.execute(() -> {
            try {
                String resp = sendRequest("GET", SYNC_API_URL, null, token);
                applyServerDeviceList(resp);
            } catch (Exception e) {
                if ("Session expired".equals(e.getMessage())) {
                    handler.post(() -> checkAuthStatusAndPrompt());
                } else {
                    handler.post(() -> {
                        tvSummary.setText("Offline / Retry · Tap to refresh (" + devices.size() + " cached)");
                        Toast.makeText(this, "Sync failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                    });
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
                applyServerDeviceList(resp);
                handler.post(() -> Toast.makeText(this, successMsg, Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                if ("Session expired".equals(e.getMessage())) {
                    handler.post(() -> checkAuthStatusAndPrompt());
                } else {
                    handler.post(() -> Toast.makeText(this, "Action failed: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                }
            }
        });
    }

    private void applyServerDeviceList(String jsonResp) throws Exception {
        JSONObject root = new JSONObject(jsonResp);
        JSONArray arr = root.getJSONArray("devices");
        final List<DeviceRecord> next = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.getJSONObject(i);
            next.add(new DeviceRecord(
                obj.getString("id"),
                obj.optString("deviceName", obj.getString("id")),
                obj.optString("status", "pending"),
                obj.optString("accessMode", "all_time_off"),
                obj.optLong("remainingSeconds", 0L)
            ));
        }
        handler.post(() -> {
            devices.clear();
            devices.addAll(next);
            renderDevices();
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

    private void renderDevices() {
        int pending = 0, active = 0;
        for (DeviceRecord d : devices) {
            if ("pending".equals(d.status)) pending++;
            if ("active".equals(d.status)) active++;
        }
        tvSummary.setText("Real Phones: " + devices.size() + " · Pending: " + pending + " · ON: " + active + " (Tap to Refresh)");

        listContainer.removeAllViews();
        if (devices.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No real phones registered yet.\n\nInstall & open the Main App on a phone to see it appear here automatically. No random or fake phones are listed.");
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
                actions.addView(makeBtn("APPROVE", "#16A34A", v ->
                    runAdminMutation("POST", SYNC_API_URL + "/" + d.id + "/approve", "{}", d.name + " approved permanently")));
            }
            actions.addView(makeBtn("ON", "#059669", v ->
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"all_time_on\"}", d.name + " set Always ON")));
            actions.addView(makeBtn("OFF", "#DC2626", v ->
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"all_time_off\"}", d.name + " turned OFF")));
            actions.addView(makeBtn("TIME", "#0284C7", v -> showDeviceControlDialog(d)));
            actions.addView(makeBtn("DEL", "#475569", v ->
                runAdminMutation("DELETE", SYNC_API_URL + "/" + d.id, null, d.name + " removed")));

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
                int mins = 10;
                try { mins = Math.max(10, Integer.parseInt(input.getText().toString().trim())); } catch (Exception ignored) {}
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"set_duration\",\"minutes\":" + mins + "}", "Timer set: " + mins + " min");
            })
            .setNeutralButton("Always ON", (dialog, which) ->
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"all_time_on\"}", d.name + " set Always ON"))
            .setNegativeButton("Turn OFF", (dialog, which) ->
                runAdminMutation("PATCH", SYNC_API_URL + "/" + d.id, "{\"action\":\"all_time_off\"}", d.name + " turned OFF"))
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
