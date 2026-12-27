package com.rtrlink.android;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Tyre pressure history, alert history and the service log, stored on this phone only. */
final class AppDatabase extends SQLiteOpenHelper {
    static final class TyreReading { long time; boolean rear; double psi; int temperature; }
    static final class ServiceEntry { long id; long time; int km; String note; }
    static final class AlertEntry { long time; String title; String detail; }

    private static final long DAY_MS = 24 * 60 * 60_000L;
    private static AppDatabase instance;

    static synchronized AppDatabase get(Context context) {
        if (instance == null) instance = new AppDatabase(context.getApplicationContext());
        return instance;
    }

    private AppDatabase(Context context) { super(context, "rtr_link.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE tyre (time INTEGER, rear INTEGER, psi REAL, temperature INTEGER)");
        db.execSQL("CREATE INDEX tyre_time ON tyre (time)");
        db.execSQL("CREATE TABLE service (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER, km INTEGER, note TEXT)");
        db.execSQL("CREATE TABLE alert (time INTEGER, title TEXT, detail TEXT)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) { }

    void addTyre(boolean rear, double psi, int temperature) {
        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("time", now); v.put("rear", rear ? 1 : 0); v.put("psi", psi); v.put("temperature", temperature);
        SQLiteDatabase db = getWritableDatabase();
        db.insert("tyre", null, v);
        db.delete("tyre", "time < ?", new String[] {Long.toString(now - 31 * DAY_MS)});
    }

    List<TyreReading> tyreHistory(int days) {
        List<TyreReading> out = new ArrayList<>();
        String since = Long.toString(System.currentTimeMillis() - days * DAY_MS);
        try (Cursor c = getReadableDatabase().rawQuery("SELECT time, rear, psi, temperature FROM tyre WHERE time >= ? ORDER BY time", new String[] {since})) {
            while (c.moveToNext()) {
                TyreReading r = new TyreReading();
                r.time = c.getLong(0); r.rear = c.getInt(1) == 1; r.psi = c.getDouble(2); r.temperature = c.getInt(3);
                out.add(r);
            }
        }
        return out;
    }

    void addService(long time, int km, String note) {
        ContentValues v = new ContentValues();
        v.put("time", time); v.put("km", km); v.put("note", note);
        getWritableDatabase().insert("service", null, v);
    }

    void deleteService(long id) { getWritableDatabase().delete("service", "id = ?", new String[] {Long.toString(id)}); }

    List<ServiceEntry> serviceHistory() {
        List<ServiceEntry> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, time, km, note FROM service ORDER BY km DESC, time DESC", null)) {
            while (c.moveToNext()) {
                ServiceEntry e = new ServiceEntry();
                e.id = c.getLong(0); e.time = c.getLong(1); e.km = c.getInt(2); e.note = c.getString(3);
                out.add(e);
            }
        }
        return out;
    }

    void addAlert(String title, String detail) {
        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("time", now); v.put("title", title); v.put("detail", detail);
        SQLiteDatabase db = getWritableDatabase();
        db.insert("alert", null, v);
        db.delete("alert", "time < ?", new String[] {Long.toString(now - 30 * DAY_MS)});
    }

    List<AlertEntry> recentAlerts(int limit) {
        List<AlertEntry> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT time, title, detail FROM alert ORDER BY time DESC LIMIT " + limit, null)) {
            while (c.moveToNext()) {
                AlertEntry e = new AlertEntry();
                e.time = c.getLong(0); e.title = c.getString(1); e.detail = c.getString(2);
                out.add(e);
            }
        }
        return out;
    }
}
