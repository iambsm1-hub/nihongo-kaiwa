package kr.kaiwa.daily;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.provider.Settings;
import android.speech.tts.UtteranceProgressListener;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.util.ArrayList;
import java.util.Locale;
import org.json.JSONObject;

/** 앱 안에 넣어 둔 학습 화면(assets/index.html)을 띄우고, 휴대전화의 음성 읽기와 음성 인식을 연결한다. */
public class MainActivity extends Activity {
  private final Handler ui = new Handler(Looper.getMainLooper());
  private WebView web;
  private TextToSpeech tts;
  private int ttsState = 0; // 0 준비 중, 1 사용 가능, -1 일본어 음성 없음
  private SpeechRecognizer sr;
  private Updater updater;
  private boolean checking;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    if (android.os.Build.VERSION.SDK_INT >= 27) { // 흰 화면에 맞춰 아래 이동 막대도 흰색, 단추는 어둡게
      getWindow().setNavigationBarColor(0xffffffff);
      getWindow().getDecorView().setSystemUiVisibility(0x2000 | 0x10); // LIGHT_STATUS_BAR | LIGHT_NAVIGATION_BAR
    }
    try {
      updater = new Updater(new java.io.File(getFilesDir(), "update"), getString(R.string.update_url), getResources().getInteger(R.integer.content), getPackageManager().getPackageInfo(getPackageName(), 0).versionCode);
    } catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
    web = new WebView(this);
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setDomStorageEnabled(true); // 학습 기록
    web.getSettings().setTextZoom(100); // 글자 크기는 앱 설정에서 고른다
    web.setWebChromeClient(new WebChromeClient());
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return !url.startsWith("file:///android_asset/"); }
    });
    web.addJavascriptInterface(new Bridge(), "KaiwaApp");
    setContentView(web);
    tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
      @Override public void onInit(int s) {
        if (s != TextToSpeech.SUCCESS || tts == null) { ttsState = -1; return; }
        int r = tts.setLanguage(Locale.JAPAN);
        ttsState = r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED ? -1 : 1;
      }
    });
    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
      @Override public void onStart(String id) {}
      @Override public void onDone(String id) { send("tts", id, "done"); }
      @Override public void onError(String id) { send("tts", id, "error"); }
      @Override public void onStop(String id, boolean interrupted) { send("tts", id, "stop"); }
    });
    String go = b == null ? open(getIntent()) : null;
    if (b == null || web.restoreState(b) == null) web.loadUrl("file:///android_asset/index.html" + (go == null ? "" : "#" + go));
  }

  /** 알람에서 열었으면 보여 줄 화면 이름(start, wake)을, 그냥 열었으면 null을 돌려준다. */
  private String open(Intent i) {
    String go = i == null || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0 ? null : i.getStringExtra("go");
    if ("wake".equals(go) && !Alarm.ringing(this)) go = null; // 이미 끈 알람
    int over = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
    if ("wake".equals(go)) { getWindow().addFlags(over); return go; } // 잠금 화면 위에 띄운다
    if (Alarm.ringing(this)) Alarm.done(this);
    return "start".equals(go) || "cont".equals(go) || "review".equals(go) ? go : null;
  }

  @Override protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    String go = open(i);
    if (go != null) send("alarm", "go", go);
  }

  @Override protected void onResume() { super.onResume(); send("alarm", "resume", ""); if (System.currentTimeMillis() - updater.last() > 60000L) update(false); }

  /** 새 내용을 뒤에서 확인하고 내려받는다. 앱을 열 때마다 하되 1분에 한 번까지만 한다. */
  private void update(final boolean asked) {
    if (checking) return;
    checking = true;
    new Thread(new Runnable() { @Override public void run() {
      final String r = updater.check(System.currentTimeMillis());
      ui.post(new Runnable() { @Override public void run() { checking = false; send("upd", r, asked ? "asked" : ""); } });
    }}).start();
  }

  @Override protected void onStop() {
    super.onStop();
    if (!isChangingConfigurations() && !((android.os.PowerManager) getSystemService(POWER_SERVICE)).isInteractive() && !Alarm.ringing(this))
      getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
  }

  /** 휴대전화의 해당 설정 화면을 연다. 없는 기기에서는 앱 정보 화면을 연다. */
  private void settings(String action) {
    Uri me = Uri.parse("package:" + getPackageName());
    try {
      startActivity(action.equals("notif") ? new Intent("android.settings.APP_NOTIFICATION_SETTINGS").putExtra("android.provider.extra.APP_PACKAGE", getPackageName()).putExtra("app_package", getPackageName()).putExtra("app_uid", getApplicationInfo().uid)
        : new Intent(action.equals("full") ? "android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT" : "android.settings.REQUEST_SCHEDULE_EXACT_ALARM", me));
    } catch (RuntimeException e) { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me)); }
  }

  /** 화면 쪽 함수 __kaiwa(종류, 값, 값)를 부른다. */
  private void send(final String kind, final String a, final String c) {
    ui.post(new Runnable() { @Override public void run() {
      if (web != null) web.evaluateJavascript("window.__kaiwa&&__kaiwa(" + JSONObject.quote(kind) + "," + JSONObject.quote(a) + "," + JSONObject.quote(c) + ")", null);
    }});
  }

  private void startListening() {
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
      send("sr", "error", "ask");
      return;
    }
    if (!SpeechRecognizer.isRecognitionAvailable(this)) { send("sr", "error", "unavailable"); return; }
    if (sr != null) sr.destroy();
    sr = SpeechRecognizer.createSpeechRecognizer(this);
    sr.setRecognitionListener(new RecognitionListener() {
      private String first(Bundle r) {
        ArrayList<String> x = r == null ? null : r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return x == null || x.isEmpty() ? "" : x.get(0);
      }
      @Override public void onReadyForSpeech(Bundle p) {}
      @Override public void onBeginningOfSpeech() {}
      @Override public void onRmsChanged(float v) {}
      @Override public void onBufferReceived(byte[] v) {}
      @Override public void onEndOfSpeech() {}
      @Override public void onEvent(int t, Bundle p) {}
      @Override public void onPartialResults(Bundle r) { send("sr", "partial", first(r)); }
      @Override public void onResults(Bundle r) { send("sr", "final", first(r)); }
      @Override public void onError(int e) {
        send("sr", "error", e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ? "quiet"
          : e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ? "network"
          : e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ? "not_granted"
          : e == 12 || e == 13 ? "language" : String.valueOf(e)); // 12, 13: 일본어 미지원 또는 미설치
      }
    });
    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP");
    i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
    i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
    i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L);
    sr.startListening(i);
  }

  @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
    if (code == 2) { // 알림 권한. 두 번 거절하면 묻는 창이 더는 뜨지 않으므로 설정을 연다
      if ((r.length == 0 || r[0] != PackageManager.PERMISSION_GRANTED) && !shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS")) settings("notif");
      send("alarm", "perm", "");
      return;
    }
    send("sr", "permission", r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED ? "yes" : "no");
  }

  private static final int SAVE = 3, PICK = 4;
  private String pending; // 저장할 곳을 고르는 동안 들고 있는 기록

  /** 기록 백업 명령. 결과는 JSON으로 바로 돌려주고, 파일을 고르는 화면이 필요한 일은 나중에 send로 알린다. */
  private String backup(final String cmd, final String data) {
    String ok = "true";
    if (cmd.equals("save")) {
      if (Backup.auto()) ok = String.valueOf(Backup.save(this, data));
      else {
        ok = "\"ask\"";
        ui.post(new Runnable() { @Override public void run() { pending = data; ask(new Intent(Intent.ACTION_CREATE_DOCUMENT).putExtra(Intent.EXTRA_TITLE, Backup.name()).setType("application/json"), SAVE); } });
      }
    } else if (cmd.equals("pick")) ui.post(new Runnable() { @Override public void run() { ask(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), PICK); } });
    else if (cmd.equals("canpin")) ok = String.valueOf(Build.VERSION.SDK_INT >= 26 && android.appwidget.AppWidgetManager.getInstance(this).isRequestPinAppWidgetSupported());
    else if (cmd.equals("pin") && Build.VERSION.SDK_INT >= 26) android.appwidget.AppWidgetManager.getInstance(this).requestPinAppWidget(new android.content.ComponentName(this, Widget.class), null, null);
    return "{\"ok\":" + ok + ",\"auto\":" + Backup.auto() + ",\"last\":" + Backup.prefs(this).getLong("last", 0) + "}";
  }
  private void ask(Intent i, int code) {
    try { startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), code); } catch (RuntimeException e) { send("file", "", "err"); }
  }
  @Override protected void onActivityResult(final int code, int result, Intent i) {
    super.onActivityResult(code, result, i);
    final Uri u = result == RESULT_OK && i != null ? i.getData() : null;
    final String data = pending;
    pending = null;
    if (u == null || code != PICK && (code != SAVE || data == null)) return;
    new Thread(new Runnable() { @Override public void run() {
      try {
        if (code == SAVE) { Backup.write(getContentResolver(), u, data); Backup.done(MainActivity.this); send("file", "", "saved"); return; }
        try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
          if (in == null) throw new java.io.IOException("open");
          java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
          byte[] b = new byte[65536];
          for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > 20000000) throw new java.io.IOException("big"); } // 엉뚱한 큰 파일
          send("file", o.toString("UTF-8"), "text");
        }
      } catch (java.io.IOException | RuntimeException e) { send("file", "", "err"); }
    }}).start();
  }

  private android.media.MediaRecorder mic;
  private android.media.MediaPlayer play;
  private java.io.File voice() { return new java.io.File(getCacheDir(), "mine.m4a"); }

  /** 섀도잉에서 내 목소리를 녹음하고 다시 튼다. 파일은 하나만 두고 덮어쓰며 기기 밖으로 보내지 않는다. */
  private synchronized String record(String cmd) {
    if (cmd.equals("start")) {
      if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        ui.post(new Runnable() { @Override public void run() { requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1); } });
        return "ask";
      }
      stopMine(); stopMic();
      android.media.MediaRecorder m = new android.media.MediaRecorder();
      try {
        m.setAudioSource(android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION); // 스피커로 나온 원음을 줄여 준다
        m.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4);
        m.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC);
        m.setAudioSamplingRate(44100);
        m.setAudioEncodingBitRate(96000);
        m.setOutputFile(voice().getPath());
        m.prepare();
        m.start();
        mic = m;
        return "ok";
      } catch (java.io.IOException | RuntimeException e) { m.release(); return "fail"; }
    }
    if (cmd.equals("stop")) return stopMic() ? "ok" : "fail";
    stopMine();
    if (!cmd.equals("play")) return "ok";
    final android.media.MediaPlayer p = new android.media.MediaPlayer();
    try {
      p.setDataSource(voice().getPath());
      p.setOnCompletionListener(new android.media.MediaPlayer.OnCompletionListener() { @Override public void onCompletion(android.media.MediaPlayer x) { send("rec", "done", ""); } });
      p.setOnErrorListener(new android.media.MediaPlayer.OnErrorListener() { @Override public boolean onError(android.media.MediaPlayer x, int a, int b) { send("rec", "done", ""); return true; } });
      p.prepare();
      p.start();
      play = p;
      return "ok";
    } catch (java.io.IOException | RuntimeException e) { p.release(); return "fail"; }
  }
  private synchronized boolean stopMic() {
    if (mic == null) return false;
    boolean ok = true;
    try { mic.stop(); } catch (RuntimeException e) { ok = false; } // 너무 짧으면 파일이 만들어지지 않는다
    mic.release(); mic = null;
    return ok;
  }
  private synchronized void stopMine() { if (play != null) { play.release(); play = null; } }

  private class Bridge {
    @JavascriptInterface public String backup(String cmd, String data) { return MainActivity.this.backup(cmd, data); }
    /** 화면을 끄고 듣기: start, stop, next, prev, pause, status. 늘 현재 상태를 돌려준다. */
    @JavascriptInterface public String player(String cmd, String data) {
      if (cmd.equals("start")) Player.start(getApplicationContext(), data);
      else if (cmd.equals("stop")) Player.stop();
      else if (cmd.equals("next") || cmd.equals("prev") || cmd.equals("pause")) Player.press(cmd);
      return Player.status();
    }
    @JavascriptInterface public void widget(String json) { Widget.set(getApplicationContext(), json); }
    @JavascriptInterface public String record(String cmd) { return MainActivity.this.record(cmd); }
    /** 화면에 펼칠 내용: 내려받은 새 내용 또는 앱에 든 내용. */
    @JavascriptInterface public String page() throws java.io.IOException {
      String h = updater.page();
      if (h != null) return h;
      try (java.io.InputStream in = getAssets().open("app.html")) { return new String(Updater.read(in), "UTF-8"); }
    }
    @JavascriptInterface public void ready() { updater.ready(); }
    @JavascriptInterface public String update(String cmd) {
      if (cmd.equals("check")) ui.post(new Runnable() { @Override public void run() { MainActivity.this.update(true); } });
      else if (cmd.equals("apk")) startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.update_url) + "nihongo-kaiwa.apk")));
      return updater.status();
    }
    /** 알람 명령을 처리하고 현재 상태를 돌려준다. */
    @JavascriptInterface public String alarm(final String cmd, String arg) {
      Context c = getApplicationContext();
      if (cmd.equals("set")) Alarm.set(c, arg);
      else if (cmd.equals("start") || cmd.equals("off")) Alarm.done(c);
      else if (cmd.equals("snooze")) Alarm.snooze(c, Alarm.snoozeMinutes(c) * 60000L, 0);
      else if (cmd.equals("test")) Alarm.snooze(c, 10000, Plan.REPEATS);
      else if (cmd.equals("notif") || cmd.equals("exact") || cmd.equals("full")) ui.post(new Runnable() { @Override public void run() {
        if (cmd.equals("notif") && Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
          requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 2);
        else settings(cmd);
      }});
      if (cmd.equals("off") || cmd.equals("snooze")) ui.post(new Runnable() { @Override public void run() { getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); } });
      return Alarm.status(c);
    }
    /** 자동으로 넘기며 읽는 동안에는 화면이 꺼지지 않게 한다. */
    @JavascriptInterface public void awake(final boolean on) {
      ui.post(new Runnable() { @Override public void run() {
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else if (!Alarm.ringing(MainActivity.this)) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
      }});
    }
    @JavascriptInterface public String speak(String text, float rate, String id) {
      if (ttsState != 1) return ttsState == 0 ? "wait" : "none";
      tts.setSpeechRate(rate);
      return tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS ? "ok" : "none";
    }
    @JavascriptInterface public void hush() { if (tts != null) tts.stop(); }
    @JavascriptInterface public void listen() { ui.post(new Runnable() { @Override public void run() { startListening(); } }); }
    @JavascriptInterface public void stopListening() { ui.post(new Runnable() { @Override public void run() { if (sr != null) sr.stopListening(); } }); }
    @JavascriptInterface public void copy(String t) {
      ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("kaiwa", t));
    }
  }

  @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); web.saveState(b); }
  @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }
  @Override protected void onPause() { super.onPause(); stopMic(); stopMine(); if (tts != null) tts.stop(); if (sr != null) sr.cancel(); send("sr", "error", "quiet"); }
  @Override protected void onDestroy() {
    if (tts != null) { tts.shutdown(); tts = null; }
    if (sr != null) { sr.destroy(); sr = null; }
    web.destroy(); web = null;
    super.onDestroy();
  }
}
