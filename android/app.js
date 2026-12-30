// 설치형 앱에서만 쓰는 연결부. 휴대전화의 음성 기능을 웹 화면이 쓰는 모양(claude.use)으로 바꿔 준다.
{
  const A = window.KaiwaApp, wait = {}, on = {};
  let n = 0, sr = null;
  const pause = t => new Promise(r => setTimeout(r, t));
  const tts = {
    async speak(t, o) {
      const my = ++n, id = "u" + my;
      for (let i = 0; ; i++) {
        const p = new Promise((ok, no) => wait[id] = { ok, no }), r = A.speak(t, o.rate || 1, id);
        if (r === "ok") return p;
        delete wait[id];
        if (r !== "wait" || i > 40) throw { code: "unavailable" };
        await pause(200);
        if (my !== n) throw { code: "stopped" }; // 그사이 다른 소리를 눌렀으면 그만둔다
      }
    },
    async stop() { n++; A.hush(); }
  };
  const end = e => { const s = sr; sr = null; if (!s) return; clearTimeout(s.t); if (e) s.no(e); else s.ok(); s.stopped?.(); on.state?.({ state: "idle" }); };
  // 음성 인식기는 처음 켜질 때나 앞 인식이 덜 끝났을 때 잠깐 실패하곤 한다. 그런 오류는 알리지 않고 조용히 다시 켠다
  const fail = v => {
    const s = sr, soft = /^\d+$/.test(v);
    if (!s || s.idle) return;
    if (v === "quiet" || soft && (s.heard || s.stopped && !s.n)) return end(); // 손을 뗀 뒤이거나 이미 들은 말이 있으면 거기까지로 마친다
    if (!soft || s.stopped || s.n > 2) return end({ code: v });
    s.idle = true; s.last = v;
    setTimeout(() => { if (sr !== s) return; s.idle = false; A.listen(); }, 250 * ++s.n);
  };
  const dict = {
    start() { return new Promise((ok, no) => { sr = { ok, no, n: 0 }; A.listen(); }); },
    stop() { return new Promise(ok => { if (!sr) return ok(); sr.stopped = ok; if (sr.idle) return end({ code: sr.last }); sr.t = setTimeout(() => end(), 4000); A.stopListening(); }); },
    onPartial(f) { on.partial = f; }, onFinal(f) { on.final = f; }, onState(f) { on.state = f; }
  };
  window.__kaiwa = (k, a, v) => {
    if (k === "upd") { window.__upd?.(a, v); return; }
    if (k === "alarm") { a === "go" ? window.__go?.(v) : window.__alarm?.(); return; }
    if (k === "file") { window.__file?.(a, v); return; }
    if (k === "rec") { window.__rec?.(a); return; }
    if (k === "tts") { const w = wait[a]; delete wait[a]; if (w) v === "done" ? w.ok() : w.no({ code: v === "stop" ? "stopped" : "unavailable" }); return; }
    if (a === "partial" && sr) sr.heard = true;
    if (a === "partial") on.partial?.({ text: v });
    else if (a === "final") { if (v) on.final?.({ text: v }); end(); }
    else if (a === "permission") window.__note?.(v === "yes" ? "마이크를 쓸 수 있습니다. 버튼을 누르고 말하세요." : "마이크가 허용되지 않았습니다. 휴대전화 설정의 앱 권한에서 허용할 수 있습니다.");
    else if (a === "error") fail(v);
  };
  for (const k of ["SpeechRecognition", "webkitSpeechRecognition"]) Object.defineProperty(window, k, { value: undefined, configurable: true });
  window.claude = { use: async k => k === "tts" ? tts : k === "dictation" ? dict : null };
}
