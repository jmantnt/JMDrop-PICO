package top.jman.jmdrop;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;

public class FilesProvider extends ContentProvider {
    static final String AUTH = "top.jman.jmdrop.vibelab.files";
    static Uri uriFor(File f) { return new Uri.Builder().scheme("content").authority(AUTH).path(f.getAbsolutePath()).build(); }
    static String mime(String name) {
        int i = name.lastIndexOf('.');
        String m = i < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(i + 1).toLowerCase());
        return m == null ? "application/octet-stream" : m;
    }
    static File cache(Context c) { return new File(c.getCacheDir(), "outgoing"); }
    static void clearCache(Context c) { del(cache(c)); }
    static void del(File f) { File[] l = f.listFiles(); if (l != null) for (File x : l) del(x); f.delete(); }

    private File resolve(Uri u) throws FileNotFoundException {
        try {
            File f = new File(u.getPath());
            String c = f.getCanonicalPath();
            java.util.List<File> roots = new java.util.ArrayList<>();
            roots.add(CoreService.publicDir()); roots.add(CoreService.privateDir(getContext()));
            if (CoreService.saveDir != null) roots.add(CoreService.saveDir);
            for (String k : CoreService.knownDirs(getContext())) roots.add(new File(k));
            for (File root : roots)
                if (c.startsWith(root.getCanonicalPath() + "/")) return f;
        } catch (IOException | NullPointerException ignored) {}
        throw new FileNotFoundException();
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri u) { return mime(u.getPath()); }
    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(resolve(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
        try {
            File f = resolve(u);
            MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            c.addRow(new Object[]{f.getName(), f.length()});
            return c;
        } catch (FileNotFoundException e) { return null; }
    }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
}