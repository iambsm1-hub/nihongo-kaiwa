package kr.kaiwa.daily;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 화면이 꺼져도 문장을 이어 읽는 재생기. 읽을 순서는 화면(index.html)이 정해 넘기고, 여기서는 차례로 소리만 낸다. */
public class Player extends Service implements AudioManager.OnAudioFocusChangeListener {
  private static final int ID = 31;
  private static final String CH = "player", STOP = "kr.kaiwa.daily.PLAYER_STOP";
  private static volatile Player live;      // 재생 중인 서비스
  private static volatile JSONObject next;  // 다음에 틀 목록
  private static volatile String err = "";
  private static volatile int at = -1;      // 지금 읽는 문장 번호
  private static volatile long until;

  /** 목록을 틀기 시작한다. {steps:[{t 글, l ja|ko, g 뒤에 쉴 밀리초, i 문장 번호}], rate, min 멈출 때까지의 분, name} */
  static void start(Context c, String json) {
    err = "";
    try {
      JSONObject o = new JSONObject(json);
      if (o.getJSONArray("steps").length() == 0) return;
      next = o;
      at = 0;
      until = SystemClock.elapsedRealtime() + Math.max(1, Math.min(60, o.optInt("min", 30))) * 60000L;
      Intent i = new Intent(c, Player.class);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    } catch (JSONException | RuntimeException e) { next = null; at = -1; err = "start"; }
  }

  static void stop() {
    next = null; // 아직 시작 전이면 onStartCommand가 보고 그만둔다
    at = -1;
    final Player p = live;
    if (p != null) p.ui.post(new Runnable() { @Override public void run() { p.end(""); } });
  }

  static String status() {
    boolean on = at >= 0;
    return "{\"on\":" + on + ",\"i\":" + at + ",\"left\":" + (on ? Math.max(0, until - SystemClock.elapsedRealtime()) : 0) + ",\"err\":\"" + err + "\"}";
  }

  private final Handler ui = new Handler(Looper.getMainLooper());
  private final BroadcastReceiver unplug = new BroadcastReceiver() { // 이어폰이 빠지면 스피커로 새지 않게 멈춘다
    @Override public void onReceive(Context c, Intent i) { end(""); }
  };
  private TextToSpeech tts;
  private PowerManager.WakeLock lock;
  private JSONArray steps;
  private String name = "";
  private float rate = 1;
  private int k, run, fails;
  private boolean ready, korean, over;

  @Override public IBinder onBind(Intent i) { return null; }

  @Override public void onCreate() {
    super.onCreate();
    live = this;
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel ch = new NotificationChannel(CH, "틀어 놓고 듣기", NotificationManager.IMPORTANCE_LOW);
      ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
      ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
    }
    registerReceiver(unplug, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    lock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kaiwa:player");
    lock.setReferenceCounted(false);
  }

  @Override public int onStartCommand(Intent i, int flags, int id) {
    JSONObject o = next;
    try {
      if (o != null) name = o.optString("name");
      if (Build.VERSION.SDK_INT >= 29) startForeground(ID, note(""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK); else startForeground(ID, note(""));
    } catch (RuntimeException e) { end("start"); return START_NOT_STICKY; }
    if (i != null && STOP.equals(i.getAction()) || o == null) { end(""); return START_NOT_STICKY; }
    next = null;
    steps = o.optJSONArray("steps");
    rate = (float) o.optDouble("rate", 1);
    k = fails = 0;
    over = false;
    run++;
    if (((AudioManager) getSystemService(AUDIO_SERVICE)).requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { end("busy"); return START_NOT_STICKY; } // 통화 중
    lock.acquire(until - SystemClock.elapsedRealtime() + 60000);
    if (ready) step(); else if (tts == null) open();
    return START_NOT_STICKY;
  }

  private void open() {
    tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
      @Override public void onInit(final int s) { ui.post(new Runnable() { @Override public void run() {
        if (over || tts == null) return;
        if (s != TextToSpeech.SUCCESS || tts.isLanguageAvailable(Locale.JAPAN) < 0) { end("voice"); return; }
        korean = tts.isLanguageAvailable(Locale.KOREA) >= 0;
        tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
          @Override public void onStart(String id) {}
          @Override public void onDone(String id) { said(id, true); }
          @Override public void onError(String id) { said(id, false); }
        });
        ready = true;
        step();
      }}); }
    });
  }

  private void step() {
    if (over || steps == null) return;
    if (k >= steps.length()) k = 0; // 끝까지 읽으면 정한 시간까지 처음부터 되풀이한다
    JSONObject s = steps.optJSONObject(k);
    if (s == null) { end("start"); return; }
    int i = s.optInt("i");
    boolean first = k == 0 || steps.optJSONObject(k - 1).optInt("i") != i;
    if (first && SystemClock.elapsedRealtime() >= until) { end(""); return; } // 문장 가운데서 끊지 않는다
    boolean ko = "ko".equals(s.optString("l"));
    if (ko && !korean) { k++; later(0); return; }
    if (first) { at = i; ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(ID, note(s.optString("t"))); }
    tts.setLanguage(ko ? Locale.KOREA : Locale.JAPAN);
    tts.setSpeechRate(ko ? 1 : rate);
    if (tts.speak(s.optString("t"), TextToSpeech.QUEUE_FLUSH, null, run + ":" + k) != TextToSpeech.SUCCESS) said(run + ":" + k, false);
  }

  /** 한 마디를 다 읽었다. 이미 바뀐 목록의 소식은 버린다. */
  private void said(final String id, final boolean ok) {
    ui.post(new Runnable() { @Override public void run() {
      if (over || !id.equals(run + ":" + k)) return;
      fails = ok ? 0 : fails + 1;
      if (fails > 2) { end("voice"); return; }
      int g = steps.optJSONObject(k).optInt("g", 800);
      k++;
      later(g);
    }});
  }
  private void later(int ms) {
    final int my = run;
    ui.postDelayed(new Runnable() { @Override public void run() { if (my == run) step(); } }, ms);
  }

  @Override public void onAudioFocusChange(final int f) { ui.post(new Runnable() { @Override public void run() { if (f == AudioManager.AUDIOFOCUS_LOSS || f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) end(""); } }); }

  private Notification note(String t) {
    PendingIntent app = PendingIntent.getActivity(this, 32, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    PendingIntent off = PendingIntent.getService(this, 33, new Intent(this, Player.class).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CH) : new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);
    return b.setSmallIcon(R.drawable.ic_note).setColor(0xffd13f0e).setContentTitle(name.isEmpty() ? "틀어 놓고 듣기" : name).setContentText(t)
      .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(app)
      .addAction(new Notification.Action.Builder(null, "멈춤", off).build()).build();
  }

  private void end(String why) {
    if (over && why.isEmpty()) { stopSelf(); return; }
    over = true;
    run++;
    if (next == null) at = -1;
    if (!why.isEmpty()) err = why;
    if (tts != null) tts.stop();
    if (lock.isHeld()) lock.release();
    ((AudioManager) getSystemService(AUDIO_SERVICE)).abandonAudioFocus(this);
    if (next == null) stopSelf();
  }

  @Override public void onDestroy() {
    over = true;
    run++;
    if (live == this) live = null;
    if (next == null) at = -1;
    unregisterReceiver(unplug);
    if (tts != null) { tts.shutdown(); tts = null; }
    if (lock.isHeld()) lock.release();
    super.onDestroy();
  }
}
