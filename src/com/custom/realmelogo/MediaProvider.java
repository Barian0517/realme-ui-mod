package com.custom.realmelogo;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

public class MediaProvider extends ContentProvider {
    public static final String AUTHORITY = "com.custom.realmelogo.media";
    public static final String BG_URI = "content://" + AUTHORITY + "/bg";
    public static final String BG_FILENAME = "custom_bg";
    public static final String SBG_DIR = "sbg";
    public static final String SBG_URI_PREFIX = "content://" + AUTHORITY + "/sbg/";

    public static String sbgUriFor(String fileName) {
        return SBG_URI_PREFIX + fileName;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file;
        String path = (uri != null) ? uri.getPath() : null;
        if (path != null && path.startsWith("/sbg/")) {
            String name = path.substring("/sbg/".length());
            if (name.isEmpty() || name.contains("/") || name.contains("..")) {
                throw new FileNotFoundException("Invalid settings bg filename: " + name);
            }
            File dir = new File(getContext().getFilesDir(), SBG_DIR);
            file = new File(dir, name);
        } else {
            file = new File(getContext().getFilesDir(), BG_FILENAME);
        }
        if (!file.exists()) {
            throw new FileNotFoundException("Background file not found: " + file.getName());
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return "*/*";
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
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
