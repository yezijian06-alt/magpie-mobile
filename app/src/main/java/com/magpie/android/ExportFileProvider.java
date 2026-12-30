package com.magpie.android;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

/**
 * 只读临时导出 FileProvider：把 cacheDir/export 下生成的配置片段文件
 * 以 content:// URI 分享或保存，不暴露任何 App 私有目录路径。
 *
 * <p>支持 {@link OpenableColumns} 的 {@code query()}，确保目标 App 或系统 SAF
 * 保存文件时能拿到真实文件名（如 config.toml / opencode.json）与 MIME 类型。
 */
public final class ExportFileProvider extends ContentProvider {

    public static String authority(android.content.Context ctx) {
        return ctx.getPackageName() + ".exportprovider";
    }

    static Uri uriFor(android.content.Context ctx, File f) {
        return Uri.parse("content://" + authority(ctx) + "/export/" + Uri.encode(f.getName()));
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        List<String> segs = uri.getPathSegments();
        if (segs == null || segs.size() != 2 || !"export".equals(segs.get(0))) {
            throw new FileNotFoundException("bad uri: " + uri);
        }
        String name = segs.get(1);
        if (name.isEmpty() || name.contains("/") || name.contains("\\")
                || ".".equals(name) || "..".equals(name)) {
            throw new FileNotFoundException("bad name: " + name);
        }
        android.content.Context ctx = getContext();
        if (ctx == null) {
            throw new FileNotFoundException("provider not attached");
        }
        File dir = new File(ctx.getCacheDir(), "export");
        File f = new File(dir, name);
        try {
            String base = dir.getCanonicalPath();
            String target = f.getCanonicalPath();
            if (!target.startsWith(base + File.separator)) {
                throw new FileNotFoundException("outside base dir");
            }
        } catch (IOException e) {
            throw new FileNotFoundException("path check failed");
        }
        if (!f.isFile()) {
            throw new FileNotFoundException("file missing: " + name);
        }
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && mode.contains("w")) {
            throw new FileNotFoundException("read-only");
        }
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null) {
            return "application/octet-stream";
        }
        String lower = name.toLowerCase(java.util.Locale.US);
        if (lower.endsWith(".json") || lower.endsWith(".json5")) {
            return "application/json";
        }
        if (lower.endsWith(".toml") || lower.endsWith(".env") || lower.endsWith(".txt") || lower.endsWith(".md")) {
            return "text/plain";
        }
        if (lower.endsWith(".zip")) {
            return "application/zip";
        }
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        try {
            File f = resolve(uri);
            String[] cols = projection == null
                    ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}
                    : projection;
            MatrixCursor c = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                    row[i] = f.getName();
                } else if (OpenableColumns.SIZE.equals(cols[i])) {
                    row[i] = f.length();
                } else {
                    row[i] = null;
                }
            }
            c.addRow(row);
            return c;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        return 0;
    }
}
