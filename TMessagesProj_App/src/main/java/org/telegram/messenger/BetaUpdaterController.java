package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.web.HttpGetTask;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class BetaUpdaterController {

    private static BetaUpdaterController instance;
    public static BetaUpdaterController getInstance() {
        if (instance == null) {
            instance = new BetaUpdaterController();
        }
        return instance;
    }

    private String version;
    private int versionCode;
    private String changelog;
    private String path;
    private long lastCheck;

    private String fileUrl;

    public BetaUpdaterController() {
        load();
    }

    private SharedPreferences getSharedPreferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("beta", Activity.MODE_PRIVATE);
    }

    private void load() {
        final SharedPreferences prefs = getSharedPreferences();

        version = prefs.getString("version", null);
        versionCode = prefs.getInt("versionCode", 0);
        changelog = prefs.getString("changelog", null);
        path = prefs.getString("path", null);
        lastCheck = prefs.getLong("lastCheck", 0L);

        if (getCurrentVersionCode() >= versionCode || !TextUtils.isEmpty(path) && !new File(path).exists()) {
            version = null;
            versionCode = 0;
            path = null;
            changelog = null;
            lastCheck = 0;
            save();
        }
    }

    private void save() {
        final SharedPreferences.Editor e = getSharedPreferences().edit();
        if (TextUtils.isEmpty(version)) {
            e.remove("version");
        } else {
            e.putString("version", version);
        }
        if (TextUtils.isEmpty(changelog)) {
            e.remove("changelog");
        } else {
            e.putString("changelog", changelog);
        }
        if (versionCode == 0) {
            e.remove("versionCode");
        } else {
            e.putInt("versionCode", versionCode);
        }
        if (TextUtils.isEmpty(path)) {
            e.remove("path");
        } else {
            e.putString("path", path);
        }
        if (lastCheck == 0) {
            e.remove("lastCheck");
        } else {
            e.putLong("lastCheck", lastCheck);
        }
        e.apply();
    }

    private final static long CHECK_INTERVAL_PAUSED = 1000 * 60 * 60 * 24; // 1 day
    private final static long CHECK_INTERVAL = 1000 * 60 * 20; // 20 minutes
    private final static long CHECK_INTERVAL_PRIVATE = 1000 * 60 * 4; // 5 minutes

    private boolean firstCheck = true;
    private boolean checkingForUpdate;
    private final Runnable scheduledUpdateCheck = () -> checkForUpdate(false, null);
    public void checkForUpdate(boolean force, Runnable whenDone) {
        if (checkingForUpdate) return;

        if (firstCheck) {
            force = true;
        }
        if (!force && System.currentTimeMillis() - lastCheck < (ApplicationLoader.mainInterfacePaused ? CHECK_INTERVAL_PAUSED : (BuildVars.DEBUG_PRIVATE_VERSION ? CHECK_INTERVAL_PRIVATE : CHECK_INTERVAL))) {
            if (whenDone != null) {
                whenDone.run();
            }
            return;
        }

        // Same flow as Telegram's beta updater; the only difference is the source:
        // the latest GitHub Release of UPDATE_REPO instead of Telegram's BETA_URL json.
        final String url = "https://api.github.com/repos/" + org.telegram.messenger.regular.BuildConfig.UPDATE_REPO + "/releases/latest";
        checkingForUpdate = true;
        firstCheck = false;
        new HttpGetTask(str -> AndroidUtilities.runOnUIThread(() -> {
            checkingForUpdate = false;
            try {
                final JSONObject json = new JSONObject(str);
                // tag "v13.4.5-7408" -> version "13.4.5", APP_VERSION_CODE 7408
                final Matcher tag = TAG_PATTERN.matcher(json.getString("tag_name").trim());
                if (!tag.matches()) {
                    throw new IllegalArgumentException("release tag must look like v13.4.5-7408");
                }
                final String newVersion = tag.group(1);
                // installed versionCode is APP_VERSION_CODE * 10 + abi digit (see TelegramBuildAppPlugin)
                final int newVersionCode = Integer.parseInt(tag.group(2)) * 10 + getCurrentVersionCode() % 10;
                final String fileUrl = findApkUrl(json.optJSONArray("assets"));
                final String body = json.optString("body", "").trim();
                final String changelog = TextUtils.isEmpty(body) ? null : body;

                final int oldVersionCode = this.versionCode;

                if (
                    (version == null || SharedConfig.versionBiggerOrEqual(newVersion, version) && newVersionCode > versionCode) &&
                    SharedConfig.versionBiggerOrEqual(newVersion, getCurrentVersion()) && newVersionCode > getCurrentVersionCode()
                ) { // received newer version
                    if (!TextUtils.isEmpty(path)) {
                        final File file = new File(path);
                        try {
                            file.delete();
                        } catch (Exception e) {
                            FileLog.e(e);
                        }
                    }
                    path = null;
                    version = newVersion;
                    versionCode = newVersionCode;
                    this.fileUrl = fileUrl;
                    this.changelog = changelog;
                } else if (
                    version != null && versionCode != 0 && SharedConfig.versionBiggerOrEqual(version, newVersion) && versionCode == newVersionCode
                ) { // received the same version
                    this.fileUrl = fileUrl;
                    this.changelog = changelog;
                } else { // received lower version: remove update
                    if (!TextUtils.isEmpty(path)) {
                        final File file = new File(path);
                        try {
                            file.delete();
                        } catch (Exception e) {
                            FileLog.e(e);
                        }
                    }
                    path = null;
                    if (SharedConfig.versionBiggerOrEqual(getCurrentVersion(), newVersion) && getCurrentVersionCode() < newVersionCode) {
                        // remote version is still newer than current installed, even though local downloaded was higher
                        version = newVersion;
                        versionCode = newVersionCode;
                        this.fileUrl = fileUrl;
                        this.changelog = changelog;
                    } else {
                        // remove version is the same or less than current installed
                        version = null;
                        versionCode = 0;
                        this.fileUrl = null;
                        this.changelog = null;
                    }
                }

                this.lastCheck = System.currentTimeMillis();
                save();

                if (this.versionCode != oldVersionCode) {
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
                }

                AndroidUtilities.cancelRunOnUIThread(this.scheduledUpdateCheck);
                AndroidUtilities.runOnUIThread(this.scheduledUpdateCheck, BuildVars.DEBUG_PRIVATE_VERSION ? CHECK_INTERVAL_PRIVATE : CHECK_INTERVAL);
                if (whenDone != null) {
                    whenDone.run();
                } else if (this.versionCode != oldVersionCode && !ApplicationLoader.mainInterfacePaused) {
                    final Context context = LaunchActivity.instance != null ? LaunchActivity.instance : ApplicationLoader.applicationContext;
                    final BetaUpdate pendingUpdate = getUpdate();
                    if (context != null && pendingUpdate != null) {
                        ApplicationLoader.applicationLoaderInstance.showCustomUpdateAppPopup(context, pendingUpdate, UserConfig.selectedAccount);
                    }
                }
            } catch (Exception e) {
                FileLog.e("Failed to check for beta update at " + url + " received: " + str, e);
            }
        })).setHeader("Accept", "application/vnd.github+json").execute(url);
    }

    private static final Pattern TAG_PATTERN = Pattern.compile("^[vV]?(\\d+(?:\\.\\d+)*)[-_](\\d+)$");

    private static String findApkUrl(JSONArray assets) throws Exception {
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                final JSONObject asset = assets.getJSONObject(i);
                if (asset.optString("name", "").toLowerCase().endsWith(".apk")) {
                    return asset.getString("browser_download_url");
                }
            }
        }
        throw new IllegalArgumentException("release has no .apk asset");
    }

    public BetaUpdate getUpdate() {
        if (version == null || versionCode == 0) {
            return null;
        }
        return new BetaUpdate(version, versionCode, changelog);
    }

    private boolean downloading;
    private float downloadingProgress;
    // one flag per download: a cancelled download stops even if a new one has started
    private java.util.concurrent.atomic.AtomicBoolean downloadCancelled;
    private Thread downloadingThread;
    public void downloadUpdate() {
        downloadUpdate(false);
    }
    private void downloadUpdate(boolean triedGettingFileUrl) {
        if (downloading || !TextUtils.isEmpty(path)) return;

        downloading = true;
        downloadingProgress = 0.0f;
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading);

        if (TextUtils.isEmpty(fileUrl)) {
            if (!triedGettingFileUrl) {
                downloading = false;
                checkForUpdate(true, () -> downloadUpdate(true));
            } else {
                downloading = false;
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
            }
            return;
        }

        // Unlike Telegram's HttpGetFileTask (which retries only on ProtocolException and
        // starts over from 0% on any other network error), this keeps the partial file
        // and resumes it with a Range request: across retries, across a cancel, and
        // across an app restart.
        final String url = fileUrl;
        final int code = versionCode;
        final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Thread previous = downloadingThread;
        downloadCancelled = cancelled;
        final Thread thread = new Thread(() -> {
            if (previous != null) {
                // a cancelled download may still be closing the same part file
                try {
                    previous.join();
                } catch (InterruptedException ignore) {}
            }
            final File file = runDownload(url, getPartFile(code), cancelled);
            AndroidUtilities.runOnUIThread(() -> {
                if (downloadCancelled != cancelled) return; // cancelled, or replaced by a newer download
                downloadingThread = null;
                downloadCancelled = null;
                downloading = false;
                if (file != null && code == versionCode) {
                    path = file.getAbsolutePath();
                    save();
                    downloadingProgress = 1.0f;
                }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
            });
        }, "UpdateDownload");
        downloadingThread = thread;
        thread.start();
    }

    private static final int MAX_ATTEMPTS = 30;

    // Runs on the download thread. Returns the finished apk, or null when cancelled or failed.
    private File runDownload(String urlString, File part, java.util.concurrent.atomic.AtomicBoolean cancelled) {
        long total = -1;
        long lastProgressPost = 0;
        int failures = 0;
        while (!cancelled.get()) {
            HttpURLConnection connection = null;
            try {
                long offset = part.exists() ? part.length() : 0;
                connection = (HttpURLConnection) new URL(urlString).openConnection();
                connection.setConnectTimeout(30_000);
                connection.setReadTimeout(30_000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestProperty("Accept", "application/octet-stream");
                // the gzip that HttpURLConnection asks for by default breaks byte offsets
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (offset > 0) {
                    connection.setRequestProperty("Range", "bytes=" + offset + "-");
                }
                final int status = connection.getResponseCode();
                if (status == 416 && offset > 0) {
                    // range starts at or past the end: the part file is either complete or broken
                    if (total > 0 && offset == total) {
                        return finishDownload(part);
                    }
                    part.delete();
                    continue;
                }
                final boolean append;
                if (status == 206) {
                    append = true;
                    total = parseTotal(connection.getHeaderField("Content-Range"), offset + contentLength(connection));
                } else if (status == 200) {
                    append = false;
                    offset = 0;
                    total = contentLength(connection);
                } else {
                    throw new java.io.IOException("HTTP " + status);
                }

                try (InputStream in = connection.getInputStream();
                     FileOutputStream out = new FileOutputStream(part, append)) {
                    final byte[] buffer = new byte[64 * 1024];
                    long downloaded = offset;
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        if (cancelled.get()) return null;
                        out.write(buffer, 0, read);
                        downloaded += read;
                        failures = 0;
                        final long now = System.currentTimeMillis();
                        if (total > 0 && now - lastProgressPost > 150) {
                            lastProgressPost = now;
                            final float progress = Utilities.clamp01((float) downloaded / total);
                            AndroidUtilities.runOnUIThread(() -> {
                                if (downloadCancelled != cancelled) return;
                                downloadingProgress = progress;
                                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading);
                            });
                        }
                    }
                }
                if (total > 0 && part.length() < total) {
                    throw new java.io.IOException("connection closed at " + part.length() + " of " + total);
                }
                return finishDownload(part);
            } catch (Exception e) {
                FileLog.e(e);
                if (cancelled.get()) return null;
                if (++failures >= MAX_ATTEMPTS) return null;
                try {
                    Thread.sleep(Math.min(30_000, 1000L * failures * failures));
                } catch (InterruptedException ignore) {
                    return null;
                }
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        return null;
    }

    private File finishDownload(File part) {
        final File apk = new File(part.getParentFile(), part.getName().replace(".part", ""));
        apk.delete();
        return part.renameTo(apk) ? apk : null;
    }

    private static long contentLength(HttpURLConnection connection) {
        final String header = connection.getHeaderField("Content-Length");
        try {
            return header == null ? -1 : Long.parseLong(header.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // "bytes 100-199/1000" -> 1000
    private static long parseTotal(String contentRange, long fallback) {
        if (contentRange != null) {
            final int slash = contentRange.lastIndexOf('/');
            if (slash >= 0) {
                try {
                    return Long.parseLong(contentRange.substring(slash + 1).trim());
                } catch (NumberFormatException ignore) {}
            }
        }
        return fallback;
    }

    private static File getUpdatesDir() {
        final File dir = new File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "app_updates"); // shareable through the app's FileProvider, like Telegram's own downloads
        dir.mkdirs();
        return dir;
    }

    // One partial file per version; partials of other versions are removed.
    private static File getPartFile(int versionCode) {
        final File dir = getUpdatesDir();
        final String name = "update_" + versionCode + ".apk.part";
        final File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                if (!f.getName().equals(name) && f.getName().endsWith(".part")) f.delete();
            }
        }
        return new File(dir, name);
    }

    public void cancelDownloadingUpdate() {
        if (!downloading) return;
        // the partial file is kept, so the next tap resumes where this one stopped
        if (downloadCancelled != null) downloadCancelled.set(true);
        downloadCancelled = null;
        downloading = false;
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
    }

    public boolean isDownloading() {
        return downloading;
    }

    public float getDownloadingProgress() {
        return downloadingProgress;
    }

    public File getDownloadedFile() {
        if (path == null)
            return null;
        final File file = new File(path);
        if (!file.exists()) {
            path = null;
            save();
            return null;
        }
        return file;
    }

    private String getCurrentVersion() {
        try {
            return ApplicationLoader.applicationContext.getPackageManager().getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0).versionName;
        } catch (Exception e) {
            FileLog.e(e);
            return "";
        }
    }

    private int getCurrentVersionCode() {
        try {
            return ApplicationLoader.applicationContext.getPackageManager().getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            FileLog.e(e);
            return 0;
        }
    }

}
