package es.ligera.yt;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Historial local de vídeos vistos (SQLite del sistema, sin red).
 * Alimenta la fila «Seguir viendo» y las sugerencias «porque has visto…».
 */
public class HistoryStore extends SQLiteOpenHelper {

    private static HistoryStore instance;

    public static synchronized HistoryStore get(Context ctx) {
        if (instance == null) instance = new HistoryStore(ctx.getApplicationContext());
        return instance;
    }

    private HistoryStore(Context ctx) {
        super(ctx, "ytligera.db", null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE history (" +
                "video_id TEXT PRIMARY KEY, title TEXT, channel TEXT, meta TEXT," +
                "watched_at INTEGER, play_count INTEGER, last_pos_ms INTEGER)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldV, int newV) { }

    public synchronized void record(String id, String title, String channel, String meta) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("title", title); cv.put("channel", channel); cv.put("meta", meta);
        cv.put("watched_at", System.currentTimeMillis());
        // Sin ON CONFLICT DO UPDATE: el SQLite de Android 9 es anterior a 3.24.
        int updated = db.update("history", cv, "video_id=?", new String[]{id});
        if (updated == 0) {
            cv.put("video_id", id); cv.put("play_count", 1); cv.put("last_pos_ms", 0);
            db.insert("history", null, cv);
        } else {
            db.execSQL("UPDATE history SET play_count=play_count+1 WHERE video_id=?", new Object[]{id});
        }
        db.close();
    }

    public synchronized void savePosition(String id, long posMs) {
        if (id == null) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("last_pos_ms", posMs);
        db.update("history", cv, "video_id=?", new String[]{id});
        db.close();
    }

    public synchronized long resumePositionMs(String id) {
        SQLiteDatabase db = getReadableDatabase();
        long pos = 0;
        Cursor c = db.query("history", new String[]{"last_pos_ms"}, "video_id=?",
                new String[]{id}, null, null, null);
        if (c.moveToFirst()) pos = c.getLong(0);
        c.close(); db.close();
        return pos;
    }

    static class Entry {
        String id, title = "", channel = "", meta = "";
        long watchedAt, lastPosMs;
    }

    public synchronized List<Entry> recent(int limit) {
        List<Entry> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("history",
                new String[]{"video_id", "title", "channel", "meta", "watched_at", "last_pos_ms"},
                null, null, null, null, "watched_at DESC", String.valueOf(limit));
        while (c.moveToNext()) {
            Entry e = new Entry();
            e.id = c.getString(0); e.title = nz(c.getString(1));
            e.channel = nz(c.getString(2)); e.meta = nz(c.getString(3));
            e.watchedAt = c.getLong(4); e.lastPosMs = c.getLong(5);
            out.add(e);
        }
        c.close(); db.close();
        return out;
    }

    public synchronized Set<String> watchedIds() {
        Set<String> out = new HashSet<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("history", new String[]{"video_id"}, null, null, null, null, null);
        while (c.moveToNext()) out.add(c.getString(0));
        c.close(); db.close();
        return out;
    }

    public synchronized List<String> topChannels(int limit) {
        List<String> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery("SELECT channel, COUNT(*) c FROM history " +
                "WHERE channel IS NOT NULL AND channel<>'' GROUP BY channel ORDER BY c DESC, MAX(watched_at) DESC LIMIT ?",
                new String[]{String.valueOf(limit)});
        while (c.moveToNext()) out.add(c.getString(0));
        c.close(); db.close();
        return out;
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
