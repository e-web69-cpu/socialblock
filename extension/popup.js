const API = "https://app.socialock.hu/v2.php";
const $ = id => document.getElementById(id);
let timer = null, tick = null;
if (new URLSearchParams(location.search).get("full")) document.body.classList.add("full");

function view(v) { for (const x of ["start", "code", "ok"]) $("v-" + x).hidden = x !== v; }
function err(m) { $("err").textContent = m || ""; $("err").hidden = !m; }

async function render() {
  const c = await chrome.storage.local.get({ readKey: "", state: null, lastOk: 0, lastErr: "" });
  if (!c.readKey) { if (!timer) view("start"); return; }
  view("ok");
  const st = c.state || {};
  const on = !!st.blocking_window_now && st.phone_active !== false && !!(st.rules && st.rules.enabled);
  $("pill").textContent = on ? "AKTÍV – most tilt" : "INAKTÍV – most nem tilt";
  $("pill").className = "pill " + (on ? "on" : "off");
  $("win").textContent = st.window_text ? "Tiltási idő: " + st.window_text : (st.phone_active === false ? "A telefon nem erősítette meg a tiltást." : "Nincs beállított tiltási idő.");
  $("sync").textContent = c.lastErr ? "Nem éri el a szervert, az utolsó ismert állapot szerint működik." : (c.lastOk ? "Frissítve: " + new Date(c.lastOk).toLocaleTimeString("hu-HU") + " · A tiltást a telefonon állítod." : "");
}

async function start() {
  err("");
  try {
    const j = await fetch(API + "?r=pcstart", { method: "POST" }).then(r => { if (!r.ok) throw 0; return r.json(); });
    const q = qrcode(0, "M"); q.addData("https://socialock.hu/gep#kod=" + j.code); q.make();
    $("qr").innerHTML = q.createSvgTag(5, 0); $("code").textContent = j.code.slice(0, 3) + " " + j.code.slice(3);
    view("code");
    const exp = Date.now() + j.expires_in * 1000;
    clearInterval(tick); tick = setInterval(() => {
      const s = Math.max(0, Math.round((exp - Date.now()) / 1000));
      $("cd").textContent = "A kód még " + Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0") + "-ig érvényes.";
      if (!s) { stop(); view("start"); err("A kód lejárt. Kérj újat."); }
    }, 1000);
    clearInterval(timer); timer = setInterval(() => pollPair(j.code, j.token), 3000);
  } catch (e) { err("Most nem sikerült kódot kérni. Ellenőrizd az internetkapcsolatot."); }
}
function stop() { clearInterval(timer); clearInterval(tick); timer = tick = null; }

async function pollPair(code, tok) {
  try {
    const r = await fetch(API + "?r=pcpoll&c=" + code + "&t=" + encodeURIComponent(tok), { cache: "no-store" });
    if (r.status === 410) { stop(); view("start"); err("A kód lejárt. Kérj újat."); return; }
    const j = await r.json();
    if (!j.linked) return;
    stop();
    const pair = new URL(j.download).searchParams.get("c");
    const k = await fetch(API + "?r=claim", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ code: pair }) }).then(r => r.json());
    if (!k.read) throw 0;
    await chrome.storage.local.set({ readKey: k.read, state: null, lastOk: 0, lastErr: "" });
    await chrome.runtime.sendMessage("poll");
    $("justlinked").hidden = false; render();
  } catch (e) { stop(); view("start"); err("Az összekötés nem sikerült. Próbáld újra."); }
}

$("go").onclick = start;
chrome.storage.onChanged.addListener(render);
render();
