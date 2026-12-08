// SociaLock böngészőbővítmény. A telefon az irányadó: a szerver mondja meg, van-e most tiltás
// (blocking_window_now). Ha a szerver nem érhető el, az utolsó ismert állapot 3 óráig érvényes.
const API = "https://app.socialock.hu/v2.php";
const CACHE_MS = 3 * 3600 * 1000;

const get = () => chrome.storage.local.get({ readKey: "", state: null, lastOk: 0, lastErr: "" });

function hostAllowed(d) {
  const hosts = chrome.runtime.getManifest().host_permissions.map(h => h.replace(/^\*:\/\/(\*\.)?/, "").replace(/\/\*$/, ""));
  return hosts.some(h => d === h || d.endsWith("." + h));
}

function blockingNow(c) {
  const st = c.state;
  if (!c.readKey || !st || !st.rules || !st.rules.enabled || st.phone_active === false) return false;
  if (Date.now() - c.lastOk > CACHE_MS) return false;
  if (st.unlocked_until && Date.now() / 1000 < st.unlocked_until) return false;
  return !!st.blocking_window_now;
}

async function applyRules() {
  const c = await get();
  const sites = ((c.state && c.state.rules && c.state.rules.sites) || []).filter(d => /^[a-z0-9.-]+\.[a-z]{2,}$/.test(d));
  const on = blockingNow(c) && sites.length > 0;
  const old = await chrome.declarativeNetRequest.getDynamicRules();
  const addRules = on ? sites.map((d, i) => ({
    id: i + 1, priority: 1,
    action: hostAllowed(d)
      ? { type: "redirect", redirect: { extensionPath: "/blocked.html?site=" + encodeURIComponent(d) } }
      : { type: "block" },
    condition: { requestDomains: [d], resourceTypes: ["main_frame", "sub_frame", "xmlhttprequest", "websocket"] }
  })) : [];
  await chrome.declarativeNetRequest.updateDynamicRules({ removeRuleIds: old.map(r => r.id), addRules });
  await chrome.action.setBadgeText({ text: !c.readKey ? "!" : on ? "ON" : "" });
  await chrome.action.setBadgeBackgroundColor({ color: !c.readKey ? "#F59E0B" : "#2D65F8" });
  if (on) {
    // A már nyitva lévő lapokat is lezárja (pl. futó chat).
    const pats = sites.filter(hostAllowed).flatMap(d => ["*://" + d + "/*", "*://*." + d + "/*"]);
    if (pats.length) {
      const tabs = await chrome.tabs.query({ url: pats });
      for (const t of tabs) {
        const d = sites.find(s => { try { const h = new URL(t.url).hostname; return h === s || h.endsWith("." + s); } catch (e) { return false; } }) || "";
        chrome.tabs.update(t.id, { url: chrome.runtime.getURL("/blocked.html?site=" + encodeURIComponent(d)) });
      }
    }
  }
}

async function poll() {
  const c = await get();
  if (c.readKey) {
    try {
      const r = await fetch(API + "?r=state", { headers: { "X-Key": c.readKey }, cache: "no-store" });
      if (r.status === 401) { await chrome.storage.local.set({ readKey: "", state: null, lastErr: "" }); }
      else if (!r.ok) throw new Error("szerverhiba " + r.status);
      else await chrome.storage.local.set({ state: await r.json(), lastOk: Date.now(), lastErr: "" });
    } catch (e) { await chrome.storage.local.set({ lastErr: String(e.message || e) }); }
  }
  await applyRules();
}

function boot() { chrome.alarms.create("poll", { periodInMinutes: 1 }); poll(); }
chrome.runtime.onInstalled.addListener(d => { boot(); if (d.reason === "install") chrome.tabs.create({ url: "popup.html?full=1" }); });
chrome.runtime.onStartup.addListener(boot);
chrome.alarms.onAlarm.addListener(a => { if (a.name === "poll") poll(); });
chrome.runtime.onMessage.addListener((m, _s, send) => { if (m === "poll") { poll().then(() => send(true)); return true; } });
