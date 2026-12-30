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
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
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

/** 화면이 꺼져도 문장을 이어 읽는 재생기. 이어폰 버튼과 알림의 버튼으로 멈춤·다음·다시를 할 수 있다. 읽을 순서는 화면(index.html)이 정해 넘기고, 여기서는 차례로 소리만 낸다. */
public class Player extends Service implements AudioManager.OnAudioFocusChangeListener {
  private static final int ID = 31;
  private static final String CH = "player", STOP = "kr.kaiwa.daily.PLAYER_STOP", DO = "kr.kaiwa.daily.PLAYER_";
  private static volatile Player live;      // 재생 중인 서비스
  private static volatile JSONObject next;  // 다음에 틀 목록
  private static volatile String err = "";
  private static volatile int at = -1;      // 지금 읽는 문장 번호
  private static volatile int stepNo = -1;  // 지금 읽는 차례
  private static volatile boolean held;     // 잠시 멈춤
  private static volatile long until;

  /** 목록을 틀기 시작한다. {steps:[{t 글, l ja|ko, g 뒤에 쉴 밀리초, i 문장 번호, b 건너뛰기 단위}], rate, min 멈출 때까지의 분, name} */
  static void start(Context c, String json) {
    err = "";
    try {
      JSONObject o = new JSONObject(json);
      if (o.getJSONArray("steps").length() == 0) return;
      next = o;
      at = stepNo = 0;
      held = false;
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

  /** 화면의 버튼: next 다음 것, prev 다시 듣기, pause 멈춤과 계속. */
  static void press(final String cmd) {
    final Player p = live;
    if (p != null) p.ui.post(new Runnable() { @Override public void run() { p.key(cmd); } });
  }

  static String status() {
    boolean on = at >= 0;
    return "{\"on\":" + on + ",\"i\":" + at + ",\"k\":" + (on ? stepNo : -1) + ",\"pause\":" + (on && held) + ",\"left\":" + (on ? Math.max(0, until - SystemClock.elapsedRealtime()) : 0) + ",\"err\":\"" + err + "\"}";
  }

  private final Handler ui = new Handler(Looper.getMainLooper());
  private final BroadcastReceiver unplug = new BroadcastReceiver() { // 이어폰이 빠지면 스피커로 새지 않게 잠시 멈춘다
    @Override public void onReceive(Context c, Intent i) { hold(true); }
  };
  private TextToSpeech tts;
  private PowerManager.WakeLock lock;
  private MediaSession media;
  private AudioTrack quiet; // 소리 없는 재생. 이어폰 버튼은 직접 소리를 낸 앱에 전달되는데, 읽는 소리는 음성 앱이 내기 때문에 필요하다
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
    try {
      media = new MediaSession(this, "kaiwa");
      media.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
      media.setCallback(new MediaSession.Callback() {
        @Override public void onPlay() { hold(false); }
        @Override public void onPause() { hold(true); }
        @Override public void onStop() { end(""); }
        @Override public void onSkipToNext() { key("next"); }
        @Override public void onSkipToPrevious() { key("prev"); }
      }, ui);
      quiet = new AudioTrack(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        new AudioFormat.Builder().setSampleRate(8000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(), 16000, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE);
      quiet.write(new byte[16000], 0, 16000);
      quiet.setLoopPoints(0, 8000, -1);
    } catch (RuntimeException e) { quiet = null; } // 버튼만 안 될 뿐 읽기는 된다
  }

  @Override public int onStartCommand(Intent i, int flags, int id) {
    JSONObject o = next;
    try {
      if (o != null) name = o.optString("name");
      if (Build.VERSION.SDK_INT >= 29) startForeground(ID, note(""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK); else startForeground(ID, note(""));
    } catch (RuntimeException e) { end("start"); return START_NOT_STICKY; }
    if (i != null && STOP.equals(i.getAction()) || o == null && !(i != null && i.getAction() != null && i.getAction().startsWith(DO) && steps != null && !over)) { end(""); return START_NOT_STICKY; }
    if (o == null) { key(i.getAction().substring(DO.length())); return START_NOT_STICKY; } // 알림의 버튼
    next = null;
    steps = o.optJSONArray("steps");
    rate = (float) o.optDouble("rate", 1);
    k = fails = 0;
    over = false;
    held = false;
    run++;
    if (((AudioManager) getSystemService(AUDIO_SERVICE)).requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { end("busy"); return START_NOT_STICKY; } // 통화 중
    lock.acquire(until - SystemClock.elapsedRealtime() + 60000);
    sound(true);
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
    if (over || held || steps == null) return;
    if (k >= steps.length()) k = 0; // 끝까지 읽으면 정한 시간까지 처음부터 되풀이한다
    JSONObject s = steps.optJSONObject(k);
    if (s == null) { end("start"); return; }
    int i = s.optInt("i");
    stepNo = k;
    stepAt = SystemClock.elapsedRealtime();
    boolean first = k == 0 || steps.optJSONObject(k - 1).optInt("i") != i;
    if (first && SystemClock.elapsedRealtime() >= until) { end(""); return; } // 문장 가운데서 끊지 않는다
    boolean ko = "ko".equals(s.optString("l"));
    if (ko && !korean) { k++; later(0); return; }
    if (first) { at = i; now = s.optString("t"); show(); }
    tts.setLanguage(ko ? Locale.KOREA : Locale.JAPAN);
    tts.setSpeechRate(ko ? 1 : rate);
    if (tts.speak(s.optString("t"), TextToSpeech.QUEUE_FLUSH, null, run + ":" + k) != TextToSpeech.SUCCESS) said(run + ":" + k, false);
  }

  private String now = "";
  private void show() {
    ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(ID, note(now));
    if (media == null) return;
    media.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, now).putString(MediaMetadata.METADATA_KEY_ARTIST, name).build());
    media.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
      .setState(held ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, held ? 0 : 1).build());
  }
  private void sound(boolean on) {
    if (media != null) media.setActive(!over);
    try { if (quiet != null) { if (on) quiet.play(); else quiet.pause(); } } catch (IllegalStateException e) { /* 버튼만 안 될 뿐 읽기는 된다 */ }
  }

  private void key(String cmd) {
    if (over || steps == null || at < 0) return;
    if (cmd.equals("pause")) { hold(!held); return; }
    k = seek(steps, Math.min(stepNo, steps.length() - 1), cmd.equals("next"), SystemClock.elapsedRealtime() - stepAt < 1500);
    at = steps.optJSONObject(k).optInt("i");
    stepNo = k;
    fails = 0;
    if (held) { hold(false); return; }
    run++;
    if (ready) { tts.stop(); jump(); }
  }
  /** 읽던 소리가 멈춘 뒤에 옮긴 곳을 읽는다. */
  private void jump() { JSONObject s = steps.optJSONObject(k); now = s == null ? "" : s.optString("t"); show(); later(120); }

  private static int unit(JSONArray a, int i) { JSONObject o = a.optJSONObject(i); return o == null ? -1 : o.optInt("b", o.optInt("i")); }
  /** 다음은 다음 덩어리의 처음. 다시는 지금 덩어리의 처음이고, 막 시작했으면 하나 앞 덩어리의 처음. */
  static int seek(JSONArray a, int k, boolean fwd, boolean fresh) {
    int n = a.length(), b = unit(a, k);
    if (fwd) { while (k < n && unit(a, k) == b) k++; return k % n; }
    int f = k;
    while (f > 0 && unit(a, f - 1) == b) f--;
    if (k > f || !fresh || f == 0) return f;
    b = unit(a, --f);
    while (f > 0 && unit(a, f - 1) == b) f--;
    return f;
  }

  /** 잠시 멈추거나 계속한다. 10분 넘게 멈춰 두면 끝낸다. */
  private void hold(boolean h) {
    if (over || steps == null || h == held) return;
    AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
    if (!h && am.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
    held = h;
    cut = false;
    run++;
    final int my = run;
    if (h) {
      k = Math.max(0, Math.min(stepNo, steps.length() - 1)); // 읽던 마디부터 다시 읽는다
      if (tts != null) tts.stop();
      sound(false);
      show();
      heldAt = SystemClock.elapsedRealtime();
      lock.acquire(11 * 60000L);
      ui.postDelayed(new Runnable() { @Override public void run() { if (my == run && held) end(""); } }, 10 * 60000L);
    } else {
      until += SystemClock.elapsedRealtime() - heldAt; // 멈춘 동안은 시간에 넣지 않는다
      lock.acquire(Math.max(0, until - SystemClock.elapsedRealtime()) + 60000);
      sound(true);
      if (ready) jump(); else show();
    }
  }
  private long heldAt, stepAt;
  private boolean cut; // 다른 소리 때문에 멈췄다. 그 소리가 끝나면 저절로 잇는다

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

  @Override public void onAudioFocusChange(final int f) { ui.post(new Runnable() { @Override public void run() { if (f == AudioManager.AUDIOFOCUS_LOSS) end(""); else if (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT && !held) { hold(true); cut = true; } else if (f == AudioManager.AUDIOFOCUS_GAIN && held && cut) hold(false); } }); }

  private Notification note(String t) {
    PendingIntent app = PendingIntent.getActivity(this, 32, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    PendingIntent off = PendingIntent.getService(this, 33, new Intent(this, Player.class).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CH) : new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);
    b.addAction(act("prev", "다시", 34)).addAction(act("pause", held ? "계속" : "잠시 멈춤", 35)).addAction(act("next", "다음", 36));
    Notification.MediaStyle m = new Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2);
    if (media != null) m.setMediaSession(media.getSessionToken());
    return b.setStyle(m).setSmallIcon(R.drawable.ic_note).setColor(0xffd13f0e).setContentTitle(name.isEmpty() ? "틀어 놓고 듣기" : name).setContentText(t)
      .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(app)
      .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource("android", android.R.drawable.ic_menu_close_clear_cancel), "그만하기", off).build()).build();
  }
  private Notification.Action act(String cmd, String name, int id) {
    int icon = cmd.equals("prev") ? android.R.drawable.ic_media_previous : cmd.equals("next") ? android.R.drawable.ic_media_next : held ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause;
    return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource("android", icon), name, PendingIntent.getService(this, id, new Intent(this, Player.class).setAction(DO + cmd), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build();
  }

  private void end(String why) {
    if (over && why.isEmpty()) { stopSelf(); return; }
    over = true;
    run++;
    held = false;
    if (next == null) at = stepNo = -1;
    sound(false);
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
    if (media != null) media.release();
    if (quiet != null) quiet.release();
    if (tts != null) { tts.shutdown(); tts = null; }
    if (lock.isHeld()) lock.release();
    super.onDestroy();
  }
}
