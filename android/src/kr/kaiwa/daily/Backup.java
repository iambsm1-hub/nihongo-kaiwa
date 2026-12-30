package kr.kaiwa.daily;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 학습 기록을 다운로드 폴더에 파일로 남긴다. 안드로이드 10부터는 권한 없이 쓸 수 있고 앱을 지워도 파일은 남는다. */
class Backup {
  static final int KEEP = 4;
  static final String DIR = "Download/일본어 매일 회화/";

  static SharedPreferences prefs(Context c) { return c.getSharedPreferences("backup", Context.MODE_PRIVATE); }
  static boolean auto() { return Build.VERSION.SDK_INT >= 29; }
  static String name() { return "일본어회화-기록-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".json"; }
  static void done(Context c) { prefs(c).edit().putLong("last", System.currentTimeMillis()).apply(); }

  static void write(ContentResolver r, Uri u, String json) throws IOException {
    try (OutputStream o = r.openOutputStream(u)) { if (o == null) throw new IOException("open"); o.write(json.getBytes("UTF-8")); }
  }

  static boolean save(Context c, String json) {
    if (!auto() || json == null || json.isEmpty()) return false;
    ContentResolver r = c.getContentResolver();
    Uri all = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), u = null;
    try {
      ContentValues v = new ContentValues();
      v.put(MediaStore.MediaColumns.DISPLAY_NAME, name());
      v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
      v.put(MediaStore.MediaColumns.RELATIVE_PATH, DIR);
      v.put(MediaStore.MediaColumns.IS_PENDING, 1);
      u = r.insert(all, v);
      if (u == null) return false;
      write(r, u, json);
      v.clear();
      v.put(MediaStore.MediaColumns.IS_PENDING, 0);
      if (r.update(u, v, null, null) != 1) throw new IOException("pending");
    } catch (IOException | RuntimeException e) {
      if (u != null) try { r.delete(u, null, null); } catch (RuntimeException x) { /* 못 지운 임시 파일은 안드로이드가 며칠 뒤 정리한다 */ }
      return false;
    }
    done(c);
    try { trim(r, all); } catch (RuntimeException e) { /* 오래된 파일을 못 지워도 새 백업은 끝났다 */ }
    return true;
  }

  /** 이 앱이 만든 백업 가운데 최근 것만 남긴다. 다른 앱이나 지우기 전의 앱이 만든 파일은 보이지도, 지워지지도 않는다. */
  private static void trim(ContentResolver r, Uri all) {
    List<Long> old = new ArrayList<Long>();
    try (Cursor q = r.query(all, new String[] {MediaStore.MediaColumns._ID}, MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=?", new String[] {DIR, "kr.kaiwa.daily"}, MediaStore.MediaColumns._ID + " DESC")) {
      for (int i = 0; q != null && q.moveToNext(); i++) if (i >= KEEP) old.add(q.getLong(0));
    }
    for (long id : old) r.delete(ContentUris.withAppendedId(all, id), null, null);
  }
}
