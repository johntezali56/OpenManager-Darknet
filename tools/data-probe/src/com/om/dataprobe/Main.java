package com.om.dataprobe;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * "--es mode write": puts a known value in each place and logs "OMData: wrote ...".
 * "--es mode read": reads them back, then writes again in each place (a restored file the app
 * cannot write to is a failed restore) and logs "OMData: read ...". Every step catches its own
 * error, so one broken place does not hide the others.
 */
public class Main extends Activity {
    private static final String TAG = "OMData";
    private static final String COOKIE_URL = "https://om.example";

    private SQLiteDatabase db;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String mode = getIntent().getStringExtra("mode");
        if ("write".equals(mode)) {
            write();
        } else {
            read();
        }
    }

    private SQLiteDatabase openDb() {
        File path = getDatabasePath("om.db");
        path.getParentFile().mkdirs();
        // WAL, and never closed: the rows stay in om.db-wal, as in a browser killed mid-use.
        return SQLiteDatabase.openDatabase(path.getPath(), null,
                SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING);
    }

    private Context de() {
        return createDeviceProtectedStorageContext();
    }

    private File extFile() {
        return new File(getExternalFilesDir(null), "ext.txt");
    }

    private void write() {
        final StringBuilder out = new StringBuilder();
        try {
            getSharedPreferences("p", MODE_PRIVATE).edit().putString("token", "OMPREF1").commit();
            out.append(" prefs=ok");
        } catch (Throwable t) {
            out.append(" prefs=ERR:").append(t);
        }
        try {
            db = openDb();
            db.execSQL("CREATE TABLE IF NOT EXISTS t (v TEXT)");
            for (int i = 0; i < 5; i++) {
                ContentValues values = new ContentValues();
                values.put("v", "OMDB1");
                db.insert("t", null, values);
            }
            out.append(" db=ok wal=").append(new File(getDatabasePath("om.db").getPath() + "-wal").length());
        } catch (Throwable t) {
            out.append(" db=ERR:").append(t);
        }
        try {
            de().getSharedPreferences("de", MODE_PRIVATE).edit().putString("k", "OMDE1").commit();
            out.append(" de=ok");
        } catch (Throwable t) {
            out.append(" de=ERR:").append(t);
        }
        try {
            writeText(extFile(), "OMEXT1");
            out.append(" ext=ok");
        } catch (Throwable t) {
            out.append(" ext=ERR:").append(t);
        }
        try {
            final CookieManager cookies = CookieManager.getInstance();
            cookies.setAcceptCookie(true);
            cookies.setCookie(COOKIE_URL, "om=OMCOOKIE1; Max-Age=31536000", new ValueCallback<Boolean>() {
                @Override
                public void onReceiveValue(Boolean set) {
                    cookies.flush();
                    out.append(" cookie=").append(set);
                    done("wrote", out);
                }
            });
        } catch (Throwable t) {
            out.append(" cookie=ERR:").append(t);
            done("wrote", out);
        }
    }

    private void read() {
        StringBuilder out = new StringBuilder();
        try {
            out.append(" prefs=").append(getSharedPreferences("p", MODE_PRIVATE).getString("token", null));
        } catch (Throwable t) {
            out.append(" prefs=ERR:").append(t);
        }
        try {
            db = openDb();
            Cursor c = db.rawQuery("SELECT v, COUNT(*) FROM t", null);
            c.moveToFirst();
            out.append(" db=").append(c.getString(0)).append(" rows=").append(c.getInt(1));
            c.close();
        } catch (Throwable t) {
            out.append(" db=ERR:").append(t.getClass().getSimpleName());
        }
        try {
            out.append(" de=").append(de().getSharedPreferences("de", MODE_PRIVATE).getString("k", null));
        } catch (Throwable t) {
            out.append(" de=ERR:").append(t);
        }
        try {
            out.append(" ext=").append(readText(extFile()));
        } catch (Throwable t) {
            out.append(" ext=ERR:").append(t.getClass().getSimpleName());
        }
        try {
            String cookie = CookieManager.getInstance().getCookie(COOKIE_URL);
            out.append(" cookie=").append(cookie == null ? "null" : cookie.replace(' ', '_'));
        } catch (Throwable t) {
            out.append(" cookie=ERR:").append(t);
        }
        // Writing back in every place: permissions and SELinux labels must let the app do it.
        StringBuilder write = new StringBuilder();
        try {
            ContentValues values = new ContentValues();
            values.put("v", "OMDB1");
            if (db == null || db.insert("t", null, values) < 0) write.append("db,");
        } catch (Throwable t) {
            write.append("db:").append(t.getClass().getSimpleName()).append(',');
        }
        try {
            if (!getSharedPreferences("p", MODE_PRIVATE).edit().putString("after", "1").commit()) write.append("prefs,");
        } catch (Throwable t) {
            write.append("prefs:").append(t.getClass().getSimpleName()).append(',');
        }
        try {
            writeText(new File(getFilesDir(), "after.txt"), "1");
        } catch (Throwable t) {
            write.append("files:").append(t.getClass().getSimpleName()).append(',');
        }
        try {
            if (!de().getSharedPreferences("de", MODE_PRIVATE).edit().putString("after", "1").commit()) write.append("de,");
        } catch (Throwable t) {
            write.append("de:").append(t.getClass().getSimpleName()).append(',');
        }
        try {
            writeText(new File(getExternalFilesDir(null), "after.txt"), "1");
        } catch (Throwable t) {
            write.append("ext:").append(t.getClass().getSimpleName()).append(',');
        }
        out.append(" write=").append(write.length() == 0 ? "ok" : write.toString());
        done("read", out);
    }

    private void done(String what, StringBuilder out) {
        String ssaid = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        Log.d(TAG, what + " uid=" + Process.myUid() + " ssaid=" + ssaid + out);
        finish();
    }

    private static void writeText(File file, String text) throws Exception {
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(text.getBytes("UTF-8"));
            out.getFD().sync();
        } finally {
            out.close();
        }
    }

    private static String readText(File file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buffer = new byte[256];
            int n = in.read(buffer);
            return n <= 0 ? "" : new String(buffer, 0, n, "UTF-8");
        } finally {
            in.close();
        }
    }
}
