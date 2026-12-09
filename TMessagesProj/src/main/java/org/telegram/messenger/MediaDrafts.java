package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.MainThread;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Media drafts: the photos and videos picked in a chat's attach menu that were not sent when the menu closed.
 * They stay with the chat (and its topic or thread), as its text draft does, until they are sent or removed:
 * the chat shows them over its input field, the chat list shows them in the draft line.
 * <p>
 * Kept on this device only (a cloud draft holds text). The entries of a draft are kept with their edits
 * while the app runs; across a restart a draft keeps its files (the originals, and an edited photo's
 * saved image while it is still there), not the edits that are applied only when sending (a video's trim,
 * cover or filters). An entry whose file is gone is dropped.
 * UI thread only.
 */
@MainThread
public final class MediaDrafts {

    private static final MediaDrafts[] instances = new MediaDrafts[UserConfig.MAX_ACCOUNT_COUNT];

    public static MediaDrafts getInstance(int account) {
        MediaDrafts instance = instances[account];
        if (instance == null) {
            instances[account] = instance = new MediaDrafts(account);
        }
        return instance;
    }

    private final int account;
    private final HashMap<String, ArrayList<MediaController.PhotoEntry>> drafts = new HashMap<>();
    private boolean loaded;

    private MediaDrafts(int account) {
        this.account = account;
    }

    private static String key(long dialogId, long threadId) {
        return dialogId + "_" + threadId;
    }

    private SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("media_drafts_" + account, Context.MODE_PRIVATE);
    }

    /** The draft's entries, in the order they were picked, or null. The list is the draft's own: do not change it. */
    @Nullable
    public ArrayList<MediaController.PhotoEntry> get(long dialogId, long threadId) {
        load();
        final ArrayList<MediaController.PhotoEntry> entries = drafts.get(key(dialogId, threadId));
        return entries == null || entries.isEmpty() ? null : entries;
    }

    public boolean has(long dialogId, long threadId) {
        return get(dialogId, threadId) != null;
    }

    /** Sets the draft (null or empty removes it). The list is kept as is: the caller does not change it after. */
    public void set(long dialogId, long threadId, @Nullable ArrayList<MediaController.PhotoEntry> entries) {
        load();
        final String key = key(dialogId, threadId);
        final boolean had = drafts.containsKey(key);
        if (entries == null || entries.isEmpty()) {
            if (!had) {
                return;
            }
            drafts.remove(key);
            prefs().edit().remove(key).apply();
        } else {
            drafts.put(key, entries);
            prefs().edit().putString(key, serialize(entries)).apply();
        }
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogsNeedReload);
    }

    public void clear(long dialogId, long threadId) {
        set(dialogId, threadId, null);
    }

    /** A hash of the draft for the chat list's redraw checks: 0 without one. */
    public int hash(long dialogId, long threadId) {
        final ArrayList<MediaController.PhotoEntry> entries = get(dialogId, threadId);
        if (entries == null) {
            return 0;
        }
        int hash = entries.size();
        for (int i = 0; i < entries.size(); i++) {
            hash = hash * 31 + entries.get(i).imageId;
        }
        return hash == 0 ? 1 : hash;
    }

    private void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            final SharedPreferences prefs = prefs();
            final SharedPreferences.Editor editor = prefs.edit();
            boolean changed = false;
            for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
                if (!(e.getValue() instanceof String)) {
                    continue;
                }
                final ArrayList<MediaController.PhotoEntry> entries = deserialize((String) e.getValue());
                if (entries.isEmpty()) {
                    editor.remove(e.getKey());
                    changed = true;
                } else {
                    drafts.put(e.getKey(), entries);
                }
            }
            if (changed) {
                editor.apply();
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private static String serialize(ArrayList<MediaController.PhotoEntry> entries) {
        final JSONArray array = new JSONArray();
        try {
            for (int i = 0; i < entries.size(); i++) {
                final MediaController.PhotoEntry entry = entries.get(i);
                if (entry == null || TextUtils.isEmpty(entry.path)) {
                    continue;
                }
                final JSONObject o = new JSONObject();
                o.put("path", entry.path);
                o.put("id", entry.imageId);
                o.put("bucket", entry.bucketId);
                o.put("date", entry.dateTaken);
                o.put("orientation", entry.orientation);
                o.put("invert", entry.invert);
                o.put("duration", entry.duration);
                // a live photo is a photo whose file also holds a video: it is parsed again when restored
                o.put("video", entry.isVideo && !entry.isLivePhoto);
                if (entry.discardLivePhoto != null) {
                    o.put("discardLive", entry.discardLivePhoto);
                }
                o.put("w", entry.width);
                o.put("h", entry.height);
                o.put("size", entry.size);
                o.put("muted", entry.isMuted);
                o.put("spoiler", entry.hasSpoiler);
                if (entry.highQuality != null) {
                    o.put("hq", entry.highQuality);
                }
                // an edited photo is sent from its saved image: it is the edit, and it is a file
                if (!entry.isVideo && entry.imagePath != null) {
                    o.put("image", entry.imagePath);
                    if (entry.thumbPath != null) {
                        o.put("thumb", entry.thumbPath);
                    }
                }
                array.put(o);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return array.toString();
    }

    private static ArrayList<MediaController.PhotoEntry> deserialize(String json) {
        final ArrayList<MediaController.PhotoEntry> entries = new ArrayList<>();
        try {
            final JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                final JSONObject o = array.getJSONObject(i);
                final String path = o.optString("path", null);
                if (path == null || !new File(path).exists()) {
                    continue;
                }
                final MediaController.PhotoEntry entry = new MediaController.PhotoEntry(
                    o.optInt("bucket"), o.optInt("id"), o.optLong("date"), path,
                    o.optInt("orientation"), o.optInt("duration"), o.optBoolean("video"),
                    o.optInt("w"), o.optInt("h"), o.optLong("size"));
                entry.invert = o.optInt("invert");
                entry.isMuted = o.optBoolean("muted");
                entry.hasSpoiler = o.optBoolean("spoiler");
                if (o.has("discardLive")) {
                    entry.discardLivePhoto = o.optBoolean("discardLive");
                }
                if (o.has("hq")) {
                    entry.highQuality = o.optBoolean("hq");
                }
                final String image = o.optString("image", null);
                if (image != null && new File(image).exists()) {
                    entry.imagePath = image;
                    final String thumb = o.optString("thumb", null);
                    if (thumb != null && new File(thumb).exists()) {
                        entry.thumbPath = thumb;
                    }
                }
                entries.add(entry);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return entries;
    }
}
