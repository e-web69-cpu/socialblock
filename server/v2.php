<?php
/**
 * SociaLock szinkron API v2 – több felhasználós (fiókonkénti) változat.
 * A régi api.php (tulajdonosi, egy állapotos) érintetlen marad; ez külön végpont.
 *
 * Tárolás fájlokban (pdo_sqlite nincs a szerveren), a webgyökéren KÍVÜL: ../socialock-private/v2/
 *   accounts/<id>.json   – az állapot (rules, created, updated)
 *   keys/<sha256>.json   – kulcs → {acct, role: master|read}  (a kulcs maga nincs tárolva, csak a hash)
 *   pair/<code>.json     – párosítókód → {acct, exp}
 *   rl/<iphash>.json     – regisztrációs sebességkorlát
 *
 * Végpontok (JSON):
 *   POST ?r=register                 → {account, master}           (napi/IP korlát)
 *   POST ?r=rules   X-Key: master     body {enabled, windows[], apps[], sites[]}
 *   GET  ?r=state   X-Key: master|read → {server_time, rules (nem friss telefonnál enabled:false), blocking_window_now, phone_active, phone_seen, pc_seen, status, window_text}
 *   POST ?r=pair    X-Key: master     → {code, expires_in}         (8 karakter, 10 perc, egyszer használható)
 *   POST ?r=claim   body {code}       → {read}                     (eszközönként új olvasókulcs)
 *   GET  ?r=win&c=CODE                → zip: egyfájlos Windows-telepítő a kóddal (a kódot NEM használja fel)
 *   POST ?r=delete  X-Key: master     → fiók és összes kulcsa törölve
 * v1.14 – fordított összekötés (a gép mutat kódot, a telefon beolvassa):
 *   POST ?r=pcstart                   → {code (6 számjegy), token, expires_in}   (socialock.hu/gep oldal; CORS)
 *   GET  ?r=pcpoll&c=KÓD&t=TOKEN      → {linked:false} | {linked:true, download}  (a telepítő linkje, 10 percig)
 *   POST ?r=pclink  X-Key: master     body {code} → {ok:true}                     (a telefon köti a fiókjához)
 */
declare(strict_types=1);
header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
date_default_timezone_set('Europe/Budapest');

const MAX_WINDOW_MIN = 23 * 60;
const PAIR_TTL = 600;
const REG_PER_IP_DAY = 10;
// v1.13.3: a telefon az irányadó. A gép csak akkor tilt, ha a telefon az utóbbi PHONE_FRESH másodpercben
// megerősítette az állapotát, vagy a mostani sáv kezdete előtt / alatt megerősítette (az a sáv a végéig érvényes).
const PHONE_FRESH = 90 * 60;
// ... és ennyi idő után a fiók minden adatával együtt törlődik
const ACCOUNT_TTL = 30 * 86400;
// v1.13: egyértelmű karakterek – nincs benne 0/O/Q, 1/I/L, 2/Z, 5/S, 6/G, 8/B, U/V
const PAIR_ALPHA = 'ACDEFHJKMNPRTWXY3479';

$DATA = dirname(__DIR__) . '/socialock-private/v2';
foreach (['accounts', 'keys', 'pair', 'rl', 'pcpair'] as $d) { if (!is_dir("$DATA/$d")) @mkdir("$DATA/$d", 0700, true); }

function out(int $code, array $body): void { http_response_code($code); echo json_encode($body, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES); exit; }
function rjson(string $f): ?array { if (!is_file($f)) return null; $j = json_decode((string)file_get_contents($f), true); return is_array($j) ? $j : null; }
function wjson(string $f, array $d): void { $t = $f . '.tmp' . bin2hex(random_bytes(3)); file_put_contents($t, json_encode($d, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES), LOCK_EX); rename($t, $f); }
function khash(string $k): string { return hash('sha256', 'socialock-v2|' . $k); }
function newkey(): string { return rtrim(strtr(base64_encode(random_bytes(24)), '+/', '-_'), '='); }
function body(): array { $j = json_decode((string)file_get_contents('php://input'), true); return is_array($j) ? $j : []; }

function auth(string $DATA, array $roles): array {
    $k = $_SERVER['HTTP_X_KEY'] ?? '';
    if ($k === '' || strlen($k) > 200) out(401, ['error' => 'missing key']);
    $rec = rjson("$DATA/keys/" . khash($k) . '.json');
    if (!$rec || !in_array($rec['role'] ?? '', $roles, true)) out(401, ['error' => 'bad key']);
    $acct = rjson("$DATA/accounts/" . $rec['acct'] . '.json');
    if (!$acct) out(401, ['error' => 'no account']);
    // v1.13.1: a telefon (master) minden hívása életjel
    $GLOBALS['PREV_SEEN'] = seenAt($acct);
    if (($rec['role'] ?? '') === 'master' && (time() - (int)($acct['seen'] ?? 0)) > 60) {
        $acct['seen'] = time(); wjson("$DATA/accounts/{$acct['id']}.json", $acct);
    }
    // v1.13.3: a gép (olvasókulcs) utolsó jelentkezése – a telefon ezt mutatja
    if (($rec['role'] ?? '') === 'read' && (time() - (int)($acct['pc_seen'] ?? 0)) > 120) {
        $acct['pc_seen'] = time(); wjson("$DATA/accounts/{$acct['id']}.json", $acct);
    }
    return [$rec, $acct];
}

/** Utolsó telefonos jelentkezés (régi fiókoknál a létrehozás/utolsó módosítás). */
function seenAt(array $a): int { return max((int)($a['seen'] ?? 0), (int)($a['updated'] ?? 0), (int)($a['created'] ?? 0)); }

/** v1.13.3: a mostani tiltási sáv kezdete (unix idő), ha épp sávban vagyunk; különben null. */
function windowStart(array $r, ?int $ts = null): ?int {
    $ts = $ts ?? time();
    $dow = (int)date('w', $ts) + 1; $prev = $dow === 1 ? 7 : $dow - 1;
    $now = (int)date('G', $ts) * 60 + (int)date('i', $ts);
    $mid = $ts - ($now * 60 + (int)date('s', $ts));
    foreach ($r['windows'] ?? [] as $w) {
        $s = hm($w['start']); $e = hm($w['end']);
        if ($s < $e) { if (in_array($dow, $w['days'], true) && $now >= $s && $now < $e) return $mid + $s * 60; }
        else {
            if (in_array($dow, $w['days'], true) && $now >= $s) return $mid + $s * 60;
            if (in_array($prev, $w['days'], true) && $now < $e) return $mid - 86400 + $s * 60;
        }
    }
    return null;
}

/** v1.13.3: a telefon friss megerősítése (lásd PHONE_FRESH). */
function phoneFresh(array $a, ?int $ts = null): bool {
    $ts = $ts ?? time(); $seen = seenAt($a);
    if ($ts - $seen <= PHONE_FRESH) return true;
    if (!empty($a['rules']['enabled'])) { $ws = windowStart($a['rules'], $ts); if ($ws !== null && $seen >= $ws - PHONE_FRESH) return true; }
    return false;
}

/** v1.13.3: a gépnek kiadott állapot. Ha a telefon nem friss, a szabály kikapcsolt (a régi Windows-modulok is feloldanak). */
function effectiveState(array $a): array {
    $fresh = phoneFresh($a);
    $rules = $a['rules'];
    if (!$fresh) $rules['enabled'] = false;
    $win = $rules['windows'][0] ?? null;
    $blocking = $fresh && blockingNow($a['rules']);
    return ['server_time' => date('c'), 'rules' => $rules, 'blocking_window_now' => $blocking,
        'phone_active' => $fresh, 'phone_seen' => seenAt($a), 'pc_seen' => (int)($a['pc_seen'] ?? 0),
        // ugyanaz a jelentés, mint a telefon fejlécén: AKTÍV = most tilt
        'status' => $blocking ? 'AKTIV' : 'INAKTIV',
        'window_text' => $win ? ($win['start'] . '–' . $win['end']) : '',
        'fresh_minutes' => intdiv(PHONE_FRESH, 60),
        'unlocked' => false, 'unlocked_until' => null, 'updated' => $a['updated']];
}

function deleteAccount(string $DATA, string $id): void {
    foreach (glob("$DATA/keys/*.json") ?: [] as $f) { $x = rjson($f); if (($x['acct'] ?? '') === $id) @unlink($f); }
    foreach (glob("$DATA/pair/*.json") ?: [] as $f) { $x = rjson($f); if (($x['acct'] ?? '') === $id) @unlink($f); }
    @unlink("$DATA/accounts/$id.json");
}

function hm(string $s): ?int { return preg_match('/^([01]\d|2[0-3]):([0-5]\d)$/', $s, $m) ? ((int)$m[1]) * 60 + (int)$m[2] : null; }

function validRules(array $b): ?array {
    $enabled = (bool)($b['enabled'] ?? false);
    $wins = [];
    foreach (($b['windows'] ?? []) as $w) {
        if (!is_array($w)) return null;
        $s = hm((string)($w['start'] ?? '')); $e = hm((string)($w['end'] ?? ''));
        if ($s === null || $e === null || $s === $e) return null;
        $len = ($e - $s + 1440) % 1440;
        if ($len > MAX_WINDOW_MIN) return null;
        $days = array_values(array_unique(array_filter(array_map('intval', (array)($w['days'] ?? [])), fn($d) => $d >= 1 && $d <= 7)));
        sort($days);
        if (!$days) return null;
        $wins[] = ['days' => $days, 'start' => $w['start'], 'end' => $w['end']];
    }
    if (count($wins) > 7) return null;
    $clean = function ($a, $re) { $o = []; foreach ((array)$a as $x) { $x = strtolower(trim((string)$x)); if ($x !== '' && strlen($x) <= 200 && preg_match($re, $x)) $o[$x] = 1; } $o = array_keys($o); sort($o); return array_slice($o, 0, 300); };
    return ['enabled' => $enabled, 'windows' => $wins,
        'apps' => $clean($b['apps'] ?? [], '/^[a-z0-9_.]+$/'),
        'sites' => $clean($b['sites'] ?? [], '/^[a-z0-9.-]+$/')];
}

/** Igaz, ha most tiltási idő van ezekkel a szabályokkal (1 = vasárnap … 7 = szombat). */
function blockingNow(array $r, ?int $ts = null): bool {
    if (empty($r['enabled'])) return false;
    $ts = $ts ?? time();
    $dow = (int)date('w', $ts) + 1; $prev = $dow === 1 ? 7 : $dow - 1;
    $now = (int)date('G', $ts) * 60 + (int)date('i', $ts);
    foreach ($r['windows'] ?? [] as $w) {
        $s = hm($w['start']); $e = hm($w['end']);
        if ($s < $e) { if (in_array($dow, $w['days'], true) && $now >= $s && $now < $e) return true; }
        else { if ((in_array($dow, $w['days'], true) && $now >= $s) || (in_array($prev, $w['days'], true) && $now < $e)) return true; }
    }
    return false;
}

/** Tiltási időben csak szigorítani lehet: bekapcsolva marad, appok/oldalak csak bővülhetnek. Az idősáv bármikor módosítható, azonnal szinkronba kerül. */
function onlyTightens(array $old, array $new): bool {
    if (empty($new['enabled'])) return false;
    if (array_diff($old['apps'], $new['apps'])) return false;
    if (array_diff($old['sites'], $new['sites'])) return false;
    return true;
}

$r = $_GET['r'] ?? '';
$m = $_SERVER['REQUEST_METHOD'];

// v1.13.1: 30 napja nem jelentkező fiókok törlése (ritkán fut)
if (random_int(1, 50) === 1) {
    foreach (glob("$DATA/accounts/*.json") ?: [] as $f) { $x = rjson($f); if ($x && (time() - seenAt($x)) > ACCOUNT_TTL) deleteAccount($DATA, (string)$x['id']); }
}

if ($r === 'register' && $m === 'POST') {
    $ipf = "$DATA/rl/" . hash('sha256', ($_SERVER['REMOTE_ADDR'] ?? '') . date('Y-m-d')) . '.json';
    $rl = rjson($ipf) ?? ['n' => 0];
    if ($rl['n'] >= REG_PER_IP_DAY) out(429, ['error' => 'too many registrations']);
    $rl['n']++; wjson($ipf, $rl);
    $id = bin2hex(random_bytes(8));
    $master = newkey();
    wjson("$DATA/accounts/$id.json", ['id' => $id, 'created' => time(), 'updated' => 0, 'seen' => time(),
        'rules' => ['enabled' => false, 'windows' => [], 'apps' => [], 'sites' => []]]);
    wjson("$DATA/keys/" . khash($master) . '.json', ['acct' => $id, 'role' => 'master']);
    out(200, ['account' => $id, 'master' => $master]);
}

if ($r === 'rules' && $m === 'POST') {
    [$k, $a] = auth($DATA, ['master']);
    $new = validRules(body());
    if ($new === null) out(400, ['error' => 'invalid rules']);
    // v1.13.3: ha a telefon nem volt friss, a fiók gyakorlatilag inaktív -> lazítható (pl. újratelepítés után)
    $before = $a; $before['seen'] = $GLOBALS['PREV_SEEN'] ?? 0; $before['updated'] = 0; $before['created'] = 0;
    if (phoneFresh($before) && blockingNow($a['rules']) && !onlyTightens($a['rules'], $new)) out(409, ['error' => 'locked during blocking window']);
    $a['rules'] = $new; $a['updated'] = time();
    $a['seen'] = time();
    wjson("$DATA/accounts/{$a['id']}.json", $a);
    out(200, ['ok' => true] + effectiveState($a));
}

if ($r === 'state' && $m === 'GET') {
    [$k, $a] = auth($DATA, ['master', 'read']);
    out(200, effectiveState($a));
}

if ($r === 'pair' && $m === 'POST') {
    [$k, $a] = auth($DATA, ['master']);
    $alpha = PAIR_ALPHA;
    $code = ''; for ($i = 0; $i < 8; $i++) $code .= $alpha[random_int(0, strlen($alpha) - 1)];
    wjson("$DATA/pair/$code.json", ['acct' => $a['id'], 'exp' => time() + PAIR_TTL]);
    out(200, ['code' => $code, 'expires_in' => PAIR_TTL]);
}

if ($r === 'claim' && $m === 'POST') {
    $code = strtoupper(preg_replace('/[^A-Za-z0-9]/', '', (string)(body()['code'] ?? '')));
    if (strlen($code) !== 8) out(400, ['error' => 'bad code']);
    $f = "$DATA/pair/$code.json";
    $p = rjson($f);
    @unlink($f);
    if (!$p || $p['exp'] < time() || !is_file("$DATA/accounts/{$p['acct']}.json")) out(404, ['error' => 'code expired or unknown']);
    $read = newkey();
    wjson("$DATA/keys/" . khash($read) . '.json', ['acct' => $p['acct'], 'role' => 'read']);
    out(200, ['read' => $read]);
}

/** Egyetlen fájlt tartalmazó, tömörítetlen zip (ZipArchive nélkül). */
function zip1(string $name, string $data): string {
    $crc = crc32($data); $len = strlen($data); $nl = strlen($name);
    $t = getdate(); $dt = (($t['hours'] << 11) | ($t['minutes'] << 5) | intdiv($t['seconds'], 2));
    $dd = ((($t['year'] - 1980) << 9) | ($t['mon'] << 5) | $t['mday']);
    $local = pack('VvvvvvVVVvv', 0x04034b50, 20, 0x0800, 0, $dt, $dd, $crc, $len, $len, $nl, 0) . $name;
    $central = pack('VvvvvvvVVVvvvvvVV', 0x02014b50, 20, 20, 0x0800, 0, $dt, $dd, $crc, $len, $len, $nl, 0, 0, 0, 0, 0, 0) . $name;
    $end = pack('VvvvvVVv', 0x06054b50, 0, 0, 1, 1, strlen($central), strlen($local) + $len, 0);
    return $local . $data . $central . $end;
}


// ---- v0.7: telepítés egy beillesztett paranccsal (letöltési figyelmeztetések nélkül) ----
// Win+R → powershell -c "irm app.socialock.hu/v2.php?i=KÓD|iex"  → ez a rövid indító letölti a telepítőt és rendszergazdaként futtatja.
if (isset($_GET['i']) || $r === 'ps') {
    $code = strtoupper(preg_replace('/[^A-Za-z0-9]/', '', (string)($_GET['i'] ?? $_GET['c'] ?? '')));
    $p = strlen($code) === 8 ? rjson("$DATA/pair/$code.json") : null;
    header('Content-Type: text/plain; charset=utf-8');
    if (!$p || $p['exp'] < time()) {
        http_response_code(200);
        echo "Write-Host ''; Write-Host 'A kód lejárt (10 percig érvényes). Nyisd meg újra a gépen a socialock.hu/gep oldalt, és olvasd be az új kódot.' -ForegroundColor Yellow; Read-Host 'Nyomj Entert'";
        exit;
    }
    if (isset($_GET['i'])) {
        $u = 'https://' . ($_SERVER['HTTP_HOST'] ?? 'app.socialock.hu') . strtok($_SERVER['REQUEST_URI'] ?? '/v2.php', '?') . '?r=ps&c=' . $code;
        echo "\$ErrorActionPreference='Stop'; [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12\r\n"
           . "\$f=Join-Path \$env:TEMP 'SociaLock-telepito.ps1'\r\n"
           . "Write-Host 'SociaLock: a telepítő letöltése...' -ForegroundColor Cyan\r\n"
           . "Invoke-WebRequest -UseBasicParsing -Uri '$u' -OutFile \$f\r\n"
           . "Write-Host 'Kattints az Igen gombra a megjelenő ablakban.' -ForegroundColor Cyan\r\n"
           . "Start-Process powershell -Verb RunAs -ArgumentList ('-NoProfile -ExecutionPolicy Bypass -File \"' + \$f + '\"')\r\n";
        exit;
    }
    $core = @file_get_contents(__DIR__ . '/SociaLock-telepito.ps1.tpl');
    if ($core === false) { echo "Write-Host 'Hiba: a telepítő hiányzik a szerverről.'; Read-Host"; exit; }
    echo "\xEF\xBB\xBF" . "\$env:SL_CODE='$code'\r\n" . str_replace("\n", "\r\n", str_replace("\r\n", "\n", preg_replace('/^\xEF\xBB\xBF/', '', $core)));
    exit;
}

if ($r === 'win' && $m === 'GET') {
    $code = strtoupper(preg_replace('/[^A-Za-z0-9]/', '', (string)($_GET['c'] ?? '')));
    $p = strlen($code) === 8 ? rjson("$DATA/pair/$code.json") : null;
    if (!$p || $p['exp'] < time()) {
        header('Content-Type: text/html; charset=utf-8');
        http_response_code(404);
        echo '<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>SociaLock</title>'
            . '<body style="font-family:sans-serif;max-width:560px;margin:40px auto;padding:0 16px">'
            . '<h2>A link lejárt vagy már nem érvényes</h2><p>A link 10 percig érvényes. A telefonos SociaLock appban kérj újat: '
            . '☰ → Számítógép (Windows) → Gép összekötése.</p></body>';
        exit;
    }
    // v0.6: egyfájlos .exe; a kód a fájlnévben (SociaLock-telepito-KÓD.exe), a telepítő onnan olvassa.
    $b64 = @file_get_contents(__DIR__ . '/SociaLock-telepito.exe.b64');
    if ($b64 !== false && ($_GET['f'] ?? '') !== 'zip') {
        $exe = base64_decode(preg_replace('/\s+/', '', $b64));
        header('Content-Type: application/vnd.microsoft.portable-executable');
        header('Content-Disposition: attachment; filename="SociaLock-telepito-' . $code . '.exe"');
        header('Content-Length: ' . strlen($exe));
        echo $exe;
        exit;
    }
    $tpl = @file_get_contents(__DIR__ . '/SociaLock-telepito.tpl');
    if ($tpl === false) out(500, ['error' => 'installer missing']);
    // A szerkesztő (ISPmanager) LF-re alakíthatja a sablont; a cmd-nek CRLF kell.
    $bat = str_replace("\n", "\r\n", str_replace("\r\n", "\n", str_replace('@@PAIRCODE@@', $code, $tpl)));
    $zip = zip1('SociaLock-telepito.bat', $bat);
    header('Content-Type: application/zip');
    header('Content-Disposition: attachment; filename="SociaLock-telepito.zip"');
    header('Content-Length: ' . strlen($zip));
    echo $zip;
    exit;
}

if ($r === 'delete' && $m === 'POST') {
    [$k, $a] = auth($DATA, ['master']);
    deleteAccount($DATA, $a['id']);
    out(200, ['ok' => true]);
}


// ---- v1.14: fordított összekötés ----
function cors(): void {
    $o = $_SERVER['HTTP_ORIGIN'] ?? '';
    if (in_array($o, ['https://socialock.hu', 'https://www.socialock.hu'], true)) { header("Access-Control-Allow-Origin: $o"); header('Vary: Origin'); }
}
if (in_array($r, ['pcstart', 'pcpoll'], true)) { cors(); if ($m === 'OPTIONS') { header('Access-Control-Allow-Methods: GET, POST'); out(204, []); } }

if ($r === 'pcstart' && $m === 'POST') {
    $ipf = "$DATA/rl/pc-" . hash('sha256', ($_SERVER['REMOTE_ADDR'] ?? '') . date('Y-m-d')) . '.json';
    $rl = rjson($ipf) ?? ['n' => 0];
    if ($rl['n'] >= 40) out(429, ['error' => 'too many requests']);
    $rl['n']++; wjson($ipf, $rl);
    for ($i = 0; $i < 20; $i++) { $code = sprintf('%06d', random_int(0, 999999)); if (!is_file("$DATA/pcpair/$code.json")) break; }
    $tok = newkey();
    wjson("$DATA/pcpair/$code.json", ['tok' => khash($tok), 'exp' => time() + PAIR_TTL, 'acct' => null, 'pair' => null, 'tries' => 0]);
    out(200, ['code' => $code, 'token' => $tok, 'expires_in' => PAIR_TTL]);
}

if ($r === 'pcpoll' && $m === 'GET') {
    $code = preg_replace('/\D/', '', (string)($_GET['c'] ?? ''));
    $s = strlen($code) === 6 ? rjson("$DATA/pcpair/$code.json") : null;
    if (!$s || !hash_equals($s['tok'], khash((string)($_GET['t'] ?? '')))) out(404, ['error' => 'unknown']);
    if ($s['exp'] < time() && empty($s['pair'])) { @unlink("$DATA/pcpair/$code.json"); out(410, ['error' => 'expired']); }
    if (empty($s['pair'])) out(200, ['linked' => false, 'expires_at' => $s['exp']]);
    $base = 'https://' . ($_SERVER['HTTP_HOST'] ?? 'app.socialock.hu') . strtok($_SERVER['REQUEST_URI'] ?? '/v2.php', '?');
    out(200, ['linked' => true, 'download' => $base . '?r=win&c=' . $s['pair']]);
}

if ($r === 'pclink' && $m === 'POST') {
    [$k, $a] = auth($DATA, ['master']);
    // próbálkozás-korlát fiókonként: 10 / 10 perc
    $t = array_values(array_filter((array)($a['pclink_tries'] ?? []), fn($x) => $x > time() - 600));
    if (count($t) >= 10) out(429, ['error' => 'too many tries']);
    $t[] = time(); $a['pclink_tries'] = $t; wjson("$DATA/accounts/{$a['id']}.json", $a);
    $code = preg_replace('/\D/', '', (string)(body()['code'] ?? ''));
    $f = "$DATA/pcpair/$code.json";
    $s = strlen($code) === 6 ? rjson($f) : null;
    if (!$s || $s['exp'] < time() || !empty($s['pair'])) out(404, ['error' => 'code expired or unknown']);
    $alpha = PAIR_ALPHA; $pc = ''; for ($i = 0; $i < 8; $i++) $pc .= $alpha[random_int(0, strlen($alpha) - 1)];
    wjson("$DATA/pair/$pc.json", ['acct' => $a['id'], 'exp' => time() + PAIR_TTL]);
    $s['acct'] = $a['id']; $s['pair'] = $pc; $s['exp'] = time() + PAIR_TTL;
    wjson($f, $s);
    out(200, ['ok' => true]);
}

// lejárt párosítókódok takarítása
foreach (glob("$DATA/pcpair/*.json") ?: [] as $f) { $x = rjson($f); if (!$x || $x['exp'] < time()) @unlink($f); }
foreach (glob("$DATA/pair/*.json") ?: [] as $f) { $x = rjson($f); if (!$x || $x['exp'] < time()) @unlink($f); }
out(404, ['error' => 'unknown route']);
