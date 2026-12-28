<?php
/**
 * SociaLock Segítő API (prémium, AI) – app.socialock.hu/segito.php
 *
 * Tárolás a webgyökéren KÍVÜL: ../socialock-private/segito/
 *   config.json              {"api_key":"", "model":"claude-sonnet-5-5", "max_tokens":600, "daily_calls":120, "monthly_usd_cap":10}
 *   base_prompt.md           közös rendszerprompt (szabályok, hangnem, biztonság)
 *   licenses/<sha256>.json   licenckód hash → {uid, name, active, adult_confirmed}
 *   profiles/<uid>.md        a felhasználó saját profilja (célok, szabályok, kártyák, saját mondatok) – csak a szerveren
 *   logs/<uid>/<YYYY-MM-DD>.jsonl   minden üzenet és válasz időbélyeggel
 *   usage/<uid>-<YYYY-MM-DD>.json   napi hívásszám
 *   usage/month-<YYYY-MM>.json      becsült havi költség (összes felhasználó)
 *
 * Végpontok (JSON, fejléc: X-Lic: <licenckód>):
 *   GET  ?r=check                 → {ok, name, ai_ready}
 *   POST ?r=chat   body {messages:[{role:'user'|'assistant', content}]}  → {reply, crisis?}
 *   GET  ?r=log&d=YYYY-MM-DD      → a nap naplója (JSON lista)
 *   POST ?r=forget                → a felhasználó összes naplója törölve
 *
 * A kulcs soha nem kerül a kliensre. Ha nincs kulcs: 503 {error:'ai_not_configured'}.
 */
declare(strict_types=1);
header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
date_default_timezone_set('Europe/Budapest');

$origin = $_SERVER['HTTP_ORIGIN'] ?? '';
if (in_array($origin, ['https://socialock.hu', 'https://www.socialock.hu'], true)) {
    header('Access-Control-Allow-Origin: ' . $origin);
    header('Vary: Origin');
    header('Access-Control-Allow-Headers: Content-Type, X-Lic');
    header('Access-Control-Allow-Methods: GET, POST, OPTIONS');
    header('Access-Control-Max-Age: 600');
}
if (($_SERVER['REQUEST_METHOD'] ?? '') === 'OPTIONS') { http_response_code(204); exit; }

$DATA = dirname(__DIR__) . '/socialock-private/segito';
foreach (['licenses', 'profiles', 'logs', 'usage'] as $d) { if (!is_dir("$DATA/$d")) @mkdir("$DATA/$d", 0700, true); }

function out(int $code, array $body): void { http_response_code($code); echo json_encode($body, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES); exit; }
function rjson(string $f): ?array { if (!is_file($f)) return null; $j = json_decode((string)file_get_contents($f), true); return is_array($j) ? $j : null; }
function wjson(string $f, array $d): void { $t = $f . '.tmp' . bin2hex(random_bytes(3)); file_put_contents($t, json_encode($d, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES), LOCK_EX); rename($t, $f); }
function lhash(string $k): string { return hash('sha256', 'socialock-segito|' . strtoupper(trim($k))); }
function body(): array { $j = json_decode((string)file_get_contents('php://input'), true); return is_array($j) ? $j : []; }
function logline(string $DATA, string $uid, array $row): void {
    $dir = "$DATA/logs/$uid"; if (!is_dir($dir)) @mkdir($dir, 0700, true);
    $row['t'] = date('c');
    file_put_contents("$dir/" . date('Y-m-d') . '.jsonl', json_encode($row, JSON_UNESCAPED_UNICODE) . "\n", FILE_APPEND | LOCK_EX);
}

$cfg = rjson("$DATA/config.json") ?? [];
$model = (string)($cfg['model'] ?? 'claude-sonnet-5-5');
$aiReady = ($cfg['api_key'] ?? '') !== '';

// --- licenc
$lic = (string)($_SERVER['HTTP_X_LIC'] ?? '');
if ($lic === '' || strlen($lic) > 64) out(401, ['error' => 'missing_license']);
$L = rjson("$DATA/licenses/" . lhash($lic) . '.json');
if (!$L || empty($L['active'])) { usleep(400000); out(401, ['error' => 'bad_license']); }
$uid = preg_replace('/[^a-z0-9_-]/', '', (string)$L['uid']);
if ($uid === '') out(500, ['error' => 'bad_uid']);

$r = (string)($_GET['r'] ?? '');

if ($r === 'check') out(200, ['ok' => true, 'name' => (string)($L['name'] ?? ''), 'ai_ready' => $aiReady]);

if ($r === 'log') {
    $d = preg_match('/^\d{4}-\d{2}-\d{2}$/', (string)($_GET['d'] ?? '')) ? $_GET['d'] : date('Y-m-d');
    $f = "$DATA/logs/$uid/$d.jsonl"; $rows = [];
    if (is_file($f)) foreach (file($f, FILE_IGNORE_NEW_LINES | FILE_SKIP_EMPTY_LINES) as $ln) { $j = json_decode($ln, true); if ($j) $rows[] = $j; }
    out(200, ['date' => $d, 'rows' => $rows]);
}

if ($r === 'forget') {
    foreach (glob("$DATA/logs/$uid/*.jsonl") ?: [] as $f) @unlink($f);
    out(200, ['ok' => true]);
}

if ($r !== 'chat' || ($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') out(404, ['error' => 'not_found']);

// --- bemenet
$b = body();
$msgs = [];
foreach (array_slice((array)($b['messages'] ?? []), -30) as $m) {
    $role = ($m['role'] ?? '') === 'assistant' ? 'assistant' : 'user';
    $c = trim(mb_substr((string)($m['content'] ?? ''), 0, 2000));
    if ($c === '') continue;
    if ($msgs && end($msgs)['role'] === $role) { $msgs[count($msgs) - 1]['content'] .= "\n" . $c; continue; }
    $msgs[] = ['role' => $role, 'content' => $c];
}
while ($msgs && $msgs[0]['role'] !== 'user') array_shift($msgs);
if (!$msgs || end($msgs)['role'] !== 'user') out(400, ['error' => 'no_user_message']);
$last = end($msgs)['content'];
logline($DATA, $uid, ['who' => 'user', 'text' => $last]);

// --- krízisszűrő: ilyenkor nem a modell válaszol
$crisisWords = ['öngyilk', 'megölöm magam', 'meg akarok halni', 'nem akarok élni', 'véget vetek', 'végzek magammal', 'felvágom', 'túladagol', 'búcsúlevél'];
$low = mb_strtolower($last);
foreach ($crisisWords as $w) {
    if (mb_strpos($low, $w) !== false) {
        $txt = "Ez most fontosabb minden másnál. Kérlek, beszélj most egy emberrel: hívd a 116-123-at (Lelki Elsősegély, ingyenes, éjjel-nappal), vagy közvetlen veszélyben a 112-t. Ha van valaki a közeledben, akiben megbízol, szólj neki most. Itt vagyok, de ebben egy élő ember tud igazán segíteni.";
        logline($DATA, $uid, ['who' => 'segito', 'text' => $txt, 'crisis' => true]);
        out(200, ['reply' => $txt, 'crisis' => true]);
    }
}

if (!$aiReady) out(503, ['error' => 'ai_not_configured']);

// --- plafonok
$uf = "$DATA/usage/$uid-" . date('Y-m-d') . '.json';
$u = rjson($uf) ?? ['calls' => 0];
if ($u['calls'] >= (int)($cfg['daily_calls'] ?? 120)) out(429, ['error' => 'daily_limit']);
$mf = "$DATA/usage/month-" . date('Y-m') . '.json';
$mu = rjson($mf) ?? ['usd' => 0.0];
if ($mu['usd'] >= (float)($cfg['monthly_usd_cap'] ?? 10)) out(429, ['error' => 'monthly_limit']);

// --- rendszerprompt: közös alap + a felhasználó profilja + aktuális idő
$base = is_file("$DATA/base_prompt.md") ? (string)file_get_contents("$DATA/base_prompt.md") : '';
$prof = is_file("$DATA/profiles/$uid.md") ? (string)file_get_contents("$DATA/profiles/$uid.md") : '';
$days = ['vasárnap', 'hétfő', 'kedd', 'szerda', 'csütörtök', 'péntek', 'szombat'];
$now = date('Y-m-d H:i') . ', ' . $days[(int)date('w')];
$system = $base . "\n\n# A felhasználó profilja\n" . $prof . "\n\n# Most\nHelyi idő: $now (Budapest).";

$payload = [
    'model' => $model,
    'max_tokens' => (int)($cfg['max_tokens'] ?? 600),
    'system' => $system,
    'messages' => array_values($msgs),
];
$ch = curl_init('https://api.anthropic.com/v1/messages');
curl_setopt_array($ch, [
    CURLOPT_POST => true,
    CURLOPT_RETURNTRANSFER => true,
    CURLOPT_TIMEOUT => 60,
    CURLOPT_HTTPHEADER => [
        'content-type: application/json',
        'x-api-key: ' . $cfg['api_key'],
        'anthropic-version: 2023-06-01',
    ],
    CURLOPT_POSTFIELDS => json_encode($payload, JSON_UNESCAPED_UNICODE),
]);
$res = curl_exec($ch);
$code = (int)curl_getinfo($ch, CURLINFO_HTTP_CODE);
curl_close($ch);
$j = is_string($res) ? json_decode($res, true) : null;
if ($code !== 200 || !is_array($j)) {
    logline($DATA, $uid, ['who' => 'system', 'text' => 'API hiba', 'http' => $code, 'type' => $j['error']['type'] ?? null]);
    out(502, ['error' => 'ai_error', 'http' => $code]);
}
$reply = '';
foreach ((array)($j['content'] ?? []) as $blk) if (($blk['type'] ?? '') === 'text') $reply .= $blk['text'];
$reply = trim($reply);

// --- elszámolás (becslés; az árak a config.json-ban felülírhatók, USD / millió token)
$inTok = (int)($j['usage']['input_tokens'] ?? 0); $outTok = (int)($j['usage']['output_tokens'] ?? 0);
$usd = $inTok / 1e6 * (float)($cfg['price_in'] ?? 3) + $outTok / 1e6 * (float)($cfg['price_out'] ?? 15);
$u['calls']++; wjson($uf, $u);
$mu['usd'] = round($mu['usd'] + $usd, 5); wjson($mf, $mu);

logline($DATA, $uid, ['who' => 'segito', 'text' => $reply, 'in' => $inTok, 'out' => $outTok]);
out(200, ['reply' => $reply]);
