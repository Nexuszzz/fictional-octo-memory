package id.zekken.moontopia.media;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/** Only publishes finished media. Pending rows and legacy temporary files belong to this instance. */
public final class GalleryFile {
    public record Saved(Uri uri, String name, String folder, String mime) { }
    private final ContentResolver resolver;
    private final Uri collection;
    private Uri uri;
    private final String name, folder, mime;
    private File legacyTemp, legacyFinal;
    private boolean published;
    public static String groupName() {
        return "Moontopia_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date())
                + "_" + UUID.randomUUID().toString().substring(0, 4);
    }
    public GalleryFile(Context context, String group, boolean ai, boolean video) throws IOException {
        resolver = context.getContentResolver();
        name = group + (ai ? "_AI" : "_RAW") + (video ? ".mp4" : ".jpg");
        folder = (video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/Moontopia/" + (ai ? "AI/" : "Asli/");
        mime = video ? "video/mp4" : "image/jpeg";
        collection = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = values(); values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = resolver.insert(collection, values);
            if (uri == null) throw new IOException("Galeri gagal membuat file");
        } else {
            File directory = new File(Environment.getExternalStorageDirectory(), folder);
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Folder Galeri tidak dapat dibuat");
            legacyFinal = new File(directory, name); legacyTemp = new File(directory, "." + name + ".part");
        }
    }
    private ContentValues values() {
        ContentValues values = new ContentValues(); values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime); return values;
    }
    public OutputStream output() throws IOException {
        OutputStream out = legacyTemp != null ? new java.io.FileOutputStream(legacyTemp) : resolver.openOutputStream(uri, "w");
        if (out == null) throw new IOException("File Galeri tidak dapat ditulis"); return out;
    }
    public ParcelFileDescriptor descriptor() throws IOException {
        ParcelFileDescriptor fd = legacyTemp != null ? ParcelFileDescriptor.open(legacyTemp,
                ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_READ_WRITE)
                : resolver.openFileDescriptor(uri, "rw");
        if (fd == null) throw new IOException("File video tidak dapat dibuka"); return fd;
    }
    public Saved publish() throws IOException {
        if (published) return new Saved(uri, name, folder, mime);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues(); values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri, values, null, null) != 1) throw new IOException("File gagal ditampilkan di Galeri");
        } else {
            if (!legacyTemp.renameTo(legacyFinal)) throw new IOException("File gagal diselesaikan");
            ContentValues values = values(); values.put(MediaStore.MediaColumns.DATA, legacyFinal.getAbsolutePath());
            uri = resolver.insert(collection, values); if (uri == null) throw new IOException("File gagal masuk Galeri");
        }
        published = true; return new Saved(uri, name, folder, mime);
    }
    public void discard() {
        if (published) return;
        try { if (uri != null) resolver.delete(uri, null, null); } catch (RuntimeException ignored) { }
        if (legacyTemp != null) legacyTemp.delete(); if (legacyFinal != null) legacyFinal.delete();
    }
}
