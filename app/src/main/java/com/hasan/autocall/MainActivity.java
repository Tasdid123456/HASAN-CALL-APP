package com.hasan.autocall;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 07. MainActivity.java
 * HASAN AUTO CALL - 4 Isolated Messenger Desktop Login Boxes
 * Sound System: 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 (Always-On Core + All-Frames Mixer + ZIP Mic Packs + Native LoudnessEnhancer)
 */
public class MainActivity extends AppCompatActivity {

    private static final int PERMISSION_REQUEST_CODE = 1001;
    private static final String MESSENGER_URL = "https://www.messenger.com/";
    private static final String SYNC_API_URL = "https://hasan-auto-call-997.ai.studio/api/devices";
    private static final boolean LICENSE_GATE_ENABLED = true;
    private static final int BOX_COUNT = 4;

    private final WebView[] webViews = new WebView[BOX_COUNT];
    private final CookieManager[] boxCookieManagers = new CookieManager[BOX_COUNT];
    private final boolean[] speakerStates = new boolean[]{true, true, true, true};
    private final boolean[] desktopStates = new boolean[]{true, true, true, true};
    private final int[] zoomLevels = new int[]{100, 100, 100, 100};

    private HasanMickBoostEngine hasanMickEngine;
    private HasanMickMicHub hasanMickMicHub;
    private HasanMickInjector mickInjector;
    private ZipPackManager zipPackManager;
    private MessengerBridge bridge;
    private MediaPlayer zipAudioPlayer;
    private TextView animatedTitle;
    private TextView tvMickBoost;
    private Button btnZipPacks;

    private final Handler titleHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService statusExecutor = Executors.newSingleThreadExecutor();
    private float gradientShift = 0f;
    private ActivityResultLauncher<Intent> zipPickerLauncher;
    private String deviceId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);

        String rawId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        deviceId = (rawId != null && !rawId.isEmpty())
            ? ("DEV-" + rawId.toUpperCase())
            : ("DEV-" + Build.MODEL.replaceAll("[^A-Za-z0-9]", ""));

        animatedTitle = findViewById(R.id.tvAnimatedTitle);
        tvMickBoost = findViewById(R.id.tvHasanMickLabel);
        btnZipPacks = findViewById(R.id.btnZipPacks);
        startTitleColorAnimation();

        hasanMickEngine = new HasanMickBoostEngine(this, 1800);
        hasanMickMicHub = new HasanMickMicHub(webViews, 6.0f);
        zipPackManager = new ZipPackManager(this);
        mickInjector = new HasanMickInjector(this);
        mickInjector.setZipPackManager(zipPackManager);
        bridge = new MessengerBridge(webViews, mickInjector, hasanMickEngine);

        zipPickerLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                    importZipUri(result.getData().getData());
                }
            }
        );

        requestRequiredPermissions();
        initWebViews();
        bindMasterControls();
        bindBoxControls();
        updateZipButtonLabel();

        if (LICENSE_GATE_ENABLED) {
            titleHandler.postDelayed(adminRevokeCheckRunnable, 2000L);
        }
    }

    private final Runnable adminRevokeCheckRunnable = new Runnable() {
        @Override
        public void run() {
            checkAdminRevocationQuietly();
            titleHandler.postDelayed(this, 20000L);
        }
    };

    /**
     * Checks ONLY for an explicit Admin OFF/block command.
     * Never turns off on offline, timeout, server error, or missing timer.
     * If the server restarted and returns 404, quietly re-registers this phone
     * so it stays visible in the Admin App without shutting down locally.
     */
    private void checkAdminRevocationQuietly() {
        if (!LICENSE_GATE_ENABLED || deviceId == null) return;
        statusExecutor.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(SYNC_API_URL + "/status/" + deviceId).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                int code = conn.getResponseCode();
                if (code == 404) {
                    conn.disconnect();
                    reRegisterDeviceQuietly();
                    return;
                }
                if (code != 200) {
                    conn.disconnect();
                    return;
                }
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                conn.disconnect();
                JSONObject resp = new JSONObject(sb.toString());
                String status = resp.optString("status", "");
                String mode = resp.optString("accessMode", "");
                if ("blocked".equals(status) || "all_time_off".equals(mode)) {
                    SharedPreferences prefs = getSharedPreferences("hasan_license_prefs", MODE_PRIVATE);
                    prefs.edit().putBoolean("approved_permanent", false).apply();
                    runOnUiThread(() -> {
                        Intent lock = new Intent(MainActivity.this, LicenseGateActivity.class);
                        lock.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        startActivity(lock);
                        finish();
                    });
                }
            } catch (Exception ignored) {
                // Stay permanently ON when offline or server is unreachable
            }
        });
    }

    private void reRegisterDeviceQuietly() {
        try {
            JSONObject body = new JSONObject();
            body.put("id", deviceId);
            body.put("deviceName", Build.MANUFACTURER + " " + Build.MODEL);
            body.put("androidVersion", "Android " + Build.VERSION.RELEASE);
            body.put("appVersion", "1.0.0");
            HttpURLConnection conn = (HttpURLConnection) new URL(SYNC_API_URL + "/register").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(8000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
            conn.disconnect();
        } catch (Exception ignored) {}
    }

    private void requestRequiredPermissions() {
        String[] perms = new String[]{
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA,
            Manifest.permission.MODIFY_AUDIO_SETTINGS
        };
        boolean needsRequest = false;
        for (String p : perms) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                needsRequest = true;
                break;
            }
        }
        if (needsRequest) {
            ActivityCompat.requestPermissions(this, perms, PERMISSION_REQUEST_CODE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE) {
            hasanMickEngine.enableHighLoudnessCommunicationMode();
        }
    }

    private void startTitleColorAnimation() {
        final int[] colors = new int[]{
            Color.parseColor("#38BDF8"),
            Color.parseColor("#A855F7"),
            Color.parseColor("#F43F5E"),
            Color.parseColor("#FBBF24"),
            Color.parseColor("#34D399"),
            Color.parseColor("#38BDF8")
        };
        final Matrix matrix = new Matrix();
        animatedTitle.post(() -> {
            float width = Math.max(animatedTitle.getWidth(), 480f);
            final LinearGradient gradient = new LinearGradient(
                0f, 0f, width, 0f, colors, null, Shader.TileMode.REPEAT
            );
            animatedTitle.getPaint().setShader(gradient);
            titleHandler.post(new Runnable() {
                @Override
                public void run() {
                    gradientShift += 12f;
                    matrix.setTranslate(gradientShift, 0f);
                    gradient.setLocalMatrix(matrix);
                    animatedTitle.invalidate();
                    titleHandler.postDelayed(this, 40L);
                }
            });
        });
    }

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
    private void initWebViews() {
        int[] ids = new int[]{
            R.id.webViewBox1, R.id.webViewBox2, R.id.webViewBox3, R.id.webViewBox4
        };
        int[] urlIds = new int[]{
            R.id.etUrl1, R.id.etUrl2, R.id.etUrl3, R.id.etUrl4
        };

        boolean supportsMultiProfile = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);

        for (int i = 0; i < BOX_COUNT; i++) {
            final int index = i;
            WebView wv = findViewById(ids[i]);
            EditText urlBar = findViewById(urlIds[i]);
            webViews[i] = wv;

            wv.setFocusable(true);
            wv.setFocusableInTouchMode(true);
            wv.setOnTouchListener((v, event) -> {
                if (event.getAction() == MotionEvent.ACTION_DOWN || event.getAction() == MotionEvent.ACTION_UP) {
                    if (!v.hasFocus()) v.requestFocus(View.FOCUS_DOWN);
                }
                return false;
            });

            CookieManager boxCookieManager;
            String profileName = null;
            if (supportsMultiProfile) {
                profileName = "hasan_profile_box_" + (i + 1);
                Profile profile = ProfileStore.getInstance().getOrCreateProfile(profileName);
                WebViewCompat.setProfile(wv, profileName);
                boxCookieManager = profile.getCookieManager();
            } else {
                boxCookieManager = CookieManager.getInstance();
            }
            boxCookieManager.setAcceptCookie(true);
            boxCookieManager.setAcceptThirdPartyCookies(wv, true);
            boxCookieManagers[i] = boxCookieManager;

            SharedPreferences prefs = getSharedPreferences("hasan_box_prefs", MODE_PRIVATE);
            desktopStates[i] = prefs.getBoolean("desk_box_" + (i + 1), true);

            DesktopWebViewFactory.configure(
                wv,
                index + 1,
                profileName,
                boxCookieManager,
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                () -> desktopStates[index],
                mickInjector,
                hasanMickEngine,
                hasanMickMicHub,
                true,
                url -> runOnUiThread(() -> urlBar.setText(url))
            );
            wv.loadUrl(MESSENGER_URL);

            urlBar.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    String target = urlBar.getText().toString().trim();
                    if (!target.startsWith("http")) target = "https://" + target;
                    wv.loadUrl(target);
                    return true;
                }
                return false;
            });
        }
    }

    private void bindMasterControls() {
        Button btnAllCall = findViewById(R.id.btnAllCall);
        Button btnAllEnd = findViewById(R.id.btnAllEnd);
        SeekBar sbMickBoost = findViewById(R.id.sbHasanMickBoost);

        btnAllCall.setOnClickListener(v -> {
            hasanMickEngine.enableHighLoudnessCommunicationMode();
            hasanMickEngine.setSpeakerphone(true);
            hasanMickMicHub.startBroadcast();
            applyZipPacksToAllBoxes();
            bridge.joinAllBoxes();
            Toast.makeText(this, "ALL CALL + HASAN MICK + ZIP Active", Toast.LENGTH_SHORT).show();
        });

        btnAllEnd.setOnClickListener(v -> {
            bridge.endAllBoxes();
            hasanMickMicHub.stopBroadcast();
            stopZipAudio();
            Toast.makeText(this, "CALL END sent to all 4 boxes", Toast.LENGTH_SHORT).show();
        });

        if (btnZipPacks != null) {
            btnZipPacks.setOnClickListener(v -> showZipPacksDialog());
        }

        sbMickBoost.setMax(110); // 1.0x to 12.0x
        sbMickBoost.setProgress((int) ((6.0f - 1.0f) * 10f));
        sbMickBoost.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float gain = 1.0f + (progress / 10f);
                tvMickBoost.setText(String.format("𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞: %.1fx", gain));
                hasanMickEngine.applyLoudnessTargetMb(Math.round(gain * 220f));
                hasanMickMicHub.setGainMultiplier(gain);
                bridge.setGlobalMickGain(gain);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
    }

    private void updateZipButtonLabel() {
        if (btnZipPacks == null || zipPackManager == null) return;
        int active = zipPackManager.getActiveCount();
        btnZipPacks.setText(active > 0 ? ("ZIP (" + active + ")") : "ZIP");
        btnZipPacks.setBackgroundColor(Color.parseColor(active > 0 ? "#0D9488" : "#0284C7"));
    }

    private void openZipFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
            "application/zip",
            "application/x-zip-compressed",
            "application/octet-stream",
            "*/*"
        });
        zipPickerLauncher.launch(intent);
    }

    private void importZipUri(final Uri uri) {
        Toast.makeText(this, "Importing ZIP file...", Toast.LENGTH_SHORT).show();
        statusExecutor.execute(() -> {
            try {
                ZipPackManager.ZipPack pack = zipPackManager.importZip(uri);
                runOnUiThread(() -> {
                    updateZipButtonLabel();
                    applyZipPacksToAllBoxes();
                    Toast.makeText(
                        this,
                        "Imported " + pack.displayName + " (" + pack.jsCount + " JS, " + pack.audioCount + " Audio)",
                        Toast.LENGTH_LONG
                    ).show();
                    showZipPacksDialog();
                });
            } catch (Exception e) {
                runOnUiThread(() ->
                    Toast.makeText(this, "ZIP error: " + e.getMessage(), Toast.LENGTH_LONG).show()
                );
            }
        });
    }

    private void applyZipPacksToAllBoxes() {
        for (int i = 0; i < BOX_COUNT; i++) {
            WebView wv = webViews[i];
            if (wv != null) {
                mickInjector.injectHasanMick(wv, i + 1);
            }
        }
    }

    private void playZipAudio(String absPath) {
        try {
            stopZipAudio();
            hasanMickEngine.enableHighLoudnessCommunicationMode();
            zipAudioPlayer = new MediaPlayer();
            zipAudioPlayer.setAudioAttributes(
                new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            );
            zipAudioPlayer.setDataSource(absPath);
            zipAudioPlayer.setLooping(true);
            zipAudioPlayer.prepare();
            zipAudioPlayer.start();
            Toast.makeText(this, "Playing ZIP audio in call loop", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Audio play failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void stopZipAudio() {
        if (zipAudioPlayer != null) {
            try {
                if (zipAudioPlayer.isPlaying()) zipAudioPlayer.stop();
                zipAudioPlayer.release();
            } catch (Exception ignored) {}
            zipAudioPlayer = null;
        }
    }

    private void showZipPacksDialog() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0B1120"));
        root.setPadding(36, 28, 36, 28);

        Button uploadBtn = makeFlatDialogBtn("+ Upload Any ZIP / Mic Pack", "#0284C7", v -> openZipFilePicker());
        root.addView(uploadBtn);

        TextView hint = new TextView(this);
        hint.setText("Any .zip is saved here. Mic .js scripts auto-inject into all 4 call boxes; audio files can loop during calls.");
        hint.setTextColor(Color.parseColor("#94A3B8"));
        hint.setTextSize(11f);
        hint.setPadding(0, 12, 0, 14);
        root.addView(hint);

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);

        final AlertDialog[] holder = new AlertDialog[1];
        List<ZipPackManager.ZipPack> packs = zipPackManager.getPacks();
        if (packs.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No ZIP packs uploaded yet.");
            empty.setTextColor(Color.parseColor("#64748B"));
            empty.setPadding(0, 20, 0, 20);
            empty.setGravity(Gravity.CENTER);
            list.addView(empty);
        } else {
            for (final ZipPackManager.ZipPack p : packs) {
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundColor(Color.parseColor("#111827"));
                card.setPadding(22, 18, 22, 18);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                );
                clp.setMargins(0, 0, 0, 12);
                card.setLayoutParams(clp);

                TextView name = new TextView(this);
                name.setText(p.displayName + (p.enabled ? "  [ON]" : "  [OFF]"));
                name.setTextColor(p.enabled ? Color.parseColor("#34D399") : Color.parseColor("#94A3B8"));
                name.setTextSize(13f);
                card.addView(name);

                TextView meta = new TextView(this);
                meta.setText(p.fileCount + " files · " + p.jsCount + " JS · " + p.audioCount + " Audio");
                meta.setTextColor(Color.parseColor("#94A3B8"));
                meta.setTextSize(11f);
                meta.setPadding(0, 4, 0, 10);
                card.addView(meta);

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);

                row.addView(makeCompactBtn(p.enabled ? "ON" : "OFF", p.enabled ? "#16A34A" : "#475569", v -> {
                    zipPackManager.setEnabled(p.id, !p.enabled);
                    updateZipButtonLabel();
                    applyZipPacksToAllBoxes();
                    if (holder[0] != null) holder[0].dismiss();
                    showZipPacksDialog();
                }));

                row.addView(makeCompactBtn("APPLY", "#0284C7", v -> {
                    applyZipPacksToAllBoxes();
                    Toast.makeText(this, "Applied active ZIP packs to all 4 boxes", Toast.LENGTH_SHORT).show();
                }));

                if (p.audioCount > 0 && p.firstAudioPath != null) {
                    row.addView(makeCompactBtn("PLAY", "#D97706", v -> playZipAudio(p.firstAudioPath)));
                }

                row.addView(makeCompactBtn("DEL", "#DC2626", v -> {
                    zipPackManager.deletePack(p.id);
                    updateZipButtonLabel();
                    if (holder[0] != null) holder[0].dismiss();
                    showZipPacksDialog();
                }));

                card.addView(row);
                list.addView(card);
            }
        }

        if (zipAudioPlayer != null) {
            root.addView(makeFlatDialogBtn("Stop Looping Audio", "#7C2D12", v -> {
                stopZipAudio();
                Toast.makeText(this, "ZIP audio stopped", Toast.LENGTH_SHORT).show();
            }));
        }

        root.addView(scroll, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 520
        ));

        holder[0] = new AlertDialog.Builder(this)
            .setTitle("ZIP & Mic Pack Manager")
            .setView(root)
            .setNegativeButton("Close", null)
            .create();
        holder[0].show();
    }

    private Button makeFlatDialogBtn(String label, String colorHex, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.parseColor(colorHex));
        b.setIncludeFontPadding(false);
        b.setPadding(20, 14, 20, 14);
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(0, 0, 0, 8);
        b.setLayoutParams(lp);
        return b;
    }

    private Button makeCompactBtn(String label, String colorHex, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(10f);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.parseColor(colorHex));
        b.setIncludeFontPadding(false);
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setPadding(18, 10, 18, 10);
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(0, 0, 10, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void bindBoxControls() {
        int[] loginIds = new int[]{R.id.btnLogin1, R.id.btnLogin2, R.id.btnLogin3, R.id.btnLogin4};
        int[] backIds = new int[]{R.id.btnBack1, R.id.btnBack2, R.id.btnBack3, R.id.btnBack4};
        int[] fwdIds = new int[]{R.id.btnFwd1, R.id.btnFwd2, R.id.btnFwd3, R.id.btnFwd4};
        int[] reloadIds = new int[]{R.id.btnReload1, R.id.btnReload2, R.id.btnReload3, R.id.btnReload4};
        int[] deskIds = new int[]{R.id.btnDesk1, R.id.btnDesk2, R.id.btnDesk3, R.id.btnDesk4};
        int[] zMinusIds = new int[]{R.id.btnZoomOut1, R.id.btnZoomOut2, R.id.btnZoomOut3, R.id.btnZoomOut4};
        int[] zTextIds = new int[]{R.id.tvZoom1, R.id.tvZoom2, R.id.tvZoom3, R.id.tvZoom4};
        int[] zPlusIds = new int[]{R.id.btnZoomIn1, R.id.btnZoomIn2, R.id.btnZoomIn3, R.id.btnZoomIn4};
        int[] callIds = new int[]{R.id.btnCall1, R.id.btnCall2, R.id.btnCall3, R.id.btnCall4};
        int[] endIds = new int[]{R.id.btnEnd1, R.id.btnEnd2, R.id.btnEnd3, R.id.btnEnd4};
        int[] spkIds = new int[]{R.id.btnSpeaker1, R.id.btnSpeaker2, R.id.btnSpeaker3, R.id.btnSpeaker4};

        for (int i = 0; i < BOX_COUNT; i++) {
            final int idx = i;
            WebView wv = webViews[idx];
            Button loginBtn = findViewById(loginIds[idx]);
            Button backBtn = findViewById(backIds[idx]);
            Button fwdBtn = findViewById(fwdIds[idx]);
            Button reloadBtn = findViewById(reloadIds[idx]);
            Button deskBtn = findViewById(deskIds[idx]);
            Button zMinus = findViewById(zMinusIds[idx]);
            TextView zLabel = findViewById(zTextIds[idx]);
            Button zPlus = findViewById(zPlusIds[idx]);
            Button callBtn = findViewById(callIds[idx]);
            Button endBtn = findViewById(endIds[idx]);
            Button spkBtn = findViewById(spkIds[idx]);

            loginBtn.setOnClickListener(v -> wv.loadUrl(MESSENGER_URL));
            backBtn.setOnClickListener(v -> { if (wv.canGoBack()) wv.goBack(); });
            fwdBtn.setOnClickListener(v -> { if (wv.canGoForward()) wv.goForward(); });
            reloadBtn.setOnClickListener(v -> wv.reload());

            boolean initDesk = desktopStates[idx];
            deskBtn.setText(initDesk ? "DESK ON" : "DESK OFF");
            deskBtn.setBackgroundColor(Color.parseColor(initDesk ? "#16A34A" : "#475569"));

            deskBtn.setOnClickListener(v -> {
                desktopStates[idx] = !desktopStates[idx];
                boolean isDesk = desktopStates[idx];
                getSharedPreferences("hasan_box_prefs", MODE_PRIVATE)
                    .edit()
                    .putBoolean("desk_box_" + (idx + 1), isDesk)
                    .apply();

                wv.getSettings().setUserAgentString(isDesk ? "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36" : null);
                wv.getSettings().setUseWideViewPort(isDesk);
                wv.getSettings().setLoadWithOverviewMode(isDesk);
                wv.setInitialScale(0);

                deskBtn.setText(isDesk ? "DESK ON" : "DESK OFF");
                deskBtn.setBackgroundColor(Color.parseColor(isDesk ? "#16A34A" : "#475569"));
                Toast.makeText(
                    this,
                    "ID " + (idx + 1) + (isDesk ? ": Desktop Site ON" : ": Desktop Site OFF (Mobile)"),
                    Toast.LENGTH_SHORT
                ).show();
                wv.reload();
            });

            zMinus.setOnClickListener(v -> {
                zoomLevels[idx] = Math.max(50, zoomLevels[idx] - 10);
                zLabel.setText(zoomLevels[idx] + "%");
                wv.getSettings().setTextZoom(zoomLevels[idx]);
            });

            zPlus.setOnClickListener(v -> {
                zoomLevels[idx] = Math.min(150, zoomLevels[idx] + 10);
                zLabel.setText(zoomLevels[idx] + "%");
                wv.getSettings().setTextZoom(zoomLevels[idx]);
            });

            callBtn.setOnClickListener(v -> {
                hasanMickEngine.enableHighLoudnessCommunicationMode();
                hasanMickMicHub.startBroadcast();
                applyZipPacksToAllBoxes();
                bridge.joinSingleBox(idx);
            });

            endBtn.setOnClickListener(v -> bridge.endSingleBox(idx));

            spkBtn.setOnClickListener(v -> {
                speakerStates[idx] = !speakerStates[idx];
                boolean on = speakerStates[idx];
                spkBtn.setText(on ? "SPK" : "MUTE");
                spkBtn.setBackgroundColor(Color.parseColor(on ? "#0D9488" : "#475569"));
                bridge.setBoxSpeaker(idx, on);
                hasanMickEngine.syncGlobalSpeaker(speakerStates);
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hasanMickEngine.enableHighLoudnessCommunicationMode();
        for (WebView wv : webViews) if (wv != null) wv.onResume();
    }

    @Override
    protected void onPause() {
        for (CookieManager cm : boxCookieManagers) {
            if (cm != null) cm.flush();
        }
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        titleHandler.removeCallbacksAndMessages(null);
        statusExecutor.shutdownNow();
        stopZipAudio();
        if (hasanMickMicHub != null) hasanMickMicHub.release();
        hasanMickEngine.release();
        for (WebView wv : webViews) if (wv != null) wv.destroy();
        super.onDestroy();
    }
}
