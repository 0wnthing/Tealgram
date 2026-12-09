package org.telegram.messenger;

import android.util.SparseArray;

import androidx.annotation.MainThread;

import org.telegram.utils.gallery.GalleryItem;
import org.telegram.utils.gallery.GallerySnapshot;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.List;
import java.util.RandomAccess;

/**
 * {@link MediaController.PhotoEntry} objects of gallery rows for one picking session (the attach menu
 * from opening to closing). An entry is created when a cell, the viewer or a selection needs it and
 * stays the same object for the whole session, so edits made in the viewer belong to the selection
 * that owns them. Rows nobody touched have no entry at all. UI thread only.
 */
@MainThread
public final class GalleryPhotoPool {

    public interface Keep {
        boolean keep(MediaController.PhotoEntry entry);
    }

    private static final class Slot {
        /** null for an entry adopted from elsewhere (a media draft) until a row of the gallery asks for it */
        GalleryItem item;
        final MediaController.PhotoEntry entry;

        Slot(GalleryItem item, MediaController.PhotoEntry entry) {
            this.item = item;
            this.entry = entry;
        }
    }

    // gallery ids are unique across photos and videos (one MediaStore table)
    private final SparseArray<Slot> slots = new SparseArray<>();

    /**
     * The entry of a row. Rows changed in MediaStore reach existing entries only through {@link #sync}:
     * a list made from an older snapshot (an open viewer, a picker) must not turn an entry back to old data.
     */
    public MediaController.PhotoEntry get(GalleryItem item) {
        Slot slot = slots.get(item.id);
        if (slot == null) {
            slot = new Slot(item, newEntry(item));
            slots.put(item.id, slot);
        } else if (slot.item == null) {
            slot.item = item;
        }
        return slot.entry;
    }

    /**
     * Makes this entry the one of its gallery row for this session (a media draft back in the attach menu),
     * so the gallery, the viewer and the selection share it, with its edits. An entry of the row that the
     * session has made already is replaced.
     */
    public void adopt(MediaController.PhotoEntry entry) {
        if (entry == null) {
            return;
        }
        final Slot slot = slots.get(entry.imageId);
        slots.put(entry.imageId, new Slot(slot != null ? slot.item : null, entry));
    }

    /** The row of an entry of this pool, or null. */
    public GalleryItem itemOf(MediaController.PhotoEntry entry) {
        final Slot slot = entry != null ? slots.get(entry.imageId) : null;
        return slot != null && slot.entry == entry ? slot.item : null;
    }

    public int size() {
        return slots.size();
    }

    /**
     * Follows a new snapshot: entries of changed rows are updated in place; entries of rows that are
     * gone are dropped unless {@code keep} says otherwise (a selected photo stays selected, as before).
     */
    public void sync(GallerySnapshot snapshot, Keep keep) {
        for (int i = slots.size() - 1; i >= 0; i--) {
            final Slot slot = slots.valueAt(i);
            if (slot.item == null) {
                // adopted, no row asked for it yet: it stays while it is selected
                if (!keep.keep(slot.entry)) {
                    slots.removeAt(i);
                }
                continue;
            }
            GalleryItem current = snapshot.find(slot.item.id, slot.item.video);
            if (current == null) {
                // a row can only change table by a re-scan that gives it a new id, but check both
                current = snapshot.find(slot.item.id, !slot.item.video);
            }
            if (current == null) {
                if (!keep.keep(slot.entry)) {
                    slots.removeAt(i);
                }
            } else if (current != slot.item) {
                slot.entry.updateFromGallery(current);
                slot.item = current;
            }
        }
    }

    public void clear() {
        slots.clear();
    }

    /** The entries of these rows as a list: each is created when the list is asked for it. */
    public List<MediaController.PhotoEntry> listOf(GalleryItem[] items) {
        return new Entries(items, this);
    }

    private static final class Entries extends AbstractList<MediaController.PhotoEntry> implements RandomAccess {
        private final GalleryItem[] items;
        private final GalleryPhotoPool pool;

        Entries(GalleryItem[] items, GalleryPhotoPool pool) {
            this.items = items;
            this.pool = pool;
        }

        @Override
        public MediaController.PhotoEntry get(int index) {
            return pool.get(items[index]);
        }

        @Override
        public int size() {
            return items.length;
        }

        /** By identity, without creating entries for the rows before the one looked for. */
        @Override
        public int indexOf(Object o) {
            final GalleryItem item = o instanceof MediaController.PhotoEntry ? pool.itemOf((MediaController.PhotoEntry) o) : null;
            if (item == null) {
                return -1;
            }
            final int index = Arrays.binarySearch(items, item, GalleryItem.ORDER);
            if (index >= 0 && items[index] == item) {
                return index;
            }
            for (int i = 0; i < items.length; i++) {
                if (items[i].id == item.id) {
                    return i;
                }
            }
            return -1;
        }

        @Override
        public int lastIndexOf(Object o) {
            return indexOf(o);
        }

        @Override
        public boolean contains(Object o) {
            return indexOf(o) >= 0;
        }
    }

    public static MediaController.PhotoEntry newEntry(GalleryItem item) {
        return new MediaController.PhotoEntry(item.bucketId, item.id, item.date, item.path, item.orientation, item.duration, item.video, item.width, item.height, item.size);
    }
}
