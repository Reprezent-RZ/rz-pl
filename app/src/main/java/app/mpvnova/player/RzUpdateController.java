package app.mpvnova.player;

import android.app.Activity;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import java.lang.ref.WeakReference;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

/** RZ-only updater shared by the home screen and playback activities. */
public final class RzUpdateController {
    private static final String REPO = "Reprezent-RZ/rz-pl";
    private static final String BASE = "https://github.com/" + REPO + "/releases/download/";
    private static final String CERT = "54b9c06e96abbd42d54c67cc7cc2c98d2395c75b4eeb55cf33d3d736b8d8edb2";
    private static final long MAX = 250L * 1024 * 1024;
    private static final int REQUEST_PERMISSION = 7310, REQUEST_INSTALL = 7311;
    private static final Pattern VERSION = Pattern.compile("v?([0-9]{1,6}(?:\\.[0-9]{1,6}){1,3})(?:-rz)?");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<RzUpdateController> active = new WeakReference<>(null);
    // Activity lifecycle and shared check arbitration always run on the main thread.
    private static boolean globalChecking;
    private static final String STATE = "rz_update_state_v1";
    private static final String LAST_CHECK = "last_check", CACHED = "cached_release";
    private static final String SNOOZE_TAG = "snooze_tag", SNOOZE_UNTIL = "snooze_until", SKIP_TAG = "skip_tag";
    private final Activity activity;
    private final SharedPreferences state;
    private final Host host;
    private boolean foreground, downloading, awaitingPermission, installing, hostDialogVisible;
    private boolean manualPending;
    private final Runnable retryPrompt = () -> maybePrompt(false);

    public interface Host {
        boolean mayPrompt();
        void dialogVisibilityChanged(boolean showing);
    }
    private volatile boolean destroyed, cancelDownload;
    private File readyApk;
    private AlertDialog prompt, progressDialog;
    private ProgressBar progress;

    private static final class Asset {
        final String tag, name, url, sha;
        final long size;
        Asset(String tag, String name, String url, String sha, long size) {
            this.tag = tag; this.name = name; this.url = url; this.sha = sha; this.size = size;
        }
    }

    public RzUpdateController(Activity activity) { this(activity, null); }

    public RzUpdateController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.state = activity.getApplicationContext().getSharedPreferences(STATE, Context.MODE_PRIVATE);
    }

    public void resume(boolean startup) {
        foreground = true;
        active = new WeakReference<>(this);
        if (!awaitingPermission && !installing && readyApk != null) installReady();
        check(false);
    }
    public void pause() {
        foreground = false;
        MAIN.removeCallbacks(retryPrompt);
        if (active.get() == this) active.clear();
        // Backgrounding isn't a user decision about this release.
        if (prompt != null) prompt.dismiss();
    }
    public void destroy() {
        pause();
        destroyed = true; cancelDownload = true;
        if (progressDialog != null) progressDialog.dismiss();
        // Never remove the APK while Android's package installer could still be reading it.
        if (!installing && !awaitingPermission && readyApk != null) readyApk.delete();
    }
    private boolean visible() {
        return foreground && !destroyed && !activity.isFinishing() && !activity.isDestroyed() && active.get() == this;
    }
    private void toast(int res) { if (visible()) Toast.makeText(activity, res, Toast.LENGTH_SHORT).show(); }
    private void post(Runnable action) { activity.runOnUiThread(() -> { if (!destroyed) action.run(); }); }

    private Asset cached() {
        try {
            JSONObject json = new JSONObject(state.getString(CACHED, ""));
            String tag = json.getString("tag"), name = json.getString("name"), url = json.getString("url"), sha = json.getString("sha");
            long size = json.getLong("size");
            String ver = version(tag);
            if (compareVersions(tag, BuildConfig.VERSION_NAME) <= 0 ||
                    size <= 0 || size > MAX || !sha.matches("[0-9a-fA-F]{64}") ||
                    !url.equals(BASE + tag + "/" + name)) return null;
            boolean compatible = name.equals("RZ-Player-" + ver + "-universal.apk");
            for (String abi : Build.SUPPORTED_ABIS) compatible |= name.equals("RZ-Player-" + ver + "-" + abi + ".apk");
            return compatible ? new Asset(tag, name, url, sha, size) : null;
        } catch (Exception ignored) { return null; }
    }

    private static void cache(SharedPreferences state, Asset release) {
        if (release == null) { state.edit().remove(CACHED).apply(); return; }
        try {
            state.edit().putString(CACHED, new JSONObject()
                    .put("tag", release.tag).put("name", release.name).put("url", release.url)
                    .put("sha", release.sha).put("size", release.size).toString()).apply();
        } catch (Exception ignored) { state.edit().remove(CACHED).apply(); }
    }

    public void check(boolean manual) {
        if (!visible() || downloading || installing || awaitingPermission || readyApk != null) {
            if (manual) toast(R.string.rz_update_checking);
            return;
        }
        if (prompt != null && prompt.isShowing()) return;
        long now = System.currentTimeMillis();
        if (globalChecking) {
            if (manual) { manualPending = true; toast(R.string.rz_update_checking); }
            return;
        }
        if (!manual && !RzUpdatePolicy.checkDue(now, state.getLong(LAST_CHECK, 0))) {
            maybePrompt(false);
            return;
        }
        globalChecking = true;
        manualPending = manual;
        android.util.Log.i("RzUpdate", "Checking GitHub release");
        if (manual) toast(R.string.rz_update_checking);
        final SharedPreferences sharedState = state;
        new Thread(() -> {
            Asset release = null;
            boolean succeeded = false;
            try { release = latest(); succeeded = true; } catch (Exception ignored) {}
            final Asset result = release;
            final boolean ok = succeeded;
            MAIN.post(() -> {
                globalChecking = false;
                if (ok) {
                    sharedState.edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply();
                    cache(sharedState, result);
                }
                android.util.Log.i("RzUpdate", "Check success=" + ok + ", release=" + (result == null ? "none" : result.tag));
                RzUpdateController current = active.get();
                if (current == null || !current.visible()) return;
                boolean requested = current.manualPending;
                current.manualPending = false;
                if (!ok) {
                    if (requested) current.toast(R.string.rz_update_failed_check);
                } else if (result == null) {
                    if (requested) current.toast(R.string.rz_update_current);
                } else current.maybePrompt(requested);
            });
        }, "rz-release-check").start();
    }

    private void defer(Asset a, long duration) {
        state.edit().putString(SNOOZE_TAG, a.tag).putLong(SNOOZE_UNTIL, System.currentTimeMillis() + duration).apply();
    }

    private void updateHostDialogState() {
        boolean showing = (prompt != null && prompt.isShowing()) ||
                (progressDialog != null && progressDialog.isShowing());
        if (host != null && showing != hostDialogVisible) {
            hostDialogVisible = showing;
            host.dialogVisibilityChanged(showing);
        }
    }

    private void maybePrompt(boolean manual) {
        MAIN.removeCallbacks(retryPrompt);
        if (!visible() || downloading || installing || awaitingPermission || readyApk != null || (prompt != null && prompt.isShowing())) return;
        Asset a = cached();
        if (a == null || (!manual && !RzUpdatePolicy.offerDue(a.tag, System.currentTimeMillis(),
                state.getString(SKIP_TAG, ""), state.getString(SNOOZE_TAG, ""), state.getLong(SNOOZE_UNTIL, 0)))) return;
        if (host != null && !host.mayPrompt()) {
            android.util.Log.d("RzUpdate", "Waiting for player UI");
            // Wait until playback has started and another player panel isn't on screen.
            MAIN.postDelayed(retryPrompt, 3000);
            return;
        }
        prompt = new AlertDialog.Builder(activity)
                .setTitle(R.string.rz_update_available)
                .setMessage(activity.getString(R.string.rz_update_offer, a.tag, String.format(Locale.ROOT, "%.1f", a.size / 1e6)))
                .setNegativeButton(R.string.rz_update_later, (d, w) -> defer(a, RzUpdatePolicy.DAY_MS))
                .setNeutralButton(R.string.rz_update_skip, (d, w) -> state.edit().putString(SKIP_TAG, a.tag).apply())
                .setPositiveButton(R.string.rz_update_install, (d, w) -> {
                    defer(a, RzUpdatePolicy.HOUR_MS);
                    download(a);
                })
                .setOnCancelListener(d -> defer(a, RzUpdatePolicy.DAY_MS))
                .create();
        prompt.setOnDismissListener(d -> { prompt = null; updateHostDialogState(); });
        prompt.show();
        android.util.Log.i("RzUpdate", "Showing update " + a.tag);
        updateHostDialogState();
        prompt.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
    }

    private static String version(String raw) throws IOException {
        java.util.regex.Matcher m = VERSION.matcher(raw);
        if (!m.matches()) throw new IOException("invalid release version");
        return m.group(1);
    }
    private static int compareVersions(String a, String b) throws IOException {
        String[] x = version(a).split("\\."), y = version(b).split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int l = i < x.length ? Integer.parseInt(x[i]) : 0;
            int r = i < y.length ? Integer.parseInt(y[i]) : 0;
            if (l != r) return Integer.compare(l, r);
        }
        return 0;
    }
    private static Asset latest() throws Exception {
        JSONObject release = new JSONObject(readText("https://api.github.com/repos/" + REPO + "/releases/latest", 1024 * 1024));
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) throw new IOException("nonpublic release");
        String tag = release.getString("tag_name"), ver = version(tag);
        if (compareVersions(tag, BuildConfig.VERSION_NAME) <= 0) return null;
        JSONArray assets = release.getJSONArray("assets");
        ArrayList<String> abis = new ArrayList<>(Arrays.asList(Build.SUPPORTED_ABIS)); abis.add("universal");
        for (String abi : abis) for (int i = 0; i < assets.length(); i++) {
            JSONObject o = assets.getJSONObject(i);
            String name = "RZ-Player-" + ver + "-" + abi + ".apk";
            if (!name.equals(o.optString("name"))) continue;
            long size = o.getLong("size"); String url = o.getString("browser_download_url");
            if (size <= 0 || size > MAX || !url.equals(BASE + tag + "/" + name)) throw new IOException("invalid asset");
            String digest = o.optString("digest", "");
            String sha = digest.startsWith("sha256:") ? digest.substring(7) : "";
            if (!sha.matches("[0-9a-fA-F]{64}")) {
                String manifest = readText(BASE + tag + "/SHA256SUMS.txt", 65536);
                for (String line : manifest.split("\\r?\\n")) {
                    String[] fields = line.trim().split("\\s+", 2);
                    if (fields.length == 2 && (fields[1].equals(name) || fields[1].equals("*" + name))) sha = fields[0];
                }
            }
            if (!sha.matches("[0-9a-fA-F]{64}")) throw new IOException("missing digest");
            return new Asset(tag, name, url, sha, size);
        }
        throw new IOException("no compatible asset");
    }

    private static boolean allowed(URL u) {
        String h = u.getHost();
        return "https".equals(u.getProtocol()) && u.getUserInfo() == null && (u.getPort() == -1 || u.getPort() == 443)
                && (h.equals("api.github.com") || h.equals("github.com") || h.equals("release-assets.githubusercontent.com")
                    || h.equals("objects.githubusercontent.com") || h.equals("github-releases.githubusercontent.com"));
    }
    private static HttpURLConnection connect(String s, int timeout) throws Exception {
        URL url = new URL(s);
        for (int i = 0; i < 6; i++) {
            if (!allowed(url)) throw new IOException("unexpected origin");
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false); c.setConnectTimeout(6000); c.setReadTimeout(timeout);
            c.setRequestProperty("User-Agent", "RZ-Player/" + BuildConfig.VERSION_NAME);
            c.setRequestProperty("Accept-Encoding", "identity");
            int response = c.getResponseCode();
            if (response == 301 || response == 302 || response == 303 || response == 307 || response == 308) {
                String location = c.getHeaderField("Location"); c.disconnect();
                if (location == null) throw new IOException("missing redirect");
                url = new URL(url, location); continue;
            }
            if (response != 200) { c.disconnect(); throw new IOException("HTTP " + response); }
            return c;
        }
        throw new IOException("redirect limit");
    }
    private static String readText(String url, int max) throws Exception {
        HttpURLConnection c = connect(url, 8000);
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) != -1) { if (out.size() + n > max) throw new IOException("metadata size"); out.write(buf, 0, n); }
            return out.toString("UTF-8");
        } finally { c.disconnect(); }
    }
    private static String hex(byte[] value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
    private void download(Asset asset) {
        if (!visible() || downloading || installing) return;
        downloading = true; cancelDownload = false;
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        LinearLayout box = new LinearLayout(activity); int pad = (int)(24 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad); box.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        progressDialog = new AlertDialog.Builder(activity).setTitle(R.string.rz_update_downloading)
                .setView(box).setNegativeButton(android.R.string.cancel, (d, w) -> cancelDownload = true).setCancelable(false).create();
        progressDialog.show();
        updateHostDialogState();
        new Thread(() -> {
            File part = null, apk = null; boolean success = false;
            try {
                File dir = new File(activity.getCacheDir(), "rz-updates");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cache");
                part = File.createTempFile("rz-", ".part", dir);
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                HttpURLConnection c = connect(asset.url, 30000); long total = 0; int last = -1;
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) != -1) {
                        if (cancelDownload || destroyed) throw new IOException("cancelled");
                        total += n; if (total > asset.size || total > MAX) throw new IOException("size");
                        out.write(buf, 0, n); digest.update(buf, 0, n);
                        int pct = (int)(100 * total / asset.size);
                        if (pct != last) { last = pct; post(() -> { if (progress != null) progress.setProgress(pct); }); }
                    }
                } finally { c.disconnect(); }
                if (cancelDownload || destroyed || total != asset.size || !asset.sha.equalsIgnoreCase(hex(digest.digest()))) throw new IOException("integrity");
                apk = new File(dir, part.getName().replace(".part", ".apk")); if (!part.renameTo(apk)) throw new IOException("rename");
                verify(apk, asset.tag);
                if (destroyed || cancelDownload) throw new IOException("cancelled");
                final File result = apk;
                success = true;
                activity.runOnUiThread(() -> {
                    if (destroyed) { result.delete(); return; }
                    if (cancelDownload) { result.delete(); finishDownload(); return; }
                    finishDownload(); readyApk = result;
                    if (visible()) installReady();
                });
            } catch (Exception e) {
                post(() -> { finishDownload(); if (!cancelDownload) toast(R.string.rz_update_failed_download); });
            } finally {
                if (part != null) part.delete(); if (!success && apk != null) apk.delete();
            }
        }, "rz-apk-download").start();
    }
    private void finishDownload() { downloading = false; if (progressDialog != null) progressDialog.dismiss(); progressDialog = null; progress = null; updateHostDialogState(); }
    private static long code(PackageInfo p) { return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode; }
    private void verify(File apk, String tag) throws Exception {
        PackageManager pm = activity.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo candidate = pm.getPackageArchiveInfo(apk.getPath(), flags);
        Signature[] sigs = candidate == null ? null : Build.VERSION.SDK_INT >= 28
                ? (candidate.signingInfo == null ? null : candidate.signingInfo.getApkContentsSigners()) : candidate.signatures;
        if (Build.VERSION.SDK_INT >= 28 && (candidate == null || sigs == null || sigs.length == 0)) {
            android.util.Log.i("RZPlayerUpdater", "Archive signingInfo unavailable; trying legacy signature API");
            candidate = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES);
            sigs = candidate == null ? null : candidate.signatures;
        }
        PackageInfo installed = pm.getPackageInfo(activity.getPackageName(), 0);
        if (candidate == null || !activity.getPackageName().equals(candidate.packageName) || code(candidate) <= code(installed)
                || compareVersions(candidate.versionName, installed.versionName) <= 0
                || (tag != null && compareVersions(candidate.versionName, tag) != 0)) throw new SecurityException("version/package");
        if (sigs == null || sigs.length != 1 || !CERT.equals(hex(MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray())))) throw new SecurityException("certificate");
    }
    private void installReady() {
        if (!visible() || readyApk == null || awaitingPermission || installing) return;
        try {
            verify(readyApk, null);
            if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
                awaitingPermission = true;
                activity.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName())), REQUEST_PERMISSION);
                return;
            }
            Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", readyApk);
            Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); intent.putExtra(Intent.EXTRA_RETURN_RESULT, true);
            intent.setClipData(android.content.ClipData.newRawUri("APK", uri));
            installing = true; activity.startActivityForResult(intent, REQUEST_INSTALL);
        } catch (Exception e) { awaitingPermission = false; installing = false; clearReady(); toast(R.string.rz_update_failed_install); }
    }
    public boolean activityResult(int requestCode, int resultCode) {
        if (requestCode == REQUEST_PERMISSION) {
            awaitingPermission = false;
            if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) { clearReady(); toast(R.string.rz_update_permission_denied); }
            else if (visible()) installReady();
            return true;
        }
        if (requestCode == REQUEST_INSTALL) { installing = false; clearReady(); return true; }
        return false;
    }
    private void clearReady() { if (readyApk != null) readyApk.delete(); readyApk = null; }
}
