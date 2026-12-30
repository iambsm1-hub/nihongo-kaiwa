package kr.kaiwa.daily;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/** 홈 화면 위젯: 오늘 남은 복습 수와 이어 할 곳. 화면(index.html)이 넘겨준 날짜별 예상 수에서 오늘 것을 골라 쓴다. */
public class Widget extends AppWidgetProvider {
  static SharedPreferences prefs(Context c) { return c.getSharedPreferences("widget", Context.MODE_PRIVATE); }

  static void set(Context c, String json) {
    if (json == null || json.length() > 4000 || json.equals(prefs(c).getString("d", ""))) return;
    prefs(c).edit().putString("d", json).apply();
    AppWidgetManager m = AppWidgetManager.getInstance(c);
    if (m != null) draw(c, m, m.getAppWidgetIds(new ComponentName(c, Widget.class)));
  }

  /** 오늘 남은 복습 수. 넘겨받은 날짜가 모두 지났으면 마지막 날의 수, 받은 것이 없으면 -1. 날짜 글자는 순서대로 비교된다. */
  static int count(String json, String today) {
    try {
      JSONObject d = new JSONObject(json).getJSONObject("days");
      if (d.has(today)) return d.getInt(today);
      String last = "";
      for (Iterator<String> i = d.keys(); i.hasNext(); ) { String k = i.next(); if (k.compareTo(today) < 0 && k.compareTo(last) > 0) last = k; }
      return last.isEmpty() ? -1 : d.getInt(last);
    } catch (JSONException e) { return -1; }
  }

  @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { draw(c, m, ids); }

  private static void draw(Context c, AppWidgetManager m, int[] ids) {
    if (ids == null || ids.length == 0) return;
    String json = prefs(c).getString("d", "{}"), go;
    try { go = new JSONObject(json).optString("go"); } catch (JSONException e) { go = ""; }
    int n = count(json, new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
    RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
    v.setTextViewText(R.id.w_label, n == 0 ? "오늘 복습 완료" : "오늘 남은 복습");
    v.setTextViewText(R.id.w_count, n < 0 ? "\u2013" : n == 0 ? "\u2713" : n + "개");
    v.setTextViewText(R.id.w_where, go.isEmpty() ? "앱을 한 번 열어 주세요" : go);
    v.setOnClickPendingIntent(R.id.w_go, open(c, "cont", 21));
    v.setOnClickPendingIntent(R.id.w_review, open(c, "review", 22));
    m.updateAppWidget(ids, v);
  }

  private static PendingIntent open(Context c, String go, int code) {
    return PendingIntent.getActivity(c, code, new Intent(c, MainActivity.class).setAction("kr.kaiwa.daily.GO." + go).putExtra("go", go).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }
}
