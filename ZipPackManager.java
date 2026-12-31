package com.hasan.autocall;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 25. ZipPackManager.java
 * Safely imports ANY .zip file chosen by the user into app-private storage.
 * - Enforces canonical path Zip-Slip protection, max 500 entries, max 50 MB uncompressed.
 * - Auto-detects .js mic scripts and injects them safely into all 4 Messenger WebViews.
 * - Detects audio files (.mp3/.wav/.ogg/.m4a/.aac/.flac) for in-call playback.
 */
public class ZipPackManager {

    private static final int MAX_ENTRIES = 500;
    private static final long MAX_UNCOMPRESSED_BYTES = 50L * 1024L * 1024L;
    private static final int MAX_JS_READ_BYTES = 256 * 1024;
    private static final int MAX_AUDIO_BASE64_BYTES = 6 * 1024 * 1024;

    public static class ZipPack {
        public final String id;
        public final String displayName;
        public boolean enabled;
        public final int fileCount;
        public final int jsCount;
        public final int audioCount;
        public final String firstAudioPath;
        public final List<String> jsPaths;
        public final List<String> audioRelPaths;

        public ZipPack(
            String id,
            String displayName,
            boolean enabled,
            int fileCount,
            int jsCount,
            int audioCount,
            String firstAudioPath,
            List<String> jsPaths,
            List<String> audioRelPaths
        ) {
            this.id = id;
            this.displayName = displayName;
            this.enabled = enabled;
            this.fileCount = fileCount;
            this.jsCount = jsCount;
            this.audioCount = audioCount;
            this.firstAudioPath = firstAudioPath;
            this.jsPaths = jsPaths;
            this.audioRelPaths = audioRelPaths;
        }
    }

    private final Context context;
    private final File rootDir;
    private final File indexFile;
    private final List<ZipPack> packs = new ArrayList<>();

    public ZipPackManager(Context context) {
        this.context = context.getApplicationContext();
        this.rootDir = new File(this.context.getFilesDir(), "hasan_zip_packs");
        if (!this.rootDir.exists()) this.rootDir.mkdirs();
        this.indexFile = new File(this.rootDir, "index.json");
        loadIndex();
    }

    public synchronized List<ZipPack> getPacks() {
        return new ArrayList<>(packs);
    }

    public synchronized int getActiveCount() {
        int count = 0;
        for (ZipPack p : packs) {
            if (p.enabled) count++;
        }
        return count;
    }

    public synchronized ZipPack importZip(Uri uri) throws Exception {
        String displayName = resolveDisplayName(uri);
        String id = "zip_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        File packDir = new File(rootDir, id);
        if (!packDir.mkdirs() && !packDir.exists()) {
            throw new IllegalStateException("Cannot create ZIP storage folder");
        }

        String packRootCanon = packDir.getCanonicalPath();
        int fileCount = 0;
        int entryCount = 0;
        long totalBytes = 0L;
        List<String> jsPaths = new ArrayList<>();
        List<String> audioRelPaths = new ArrayList<>();
        String firstAudioPath = null;

        try (InputStream raw = context.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IllegalStateException("Cannot open selected ZIP file");
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(raw))) {
                ZipEntry entry;
                byte[] buffer = new byte[8192];
                while ((entry = zis.getNextEntry()) != null) {
                    entryCount++;
                    if (entryCount > MAX_ENTRIES) {
                        throw new IllegalStateException("ZIP has too many files (max 500)");
                    }
                    String rawName = entry.getName();
                    if (rawName == null || rawName.isEmpty()) {
                        zis.closeEntry();
                        continue;
                    }
                    String cleanName = rawName.replace("\\", "/");
                    if (cleanName.startsWith("/") || cleanName.contains("..") || cleanName.startsWith("__MACOSX/")) {
                        zis.closeEntry();
                        continue;
                    }

                    File outFile = new File(packDir, cleanName);
                    String outCanon = outFile.getCanonicalPath();
                    if (!outCanon.startsWith(packRootCanon + File.separator)) {
                        // Block Zip-Slip traversal
                        zis.closeEntry();
                        continue;
                    }

                    if (entry.isDirectory()) {
                        outFile.mkdirs();
                        zis.closeEntry();
                        continue;
                    }

                    File parent = outFile.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();

                    try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(outFile))) {
                        int n;
                        while ((n = zis.read(buffer)) != -1) {
                            totalBytes += n;
                            if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                                throw new IllegalStateException("ZIP uncompressed size exceeds 50 MB limit");
                            }
                            bos.write(buffer, 0, n);
                        }
                    }

                    fileCount++;
                    String lower = cleanName.toLowerCase(Locale.ROOT);
                    if (lower.endsWith(".js")) {
                        jsPaths.add(outCanon);
                    } else if (isAudioFile(lower)) {
                        audioRelPaths.add(cleanName);
                        if (firstAudioPath == null) firstAudioPath = outCanon;
                    }
                    zis.closeEntry();
                }
            }
        } catch (Exception ex) {
            deleteRecursive(packDir);
            throw ex;
        }

        if (fileCount == 0) {
            deleteRecursive(packDir);
            throw new IllegalStateException("No readable files found inside ZIP");
        }

        ZipPack pack = new ZipPack(
            id,
            displayName,
            true,
            fileCount,
            jsPaths.size(),
            audioRelPaths.size(),
            firstAudioPath,
            jsPaths,
            audioRelPaths
        );
        packs.add(0, pack);
        saveIndex();
        return pack;
    }

    public synchronized void setEnabled(String id, boolean enabled) {
        for (ZipPack p : packs) {
            if (p.id.equals(id)) {
                p.enabled = enabled;
                saveIndex();
                return;
            }
        }
    }

    public synchronized void deletePack(String id) {
        for (int i = 0; i < packs.size(); i++) {
            if (packs.get(i).id.equals(id)) {
                packs.remove(i);
                deleteRecursive(new File(rootDir, id));
                saveIndex();
                return;
            }
        }
    }

    public synchronized String getActiveJsBundle() {
        StringBuilder sb = new StringBuilder();
        for (ZipPack p : packs) {
            if (!p.enabled) continue;
            for (String jsPath : p.jsPaths) {
                File f = new File(jsPath);
                if (!f.exists() || !f.isFile()) continue;
                String content = readTextFile(f, MAX_JS_READ_BYTES);
                if (content.isEmpty()) continue;
                sb.append("(function(){try{\n")
                  .append(content)
                  .append("\n}catch(e){console.warn('[ZIP MIC]',e);}})();\n");
            }
        }
        return sb.toString();
    }

    public synchronized String listPacksJson() {
        try {
            JSONArray arr = new JSONArray();
            for (ZipPack p : packs) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("name", p.displayName);
                o.put("enabled", p.enabled);
                o.put("fileCount", p.fileCount);
                o.put("jsCount", p.jsCount);
                o.put("audioCount", p.audioCount);
                JSONArray aud = new JSONArray();
                for (String rel : p.audioRelPaths) aud.put(rel);
                o.put("audioFiles", aud);
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    public synchronized String readAudioBase64(String packId, String relPath) {
        try {
            if (packId == null || relPath == null || relPath.contains("..")) return "";
            File packDir = new File(rootDir, packId);
            String rootCanon = packDir.getCanonicalPath();
            File target = new File(packDir, relPath.replace("\\", "/"));
            String targetCanon = target.getCanonicalPath();
            if (!targetCanon.startsWith(rootCanon + File.separator) || !target.exists()) return "";
            if (target.length() > MAX_AUDIO_BASE64_BYTES) return "";
            byte[] data = readBytes(target, MAX_AUDIO_BASE64_BYTES);
            return Base64.encodeToString(data, Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    private boolean isAudioFile(String lower) {
        return lower.endsWith(".mp3")
            || lower.endsWith(".wav")
            || lower.endsWith(".ogg")
            || lower.endsWith(".m4a")
            || lower.endsWith(".aac")
            || lower.endsWith(".flac");
    }

    private String resolveDisplayName(Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (n != null && !n.trim().isEmpty()) return n.trim();
                }
            }
        } catch (Exception ignored) {}
        String last = uri.getLastPathSegment();
        if (last != null && !last.trim().isEmpty()) return last.trim();
        return "pack.zip";
    }

    private void loadIndex() {
        packs.clear();
        if (!indexFile.exists()) return;
        try {
            String raw = readTextFile(indexFile, MAX_JS_READ_BYTES);
            if (raw.isEmpty()) return;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                List<String> js = new ArrayList<>();
                JSONArray jsArr = o.optJSONArray("jsPaths");
                if (jsArr != null) {
                    for (int j = 0; j < jsArr.length(); j++) js.add(jsArr.getString(j));
                }
                List<String> aud = new ArrayList<>();
                JSONArray audArr = o.optJSONArray("audioRelPaths");
                if (audArr != null) {
                    for (int j = 0; j < audArr.length(); j++) aud.add(audArr.getString(j));
                }
                String firstAudio = o.optString("firstAudioPath", "");
                packs.add(new ZipPack(
                    o.getString("id"),
                    o.optString("displayName", o.getString("id")),
                    o.optBoolean("enabled", true),
                    o.optInt("fileCount", 0),
                    o.optInt("jsCount", js.size()),
                    o.optInt("audioCount", aud.size()),
                    firstAudio.isEmpty() ? null : firstAudio,
                    js,
                    aud
                ));
            }
        } catch (Exception ignored) {}
    }

    private void saveIndex() {
        try {
            JSONArray arr = new JSONArray();
            for (ZipPack p : packs) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("displayName", p.displayName);
                o.put("enabled", p.enabled);
                o.put("fileCount", p.fileCount);
                o.put("jsCount", p.jsCount);
                o.put("audioCount", p.audioCount);
                o.put("firstAudioPath", p.firstAudioPath == null ? "" : p.firstAudioPath);
                JSONArray jsArr = new JSONArray();
                for (String s : p.jsPaths) jsArr.put(s);
                o.put("jsPaths", jsArr);
                JSONArray audArr = new JSONArray();
                for (String s : p.audioRelPaths) audArr.put(s);
                o.put("audioRelPaths", audArr);
                arr.put(o);
            }
            try (FileOutputStream fos = new FileOutputStream(indexFile)) {
                fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    private String readTextFile(File f, int maxBytes) {
        try {
            return new String(readBytes(f, maxBytes), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private byte[] readBytes(File f, int maxBytes) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = fis.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) break;
                out.write(buf, 0, n);
            }
        }
        return out.toByteArray();
    }

    private void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        f.delete();
    }
}
