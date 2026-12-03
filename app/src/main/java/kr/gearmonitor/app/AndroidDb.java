package kr.gearmonitor.app;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import kr.gearmonitor.core.Db;

/** 안드로이드 SQLite로 Db 창구를 구현 */
public final class AndroidDb extends SQLiteOpenHelper implements Db {
    private final SQLiteDatabase db;

    public AndroidDb(Context ctx) {
        super(ctx, "monitor.db", null, 1);
        db = getWritableDatabase();
    }

    @Override public void onCreate(SQLiteDatabase d) { /* 표는 Store가 만듦 */ }

    @Override public void onUpgrade(SQLiteDatabase d, int oldV, int newV) { /* Store가 필요한 열을 확인 */ }

    private static void bind(SQLiteStatement s, Object[] args) {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            int idx = i + 1;
            if (a == null) s.bindNull(idx);
            else if (a instanceof Boolean) s.bindLong(idx, ((Boolean) a) ? 1 : 0);
            else if (a instanceof Long || a instanceof Integer || a instanceof Short || a instanceof Byte) s.bindLong(idx, ((Number) a).longValue());
            else if (a instanceof Double || a instanceof Float) s.bindDouble(idx, ((Number) a).doubleValue());
            else s.bindString(idx, a.toString());
        }
    }

    @Override
    public void exec(String sql, Object... args) {
        if (args == null || args.length == 0) {
            db.execSQL(sql);
            return;
        }
        SQLiteStatement s = db.compileStatement(sql);
        try {
            bind(s, args);
            s.execute();
        } finally {
            s.close();
        }
    }

    @Override
    public long insert(String sql, Object... args) {
        SQLiteStatement s = db.compileStatement(sql);
        try {
            bind(s, args == null ? new Object[0] : args);
            return s.executeInsert();
        } finally {
            s.close();
        }
    }

    @Override
    public List<Map<String, Object>> query(String sql, Object... args) {
        String[] sa = new String[args == null ? 0 : args.length];
        for (int i = 0; i < sa.length; i++) sa[i] = args[i] == null ? "" : args[i].toString();
        List<Map<String, Object>> out = new ArrayList<>();
        Cursor c = db.rawQuery(sql, sa);
        try {
            String[] cols = c.getColumnNames();
            while (c.moveToNext()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 0; i < cols.length; i++) {
                    switch (c.getType(i)) {
                        case Cursor.FIELD_TYPE_NULL: row.put(cols[i], null); break;
                        case Cursor.FIELD_TYPE_INTEGER: row.put(cols[i], c.getLong(i)); break;
                        case Cursor.FIELD_TYPE_FLOAT: row.put(cols[i], c.getDouble(i)); break;
                        default: row.put(cols[i], c.getString(i));
                    }
                }
                out.add(row);
            }
        } finally {
            c.close();
        }
        return out;
    }

    @Override public void begin() { db.beginTransaction(); }

    @Override
    public void commit() {
        db.setTransactionSuccessful();
        db.endTransaction();
    }
}
