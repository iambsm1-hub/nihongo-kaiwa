package kr.kaiwa.daily;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import java.util.TimeZone;
import org.json.JSONException;
import org.json.JSONObject;

/** 학습 알람: 설정 저장, 예약, 울림, 재부팅 뒤 다시 예약. */
public class Alarm extends BroadcastReceiver {
  private static final String RING = "kr.kaiwa.daily.RING", QUIET = "kr.kaiwa.daily.QUIET", SNOOZE = "kr.kaiwa.daily.SNOOZE", OFF = "kr.kaiwa.daily.OFF";
  private static final int ID = 7;
  private static final int FLAGS = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

  static SharedPreferences prefs(Context c) { return c.getSharedPreferences("alarm", Context.MODE_PRIVATE); }

  /** 화면에서 온 값은 범위를 벗어나면 기본값으로 바꾼다. */
  static JSONObject config(String s) {
    JSONObject r = new JSONObject();
    try {
      JSONObject o;
      try { o = new JSONObject(s); } catch (JSONException e) { o = new JSONObject(); }
      int h = o.optInt("h", 7), m = o.optInt("m", 0), days = o.optInt("days", 127), again = o.optInt("again", 10);
      String sound = o.optString("sound", "alarm");
      r.put("on", o.optBoolean("on", false));
      r.put("h", h >= 0 && h < 24 ? h : 7);
      r.put("m", m >= 0 && m < 60 ? m : 0);
      r.put("days", days > 0 && days < 128 ? days : 127);
      r.put("again", again >= 0 && again <= 60 ? again : 10);
      r.put("sound", "chime".equals(sound) || "vib".equals(sound) ? sound : "alarm");
      r.put("auto", o.optBoolean("auto", true));
      r.put("self", o.optBoolean("self", false));
    } catch (JSONException e) { throw new IllegalStateException(e); }
    return r;
  }

  static JSONObject config(Context c) { return config(prefs(c).getString("cfg", "{}")); }

  /** 화면에 보여 줄 현재 상태. */
  static String status(Context c) {
    try {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      JSONObject r = new JSONObject();
      r.put("cfg", config(c));
      r.put("next", prefs(c).getLong("next", 0));
      r.put("notif", nm.areNotificationsEnabled());
      r.put("exact", exact(c));
      r.put("full", Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent());
      return r.toString();
    } catch (JSONException e) { return "{}"; }
  }

  static boolean exact(Context c) {
    return Build.VERSION.SDK_INT < 31 || ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).canScheduleExactAlarms();
  }

  static void set(Context c, String cfg) {
    prefs(c).edit().putString("cfg", config(cfg).toString()).putLong("snooze", 0).putInt("count", 0).commit();
    schedule(c);
  }

  /** 다음 알람 하나만 예약한다. 울릴 때마다 그다음 것을 다시 예약한다. */
  static void schedule(Context c) {
    SharedPreferences p = prefs(c);
    JSONObject f = config(c);
    long now = System.currentTimeMillis();
    long regular = f.optBoolean("on") ? Plan.nextRegular(now, f.optInt("h"), f.optInt("m"), f.optInt("days"), TimeZone.getDefault()) : 0;
    long t = Plan.next(now, regular, p.getLong("snooze", 0));
    p.edit().putLong("next", t).commit();
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    PendingIntent pi = broadcast(c, RING, 1);
    am.cancel(pi);
    if (t == 0) return;
    if (exact(c)) am.setAlarmClock(new AlarmManager.AlarmClockInfo(t, activity(c, null, 4)), pi);
    else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
  }

  static void snooze(Context c, long millis, int count) {
    prefs(c).edit().putLong("snooze", System.currentTimeMillis() + millis).putInt("count", count).commit();
    clear(c);
    schedule(c);
  }

  /** 학습을 시작했거나 오늘은 끄기로 했을 때: 소리와 다시 알림을 멈춘다. */
  static void done(Context c) {
    prefs(c).edit().putLong("snooze", 0).putInt("count", 0).commit();
    clear(c);
    schedule(c);
  }

  static boolean ringing(Context c) { return prefs(c).getBoolean("ringing", false); }

  private static void clear(Context c) {
    prefs(c).edit().putBoolean("ringing", false).commit();
    ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(ID);
    ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(broadcast(c, QUIET, 5));
  }

  @Override public void onReceive(Context c, Intent i) {
    String a = i.getAction();
    if (RING.equals(a)) ring(c);
    else if (QUIET.equals(a)) { if (ringing(c)) show(c, "quiet"); }
    else if (SNOOZE.equals(a)) snooze(c, snoozeMinutes(c) * 60000L, 0);
    else if (OFF.equals(a)) done(c);
    else schedule(c); // 재부팅, 앱 업데이트, 시각이나 시간대 변경
  }

  static int snoozeMinutes(Context c) { int n = config(c).optInt("again"); return n > 0 ? n : 10; }

  private static void ring(Context c) {
    SharedPreferences p = prefs(c);
    JSONObject f = config(c);
    long now = System.currentTimeMillis(), again;
    int n = Plan.count(now, p.getLong("snooze", 0), p.getInt("count", 0));
    again = Plan.again(now, f.optInt("again"), n);
    p.edit().putLong("snooze", again).putInt("count", again == 0 ? 0 : n + 1).putBoolean("ringing", true).commit();
    schedule(c);
    show(c, f.optString("sound"));
    if ("alarm".equals(f.optString("sound"))) // 알람음은 끝없이 반복되는 파일일 수 있어 1분 뒤 소리만 끈다
      ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, now + 60000, broadcast(c, QUIET, 5));
  }

  private static void show(Context c, String sound) {
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    boolean quiet = "quiet".equals(sound);
    Uri uri = quiet || "vib".equals(sound) ? null : RingtoneManager.getDefaultUri("chime".equals(sound) ? RingtoneManager.TYPE_NOTIFICATION : RingtoneManager.TYPE_ALARM);
    AudioAttributes at = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
    long[] vib = {0, 600, 400, 600, 400, 600};
    Notification.Builder b;
    if (Build.VERSION.SDK_INT >= 26) {
      String name = quiet ? "학습 알람 (소리 멈춤)" : "chime".equals(sound) ? "학습 알람 (짧은 알림음)" : "vib".equals(sound) ? "학습 알람 (진동)" : "학습 알람 (알람음)";
      NotificationChannel ch = new NotificationChannel(sound, name, quiet ? NotificationManager.IMPORTANCE_LOW : NotificationManager.IMPORTANCE_HIGH);
      ch.setSound(uri, uri == null ? null : at);
      ch.enableVibration(!quiet);
      if (!quiet) ch.setVibrationPattern(vib);
      ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
      nm.createNotificationChannel(ch);
      b = new Notification.Builder(c, sound);
    } else {
      b = new Notification.Builder(c).setPriority(quiet ? Notification.PRIORITY_LOW : Notification.PRIORITY_MAX);
      if (uri != null) b.setSound(uri, at);
      if (!quiet) b.setVibrate(vib);
    }
    b.setSmallIcon(R.drawable.ic_note).setColor(0xffd13f0e)
      .setContentTitle("일본어 공부할 시간입니다").setContentText("누르면 오늘 배울 내용이 바로 열립니다.")
      .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC).setAutoCancel(true)
      .setContentIntent(activity(c, "start", 2))
      .addAction(new Notification.Action.Builder(null, snoozeMinutes(c) + "분 뒤에 다시", broadcast(c, SNOOZE, 6)).build())
      .addAction(new Notification.Action.Builder(null, "오늘은 끄기", broadcast(c, OFF, 8)).build());
    if (!quiet) b.setFullScreenIntent(activity(c, "wake", 3), true); // 화면이 꺼져 있으면 알람 화면을 띄운다
    nm.cancel(ID);
    nm.notify(ID, b.build());
  }

  private static PendingIntent broadcast(Context c, String action, int code) {
    return PendingIntent.getBroadcast(c, code, new Intent(c, Alarm.class).setAction(action), FLAGS);
  }

  private static PendingIntent activity(Context c, String go, int code) {
    Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    if (go != null) i.setAction("kr.kaiwa.daily.GO_" + go).putExtra("go", go);
    return PendingIntent.getActivity(c, code, i, FLAGS);
  }
}
