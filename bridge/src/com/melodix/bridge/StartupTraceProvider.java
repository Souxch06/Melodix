package com.melodix.bridge;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;

/**
 * A provider that holds no data. Its only job is its onCreate: Android creates providers before Application.onCreate, and a
 * provider declared with the highest initOrder is created before the other providers of the app (Firebase, AndroidX
 * Startup...). That makes the start-up trace begin before the code that could fail first, which no Application hook can do.
 * Nothing here can throw: StartupTrace.early swallows its own failures.
 */
public final class StartupTraceProvider extends ContentProvider {
    @Override public boolean onCreate() {
        StartupTrace.early(getContext());
        return true;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }

    @Override public String getType(Uri uri) { return null; }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
