/*
 * Customize Screenshot: hide whole messages or cut out phrases before sharing a screenshot of a chat.
 *
 * Concept and original Telegram-iOS implementation by patso_o (https://t.me/patso_o),
 * https://github.com/patsoooo/Telegram-Customize-Screenshot. Ported to Telegram for Android; see README.md next to
 * this file.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.CustomizeScreenshot;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;

import java.util.Locale;

/**
 * Tells a chat that the user took a screenshot while it was on screen.
 * <ul>
 * <li>Android 14 and later: the system's screen capture callback (the {@code DETECT_SCREEN_CAPTURE} permission, granted
 * at install). It needs no access to the user's photos.</li>
 * <li>Earlier versions: a new image in the media store whose name or folder says "screenshot", taken in the last few
 * seconds. This works only when the app may read the user's photos; otherwise nothing is detected and nothing is
 * asked.</li>
 * </ul>
 * {@link #start} when the chat is resumed and {@link #stop} when it is paused; the listener runs on the main thread,
 * only while started.
 */
public class ScreenshotDetector {

    public interface Listener {
        void onScreenshot();
    }

    private static final long RECENT_MS = 10_000;
    private static final long DEBOUNCE_MS = 1_500;

    private final Listener listener;
    private Activity activity;
    private Object captureCallback; // Activity.ScreenCaptureCallback, kept untyped for older versions
    private ContentObserver observer;
    private long lastImageId = -1;
    private long lastFiredAt;
    private int generation;
    private boolean checking;

    public ScreenshotDetector(Listener listener) {
        this.listener = listener;
    }

    public void start(Activity activity) {
        if (activity == null || this.activity == activity) {
            return;
        }
        stop();
        this.activity = activity;
        generation++;
        if (Build.VERSION.SDK_INT >= 34) {
            startCaptureCallback(activity);
        } else if (canReadImages()) {
            startObserver();
        }
    }

    public void stop() {
        generation++;
        checking = false;
        if (activity != null && captureCallback != null && Build.VERSION.SDK_INT >= 34) {
            try {
                activity.unregisterScreenCaptureCallback((Activity.ScreenCaptureCallback) captureCallback);
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        captureCallback = null;
        if (observer != null) {
            try {
                ApplicationLoader.applicationContext.getContentResolver().unregisterContentObserver(observer);
            } catch (Exception e) {
                FileLog.e(e);
            }
            observer = null;
        }
        activity = null;
    }

    private void fire() {
        if (activity == null) {
            return;
        }
        final long now = System.currentTimeMillis();
        if (now - lastFiredAt < DEBOUNCE_MS) {
            return;
        }
        lastFiredAt = now;
        listener.onScreenshot();
    }

    private void startCaptureCallback(Activity activity) {
        if (Build.VERSION.SDK_INT < 34) {
            return;
        }
        try {
            final Activity.ScreenCaptureCallback callback = () -> AndroidUtilities.runOnUIThread(this::fire);
            activity.registerScreenCaptureCallback(activity.getMainExecutor(), callback);
            captureCallback = callback;
        } catch (Exception e) {
            // no DETECT_SCREEN_CAPTURE permission (a build without it in the manifest): nothing is detected
            FileLog.e(e);
            captureCallback = null;
        }
    }

    private static boolean canReadImages() {
        try {
            final String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE;
            return ApplicationLoader.applicationContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    private void startObserver() {
        observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean selfChange) {
                onChange(selfChange, null);
            }

            @Override
            public void onChange(boolean selfChange, Uri uri) {
                checkLatestImage();
            }
        };
        try {
            ApplicationLoader.applicationContext.getContentResolver().registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer);
        } catch (Exception e) {
            FileLog.e(e);
            observer = null;
        }
    }

    /**
     * Screenshot apps insert the image row first (still pending on Android 10+) and fill it in later, so the newest
     * image is looked up at once, pending rows included, and again a little later in case the row was not there yet.
     */
    private static final long[] CHECK_DELAYS_MS = {0, 250, 700, 1500};

    private void checkLatestImage() {
        if (checking) {
            return;
        }
        checking = true;
        checkLatestImage(generation, 0);
    }

    private void checkLatestImage(int gen, int attempt) {
        Utilities.globalQueue.postRunnable(() -> {
            final long id = latestScreenshotId();
            AndroidUtilities.runOnUIThread(() -> {
                if (gen != generation) {
                    return;
                }
                if (id >= 0) {
                    checking = false;
                    if (id != lastImageId) {
                        lastImageId = id;
                        fire();
                    }
                } else if (attempt + 1 < CHECK_DELAYS_MS.length) {
                    AndroidUtilities.runOnUIThread(() -> {
                        if (gen == generation) {
                            checkLatestImage(gen, attempt + 1);
                        }
                    }, CHECK_DELAYS_MS[attempt + 1] - CHECK_DELAYS_MS[attempt]);
                } else {
                    checking = false;
                }
            });
        });
    }

    /** The id of the newest image if it is a screenshot from the last few seconds, or -1. */
    private static long latestScreenshotId() {
        final ContentResolver resolver = ApplicationLoader.applicationContext.getContentResolver();
        final String[] projection = {
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATA,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED
        };
        Cursor cursor = null;
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                final android.os.Bundle args = new android.os.Bundle();
                args.putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, new String[]{MediaStore.Images.Media.DATE_ADDED});
                args.putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
                args.putInt(ContentResolver.QUERY_ARG_LIMIT, 1);
                args.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE);
                cursor = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, args, null);
            } else if (Build.VERSION.SDK_INT >= 26) {
                final Uri uri = Build.VERSION.SDK_INT >= 29 ? MediaStore.setIncludePending(MediaStore.Images.Media.EXTERNAL_CONTENT_URI) : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                final android.os.Bundle args = new android.os.Bundle();
                args.putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, new String[]{MediaStore.Images.Media.DATE_ADDED});
                args.putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
                args.putInt(ContentResolver.QUERY_ARG_LIMIT, 1);
                cursor = resolver.query(uri, projection, args, null);
            } else {
                cursor = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, null, null, MediaStore.Images.Media.DATE_ADDED + " DESC LIMIT 1");
            }
            if (cursor == null || !cursor.moveToFirst()) {
                return -1;
            }
            final long id = cursor.getLong(0);
            final String name = cursor.getString(1);
            final String data = cursor.getString(2);
            final String bucket = cursor.getString(3);
            final long dateAddedMs = cursor.getLong(4) * 1000L;
            if (Math.abs(System.currentTimeMillis() - dateAddedMs) > RECENT_MS) {
                return -1;
            }
            if (!isScreenshotName(name) && !isScreenshotName(data) && !isScreenshotName(bucket)) {
                return -1;
            }
            return id;
        } catch (Exception e) {
            FileLog.e(e);
            return -1;
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Exception ignore) {
                }
            }
        }
    }

    private static boolean isScreenshotName(String s) {
        if (s == null) {
            return false;
        }
        final String lower = s.toLowerCase(Locale.ROOT);
        return lower.contains("screenshot") || lower.contains("screen_shot") || lower.contains("screen-shot") || lower.contains("screencapture") || lower.contains("screen_capture");
    }
}
