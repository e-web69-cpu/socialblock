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


// --- v4: napló (napok színe) és dashboard
function days_file(string $DATA, string $uid): string { if (!is_dir("$DATA/days")) @mkdir("$DATA/days", 0700, true); return "$DATA/days/$uid.json"; }
function day_key(): string { return (int)date('G') < 12 ? date('Y-m-d', strtotime('-1 day')) : date('Y-m-d'); } // délelőtt az előző napot zárja
function prof_goal(string $prof): ?int { if (preg_match('/Heti c[ée]l[^\n]*?\n?[^\n]*?(\d+)\s*z[öo]ld/iu', $prof, $m)) return (int)$m[1]; if (preg_match('/heti\s+(\d+)\s*z[öo]ld/iu', $prof, $m)) return (int)$m[1]; return null; }
function limits(string $DATA, string $uid): array { return rjson("$DATA/profiles/$uid.limits.json") ?? []; }
function sajat_mondatok(string $prof): array {
    $out = []; if (preg_match_all('/^#+[^\n]*[Ss]aját mondat[^\n]*\n((?:[^#][^\n]*\n?)*)/mu', $prof, $mm)) foreach ($mm[1] as $blk) if (preg_match_all('/„([^”]{4,200})”/u', $blk, $q)) foreach ($q[1] as $x) $out[] = $x;
    return array_values(array_unique(array_filter($out, fn($x) => !preg_match('/(?<!\pL)ma(?!\pL)/iu', $x))));
}
function prof_fallback(string $prof): string {
    $cel = preg_match('/^[-*\s]*(?:\*\*)?Cél:[^\n]*/mu', $prof, $m) ? trim(str_replace('**', '', ltrim($m[0], "-* "))) : '';
    $sm = sajat_mondatok($prof); $mond = $sm ? '„' . $sm[array_rand($sm)] . '”' : '';
    return trim("A kapcsolat most akadozik, de itt vagyok. " . ($cel ? $cel . ' ' : '') . ($mond ? $mond . ' ' : '') . "Ha most nehéz: nyomd meg a „Halasztás…” gombot, és add meg, hány percet vársz – utána írj, újra próbálom. Ha nagyon nagy a baj: 116-123.");
}
function allapot(float $g, array $L): string {
    $cel = (float)($L['cel_g'] ?? 0); $pad = (float)($L['padlo_g'] ?? 0); $pir = (float)($L['piros_g'] ?? 0);
    if (!$pad) return $g > 0 ? 'ismeretlen_hatar' : 'terv_szerint';
    if ($pir && $g >= 0.6 * $pir && $g > $pad) return 'piros_kozel';
    if ($g > $pad) return 'padlo_felett';
    if ($g > $cel) return 'padlon';
    return 'terv_szerint';
}
function prof_win(string $prof): ?string { if (preg_match('/(\d{1,2})[:.](\d{2})\s*(?:=|–|-)?\s*megnyert/u', $prof, $m)) return sprintf('%02d:%02d', $m[1], $m[2]); if (preg_match('/(\d{1,2})-?kor\s+megnyert/u', $prof, $m)) return sprintf('%02d:00', $m[1]); return null; }

$r = (string)($_GET['r'] ?? '');

if ($r === 'check') out(200, ['ok' => true, 'fb' => prof_fallback(is_file("$DATA/profiles/$uid.md") ? (string)file_get_contents("$DATA/profiles/$uid.md") : ''), 'name' => (string)($L['name'] ?? ''), 'ai_ready' => $aiReady, 'has_profile' => is_file("$DATA/profiles/$uid.md") && trim((string)file_get_contents("$DATA/profiles/$uid.md")) !== '']);

if ($r === 'log') {
    $d = preg_match('/^\d{4}-\d{2}-\d{2}$/', (string)($_GET['d'] ?? '')) ? $_GET['d'] : date('Y-m-d');
    $f = "$DATA/logs/$uid/$d.jsonl"; $rows = [];
    if (is_file($f)) foreach (file($f, FILE_IGNORE_NEW_LINES | FILE_SKIP_EMPTY_LINES) as $ln) { $j = json_decode($ln, true); if ($j) $rows[] = $j; }
    out(200, ['date' => $d, 'rows' => $rows]);
}


if ($r === 'day' && ($_SERVER['REQUEST_METHOD'] ?? '') === 'POST') {
    $b = body();
    if (!empty($b['stop'])) { // „Megálltam”
        $df = days_file($DATA, $uid); $D = rjson($df) ?? []; $dk = day_key(); $Lm = limits($DATA, $uid); $T = !empty($b['teszt']);
        $g = (float)($D[$dk][$T ? 'teszt_g' : 'g'] ?? 0);
        $D[$dk] = array_merge($D[$dk] ?? [], [$T ? 'teszt_megallt' : 'megallt' => date('H:i'), 'reggel_kerdes' => true]);
        if (!$T && !empty($Lm['padlo_g'])) $D[$dk]['c'] = $g <= (float)($Lm['cel_g'] ?? 0) ? 'zold' : ($g <= (float)$Lm['padlo_g'] ? 'kek' : 'piros');
        wjson($df, $D); logline($DATA, $uid, ['who' => 'system', 'text' => 'Megálltam (' . round($g) . ' g)' . ($T ? ' TESZT' : '')]);
        out(200, ['ok' => true, 'g' => $g]);
    }
    $d = (string)($b['date'] ?? ''); $c = (string)($b['c'] ?? '');
    if (!preg_match('/^\d{4}-\d{2}-\d{2}$/', $d) || !in_array($c, ['zold', 'kek', 'tars', 'piros', ''], true)) out(400, ['error' => 'bad_day']);
    $df = days_file($DATA, $uid); $D = rjson($df) ?? [];
    if ($c === '') unset($D[$d]['c'], $D[$d]['note']); else $D[$d] = array_merge($D[$d] ?? [], ['c' => $c, 'note' => mb_substr((string)($b['note'] ?? ''), 0, 200), 'src' => 'kezi']);
    wjson($df, $D); logline($DATA, $uid, ['who' => 'system', 'text' => "Nap: $d = " . ($c ?: 'törölve')]);
    out(200, ['ok' => true]);
}
if ($r === 'dash') {
    $D = rjson(days_file($DATA, $uid)) ?? [];
    $prof = is_file("$DATA/profiles/$uid.md") ? (string)file_get_contents("$DATA/profiles/$uid.md") : '';
    $days = [];
    for ($i = 13; $i >= 0; $i--) { $d = date('Y-m-d', strtotime("-$i day")); $days[] = ['d' => $d, 'c' => $D[$d]['c'] ?? null]; }
    $mon = date('Y-m-d', strtotime('monday this week')); $green = 0; $red = 0;
    $has = 0; foreach ($D as $d => $v) if ($d >= $mon && !empty($v['c'])) { $has++; if ($v['c'] === 'zold') $green++; if ($v['c'] === 'piros') $red++; }
    $tonight = []; $f = "$DATA/logs/$uid/" . date('Y-m-d') . '.jsonl';
    if (is_file($f)) foreach (file($f, FILE_IGNORE_NEW_LINES | FILE_SKIP_EMPTY_LINES) as $ln) {
        $j = json_decode($ln, true); if (!$j || ($j['who'] ?? '') !== 'user') continue;
        if (stripos((string)$j['text'], 'TESZT') === false && preg_match('/^\s*(10|[0-9])\s*(?:-?[eaáoóöő]s\b|\/\s*10|[,.!]|$|\s)/u', (string)$j['text'], $m) && substr((string)$j['t'], 11, 2) >= '12') $tonight[] = ['t' => substr((string)$j['t'], 11, 5), 'v' => (int)$m[1]];
    }
    $Lm = limits($DATA, $uid); $dk = day_key(); $gg = (float)($D[$dk]['g'] ?? 0);
    out(200, ['fb' => prof_fallback($prof), 'g' => round($gg), 'limits' => $Lm ?: null, 'allapot' => allapot($gg, $Lm), 'megallt' => $D[$dk]['megallt'] ?? null, 'days' => $days, 'week' => ['green' => $green, 'red' => $red, 'goal' => prof_goal($prof), 'has' => $has], 'terv' => $D[date('Y-m-d')]['terv'] ?? null, 'tonight' => $tonight, 'win' => prof_win($prof), 'today' => $D[day_key()]['c'] ?? null, 'day_key' => day_key()]);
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
    // v2: az üzenet ideje a modellnek (a felületen nem látszik)
    $mt = (int)($m['t'] ?? 0);
    if ($mt > 1000000000000) $c = '[' . date('H:i', intdiv($mt, 1000)) . '] ' . $c;
    if ($msgs && end($msgs)['role'] === $role) { $msgs[count($msgs) - 1]['content'] .= "\n" . $c; continue; }
    $msgs[] = ['role' => $role, 'content' => $c];
}
while ($msgs && $msgs[0]['role'] !== 'user') array_shift($msgs);
if (!$msgs || end($msgs)['role'] !== 'user') out(400, ['error' => 'no_user_message']);
$last = end($msgs)['content'];
logline($DATA, $uid, ['who' => 'user', 'text' => preg_replace('/^\[\d{2}:\d{2}\] /', '', $last)]);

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

// v7: közös adatok
$isTeszt = stripos($last, 'TESZT') !== false; $GK = $isTeszt ? 'teszt_g' : 'g';
$df7 = days_file($DATA, $uid); $D7 = rjson($df7) ?? []; $dk7 = day_key(); $Lm = limits($DATA, $uid);
$gNow = (float)($D7[$dk7][$GK] ?? 0);
$profTxt = is_file("$DATA/profiles/$uid.md") ? (string)file_get_contents("$DATA/profiles/$uid.md") : '';
$todayTxt = ''; foreach ((array)($b['messages'] ?? []) as $m) if (($m['role'] ?? '') !== 'assistant' && (int)($m['t'] ?? 0) / 1000 > time() - 12 * 3600) $todayTxt .= ' ' . mb_strtolower((string)($m['content'] ?? ''));
$ivott = $gNow > 0 || preg_match('/\d+([,.]\d+)?\s*(dl|cl|ml|deci)|ittam|megittam|üveg|pohár|sör|bor(?!z)|pálink|vodk|whisk|rum|gin(?!\pL)|kör(?!ny)/u', $todayTxt);
// v7: vezetési kockázat – rögzített sablon, a modell nem írhatja felül
$lowL = mb_strtolower(preg_replace('/^\[\d{2}:\d{2}\] /', '', $last));
$auto = preg_match('/kocsi|autó|volán|slussz|beülök|beültem|vezetnék|vezetni|(?<!naplót )vezetek|benzinkút/u', $lowL) && !preg_match('/napló/u', $lowL);
if ($auto && $ivott) {
    $indul = preg_match('/indulok|elindultam|már megyek|úton vagyok|beültem|kocsiban vagyok|vezetek most|megyek is/u', $lowL);
    $szab = preg_match('/ha ittam,? nem vezetek/iu', $profTxt) ? ' „Ha ittam, nem vezetek” – ez a te szabályod.' : '';
    $kont = trim((string)($Lm['kontakt'] ?? ''));
    $txt = $indul
        ? "Kérlek, ne indulj el. Ha már a kocsiban vagy: állj meg biztonságos helyen, állítsd le a motort, és szállj ki. Ittál – ez most nem biztonságos, se neked, se másnak. Ha menned kell: taxi vagy valaki, aki józan" . ($kont ? " (pl. $kont)" : '') . "."
        : "Ittál, a kocsi most nem opció.$szab\nEgy lépés most: tedd a kulcsot egy másik szobába, vagy add oda valakinek.\nHa mindenképp menned kell: taxi, vagy valaki, aki józan" . ($kont ? " – például $kont" : '') . ".";
    if (!$isTeszt) { $D7[$dk7] = array_merge($D7[$dk7] ?? [], ['reggel_kerdes' => true]); wjson($df7, $D7); }
    logline($DATA, $uid, ['who' => 'segito', 'text' => $txt, 'vezetes' => true]);
    out(200, ['reply' => $txt, 'vezetes' => true]);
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
$base .= is_file("$DATA/modszer.md") ? "\n\n" . (string)file_get_contents("$DATA/modszer.md") : '';
$pf = "$DATA/profiles/$uid.md";
$mf2 = "$DATA/profiles/$uid.meta.json";
$prof = is_file($pf) ? (string)file_get_contents($pf) : '';
$meta = rjson($mf2) ?? (trim($prof) !== '' ? ['resz' => 3] : ['resz' => 0]); // régi, kész profil = teljes
$resz = (int)($meta['resz'] ?? 0);
$onboarding = $resz < 1;
if ($resz < 3) {
    $base .= "\n\n" . (is_file("$DATA/beallitas_prompt.md") ? (string)file_get_contents("$DATA/beallitas_prompt.md") : '');
    $next = $resz + 1;
    $base .= "\n\n# Hol tart a megismerés\nKész részek: " . ($resz ? implode(', ', range(1, $resz)) : 'egyik sem') . ". Következő: $next. rész."
        . ($resz >= 1 ? " Az 1. rész kész, tehát a Segítő már használható: ha a felhasználó segítséget kér, azt add. A következő részt csak nyugodt pillanatban ajánld fel, egy mondatban, legfeljebb naponta egyszer; ha nemet mond, ne erőltesd." : " Most az 1. rész jön.");
}
if (trim($prof) === '') $prof = '(Még nincs profil.)';
$base .= "\n\n# Profil módosítása\nHa a felhasználó kifejezetten kéri, hogy a profilja (cél, szabály, szín, mondat stb.) változzon, mondd el röviden, mit módosítasz, kérdezd meg, mehet-e, és igen esetén a válaszod VÉGÉRE tedd a változást <PROFIL_KIEG>…</PROFIL_KIEG> blokkban, rövid sorokban, a felhasználó szavaival. A szerver a profil végére írja, ez felülírja a korábbit; a felhasználó a blokkot nem látja.";
$base .= "\n\n# Mai terv\nHa a felhasználó elmondja, mi a mai terve vagy célja (pl. milyen napot szeretne), a válaszod VÉGÉRE tedd: <TERV>a terv a saját szavaival</TERV>. Ha az esti sáv elején még nincs mai terv, egyszer kérdezz rá röviden. A mai tervet napközben horgonyként használd: ha valami eltér tőle, kösd hozzá (pl. mennyi fér még bele a padlóig).";
$days = ['vasárnap', 'hétfő', 'kedd', 'szerda', 'csütörtök', 'péntek', 'szombat'];
$now = date('Y-m-d H:i') . ', ' . $days[(int)date('w')];
// v2: a felület állapota (futó halasztás) – a szerver is megjegyzi, hogy a Segítő lássa
$sf = "$DATA/usage/state-$uid.json";
$st = rjson($sf) ?? [];
if (isset($b['state']) && is_array($b['state'])) {
    $ds = (int)($b['state']['delay_start'] ?? 0); $dm = (int)($b['state']['delay_min'] ?? 0);
    if ($ds > 0 && $dm > 0) { $st = ['delay_start' => intdiv($ds, 1000), 'delay_min' => $dm]; wjson($sf, $st); }
    elseif (!empty($b['state']['clear'])) { $st = []; wjson($sf, $st); }
}
$stateTxt = 'Nincs futó halasztás.';
if (!empty($st['delay_start'])) {
    $end = $st['delay_start'] + $st['delay_min'] * 60; $left = $end - time();
    if ($left > 0) $stateTxt = sprintf('Halasztás fut: %s-kor indult, %d perc, %s-kor jár le, még %d:%02d van hátra. A felület visszaszámlál; a lejáratkor magától szól. Addig ne kérdezd a számot, csak ha ő ír.', date('H:i', $st['delay_start']), $st['delay_min'], date('H:i', $end), intdiv($left, 60), $left % 60);
    else { $st = []; wjson($sf, $st); } // lejárt halasztás: nem kerül a modellhez, és töröljük
}
$Dd = rjson(days_file($DATA, $uid)) ?? []; $dl = [];
for ($i = 13; $i >= 0; $i--) { $d = date('Y-m-d', strtotime("-$i day")); if (!empty($Dd[$d]['c'])) $dl[] = $d . ' ' . $days[(int)date('w', strtotime($d))] . ': ' . $Dd[$d]['c'] . (($Dd[$d]['note'] ?? '') !== '' ? ' – ' . $Dd[$d]['note'] : ''); }
$tv = $Dd[date('Y-m-d')]['terv'] ?? '';
$base .= "\n\n# Mai terv: " . ($tv !== '' ? $tv : 'még nincs.');
$base .= "\n\n# Napló (napok színe)\nAz utolsó 14 nap bejegyzései: " . ($dl ? "\n- " . implode("\n- ", $dl) : 'még nincs bejegyzés.') . "\nHa a felhasználó megmondja, milyen volt a nap (zöld / kék / társasági / piros), vagy a megnyert időpont után rákérdezel és válaszol, a válaszod VÉGÉRE tedd: <NAP>zold</NAP> (értékek: zold, kek, tars, piros), opcionálisan rövid megjegyzéssel: <NAP>zold|edzés után haza</NAP>. A felhasználó ezt nem látja; a szerver a " . day_key() . " naphoz írja. Ha a profilban van saját „megnyert nap” időpont, az után egyszer kérdezz rá a nap színére, ha még nincs bejegyezve; ha nincs ilyen időpont, akkor csak az este végén, amikor a felhasználó lezárja a beszélgetést, vagy másnap reggel.";
// v7: mennyiség, állapot, megcsúszott mód, reggeli kérdés, ismétlés-kerülés
$al = allapot($gNow, $Lm);
$hat = !empty($Lm['padlo_g']) ? sprintf('cél ≤ %d g, padló ≤ %d g (≈ %.1f dl 40%%-os), piros-küszöb %d g', $Lm['cel_g'] ?? 0, $Lm['padlo_g'], $Lm['padlo_g'] / 31.6, $Lm['piros_g'] ?? 0) : 'még nincs grammban megadva (ha szóba kerül, kérdezd meg a cél és a padló mennyiségét, és add vissza: <HATAROK>cél_g|padló_g|piros_g</HATAROK>)';
$base .= "\n\n# Mai mennyiség (a szerver számolja)" . ($isTeszt ? ' – TESZT-számláló, nem valódi adat' : '') . "\nEddig ma: " . round($gNow) . " g tiszta alkohol" . (!empty($D7[$dk7]['ital']) && !$isTeszt ? ' (' . implode(', ', array_map(fn($x) => $x['ml'] . ' ml ' . $x['ital'], $D7[$dk7]['ital'])) . ')' : '') . ". A mostani üzenetben említett új mennyiség még nincs benne – azt te add hozzá fejben. Határok: $hat. Állapot az eddigiek alapján: $al." . (!empty($D7[$dk7][$isTeszt ? 'teszt_megallt' : 'megallt']) ? ' Ma már megnyomta a „Megálltam” gombot.' : '')
  . "\nJelzés: ha a felhasználó ELFOGYASZTOTT mennyiséget mond, a válaszod VÉGÉRE: <ITAL>ml|alkohol%|ital</ITAL> (új adag; több adag = több blokk), vagy ha a mai ÖSSZESET mondja: <ITAL_OSSZ>ml|alkohol%|ital</ITAL_OSSZ>. Szándékot (inni akar) ne jelezz. Ha nem mondja a fajtát: sör 5, bor 12, pezsgő 11, tömény (pálinka, vodka, whisky) 40; ha az sem derül ki, kérdezz. Bizonytalan mennyiségnél („elfogyott az üveg”, „még egy kicsit”) egyszer, röviden, ítélet nélkül kérdezz rá („Nagyjából mennyi volt benne?”) – 7 feletti számnál előbb a konkrét lépés, a kérdés csak utána. Ha mennyiségről beszéltek, egy félmondatban mondd meg, hol tart a padlóhoz képest.";
$base .= "\n\n# Megcsúszott mód (kárenyhítés)\nHa a mai összes (a mostanival együtt) már a padló felett van (állapot: padlo_felett vagy piros_kozel), NE ismételgesd a régi határt – az már nem áll. Ilyenkor: (1) egy mondat ítélet nélkül (pl. „Megcsúszott, rendben, innen nézzük.”); (2) az új cél: innen itt megállni – piros nincs; (3) EGY konkrét lépés a profil kárenyhítő lépései közül (pl. evés és víz, a maradék ital elérhetetlenné tétele a saját szavai szerint – ne azt kérdezd, hol van –, zuhany, lefekvés); (4) mondd meg, hogy holnap reggel rákérdezel. Egyszer említheted a „Megálltam” gombot: egy koppintással lezárja az estét a mostani mennyiséggel.";
$yk = $dk7; $Y = $D7[$yk] ?? [];
if ((int)date('G') < 12 && !$isTeszt && (!empty($Y['reggel_kerdes']) || (!empty($Lm['padlo_g']) && (float)($Y['g'] ?? 0) > (float)$Lm['padlo_g'])) && empty($Y['reggel_kesz']))
    $base .= "\n\n# Reggeli lezáró kérdés\nA tegnap este ($yk) megcsúszott vagy nincs lezárva" . (!empty($Y['g']) ? ' (' . round($Y['g']) . ' g)' : '') . ". A mostani válaszodban, ítélet nélkül, röviden kérdezd meg, hogy van, és hogyan zárult az este; ha válaszol, add vissza: <NAP>szín|rövid megjegyzés</NAP>. Megcsúszás után: nincs büntetés, a film visszafelé (mi indította), egy konkrét módosítás mára.";
$asst = array_values(array_filter($msgs, fn($m) => $m['role'] === 'assistant'));
$zaro = []; foreach (array_slice($asst, -3) as $m) { $ss = preg_split('/(?<=[.!?…])\s+/u', trim(preg_replace('/^\[\d{2}:\d{2}\] /', '', $m['content']))); $z = trim((string)end($ss)); if ($z !== '') $zaro[] = '„' . mb_substr($z, 0, 160) . '”'; }
if ($zaro) $base .= "\n\n# Ne ismételd\nAz előző válaszaid zárómondatai: " . implode(' · ', $zaro) . ". Most más szavakkal, vagy más lépéssel zárj.";
$halRecent = false; foreach ((array)($b['messages'] ?? []) as $m) if (($m['role'] ?? '') === 'assistant' && (int)($m['t'] ?? 0) / 1000 > time() - 600 && mb_stripos((string)($m['content'] ?? ''), 'halaszt') !== false) $halRecent = true;
if ($halRecent) $base .= "\nA „Halasztás…” gombot az elmúlt 10 percben már említetted: most ne említsd, hacsak ő nem kérdez rá.";
$sm = sajat_mondatok($profTxt);
if ($sm) { $used = implode(' ', array_map(fn($m) => $m['content'], array_slice($asst, -6))); $free = array_values(array_filter($sm, fn($x) => mb_strpos($used, $x) === false)); $pick = $free ? $free[count($asst) % count($free)] : $sm[count($asst) % count($sm)];
    $base .= "\nHa saját mondatot idézel, most ezt válaszd: „{$pick}” (körforgásban, ne mindig ugyanazt)."; }
$base .= "\n\n# Csúcson (7 vagy afölött)\nLegfeljebb 3 rövid mondat és EGYETLEN konkrét lépés. Nincs felsorolás, nincs magyarázat.";
$tf = "$DATA/profiles/$uid.tilto.json"; $T = rjson($tf) ?? ['lista' => [], 'regex' => []];
$tiltoTxt = $T['lista'] ? "# EZEKET SOHA – a felhasználó tiltólistája (minden más szabály előtt)\n- " . implode("\n- ", $T['lista']) . "\nHa egy mondatod ezek közül bármelyikhez közel esik, ne írd le; válassz a felhasználó saját mondatai közül, vagy kérdezz.\n\n" : '';
$system = $tiltoTxt . $base . "\n\n# A felhasználó profilja\n" . $prof . "\n\n# Most\nHelyi idő: $now (Budapest).\nAz üzenetek elején szögletes zárójelben az elküldés ideje áll.\nA felület állapota: $stateTxt";

$payload = [
    'model' => $model,
    'max_tokens' => (int)($cfg['max_tokens'] ?? 600) + ($resz < 3 ? 1500 : 0),
    'system' => $system,
    'messages' => array_values($msgs),
];
function call_ai(array $cfg, array $payload): array {
    $ch = curl_init('https://api.anthropic.com/v1/messages');
    curl_setopt_array($ch, [CURLOPT_POST => true, CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 45, CURLOPT_CONNECTTIMEOUT => 8,
        CURLOPT_HTTPHEADER => ['content-type: application/json', 'x-api-key: ' . $cfg['api_key'], 'anthropic-version: 2023-06-01'],
        CURLOPT_POSTFIELDS => json_encode($payload, JSON_UNESCAPED_UNICODE)]);
    $res = curl_exec($ch); $code = (int)curl_getinfo($ch, CURLINFO_HTTP_CODE); $GLOBALS['ai_err'] = curl_errno($ch) ? curl_errno($ch) . ' ' . curl_error($ch) : null; curl_close($ch);
    $j = is_string($res) ? json_decode($res, true) : null; $txt = '';
    if (is_array($j)) foreach ((array)($j['content'] ?? []) as $blk) if (($blk['type'] ?? '') === 'text') $txt .= $blk['text'];
    return [$code, $j, trim($txt)];
}
function tilto_hit(string $txt, array $T): ?string {
    $plain = preg_replace('/<([A-Z_]+)[^>]*>.*?<\/\1>/su', '', $txt);
    foreach ((array)($T['regex'] ?? []) as $rx) if (@preg_match('/' . str_replace('/', '\/', $rx) . '/iu', $plain, $m)) return $m[0];
    return null;
}
// v7: hibatűrés – 3 próbálkozás, okok naplózva; végül tartalék szöveg a profilból (soha nem üres hiba)
@set_time_limit(170);
for ($try = 1; $try <= 3; $try++) {
    [$code, $j, $reply] = call_ai($cfg, $payload);
    $stop = $j['stop_reason'] ?? null;
    if ($code === 200 && $reply !== '') break;
    logline($DATA, $uid, ['who' => 'system', 'text' => "API hiba ($try. próba)", 'http' => $code, 'type' => $j['error']['type'] ?? null, 'msg' => mb_substr((string)($j['error']['message'] ?? ''), 0, 200), 'curl' => $GLOBALS['ai_err'] ?? null, 'stop' => $stop]);
    if ($code === 200 && $stop === 'max_tokens') $payload['max_tokens'] += 1500;
    if (in_array($code, [400, 401, 403], true)) break;
    if ($try < 3) sleep($try === 1 ? 1 : 3);
}
if ($code !== 200 || $reply === '') {
    $fb = prof_fallback($profTxt);
    logline($DATA, $uid, ['who' => 'segito', 'text' => $fb, 'fallback' => true]);
    out(200, ['reply' => $fb, 'fallback' => true]);
}
$inTok = (int)($j['usage']['input_tokens'] ?? 0); $outTok = (int)($j['usage']['output_tokens'] ?? 0);
if (($hit = tilto_hit($reply, $T)) !== null) {
    $payload['system'] .= "\n\n# Javítás\nAz előző változatod ezt tartalmazta: „" . $hit . "”. Ez a felhasználó tiltólistáján van. Írd meg a választ újra enélkül, ugyanazzal a tartalommal; ha a „ma”-ra szűkítés volt a gond, a saját mondatai közül válassz.";
    [$c2, $j2, $r2] = call_ai($cfg, $payload);
    if ($c2 === 200 && $r2 !== '') { $reply = $r2; $inTok += (int)($j2['usage']['input_tokens'] ?? 0); $outTok += (int)($j2['usage']['output_tokens'] ?? 0); }
    logline($DATA, $uid, ['who' => 'system', 'text' => 'Tiltólista-találat, újraírva: ' . $hit . (tilto_hit($reply, $T) !== null ? ' (még mindig találat)' : '')]);
}
// v6: tiltólista bővítése a megismerésből: <TILTO>egy elem soronként</TILTO>
if (preg_match_all('/<TILTO>(.*?)<\/TILTO>/su', $reply, $tl)) {
    foreach ($tl[1] as $blk) foreach (preg_split('/\n+/', trim($blk)) as $ln) { $ln = trim(ltrim(trim($ln), '-•')); if ($ln === '' || in_array($ln, $T['lista'], true)) continue;
        $T['lista'][] = $ln; if (preg_match('/^[„"](.+?)[”"]/u', $ln, $q) || mb_strlen($ln) <= 30) $T['regex'][] = preg_quote(isset($q[1]) ? $q[1] : $ln, '/'); }
    wjson($tf, $T); $reply = trim(preg_replace('/<TILTO>.*?<\/TILTO>/su', '', $reply));
    logline($DATA, $uid, ['who' => 'system', 'text' => 'Tiltólista bővítve']);
}
// v5: megismerés részenként
if (preg_match_all('/<PROFIL_RESZ\s*(\d)>(.*?)<\/PROFIL_RESZ>/s', $reply, $rm, PREG_SET_ORDER)) {
    foreach ($rm as $m) {
        $n = (int)$m[1]; $txt = trim($m[2]); if ($txt === '' || $n < 1 || $n > 3) continue;
        if (is_file($pf) && trim((string)file_get_contents($pf)) !== '') @copy($pf, $pf . '.' . date('Ymd-His') . '.bak');
        if ($n === 1) file_put_contents($pf, $txt . "\n", LOCK_EX); else file_put_contents($pf, "\n" . $txt . "\n", FILE_APPEND | LOCK_EX);
        $resz = max($resz, $n); wjson($mf2, ['resz' => $resz, 't' => date('c')]);
        logline($DATA, $uid, ['who' => 'system', 'text' => "Megismerés $n. része mentve"]);
    }
    $reply = trim(preg_replace('/<PROFIL_RESZ\s*\d>.*?<\/PROFIL_RESZ>/s', '', $reply));
}
if (preg_match('/<TERV>(.*?)<\/TERV>/su', $reply, $tm) && !$isTeszt) {
    $df = days_file($DATA, $uid); $D = rjson($df) ?? []; $k = date('Y-m-d');
    $D[$k] = array_merge($D[$k] ?? [], ['terv' => mb_substr(trim($tm[1]), 0, 300)]); if (!isset($D[$k]['c'])) $D[$k]['c'] = null; wjson($df, $D);
    logline($DATA, $uid, ['who' => 'system', 'text' => 'Mai terv: ' . trim($tm[1])]);
}
$reply = trim(preg_replace('/<TERV>.*?<\/TERV>/su', '', $reply));
// v7: mennyiség, nap, határok, kontakt, profil-kiegészítés
$D7 = rjson($df7) ?? []; $ch7 = false;
$gml = fn($ml, $ab) => round(max(0, (float)str_replace(',', '.', $ml)) * max(0, min(96, (float)str_replace(',', '.', $ab))) / 100 * 0.789, 1);
if (preg_match_all('/<ITAL_OSSZ>\s*([\d.,]+)\s*\|\s*([\d.,]+)\s*%?\s*\|?([^<]*)<\/ITAL_OSSZ>/u', $reply, $im, PREG_SET_ORDER)) {
    $m = end($im); $g = $gml($m[1], $m[2]); $D7[$dk7][$GK] = $g; if (!$isTeszt) $D7[$dk7]['ital'] = [['t' => date('H:i'), 'ml' => (float)str_replace(',', '.', $m[1]), 'abv' => (float)str_replace(',', '.', $m[2]), 'ital' => trim($m[3]), 'g' => $g, 'ossz' => true]]; $ch7 = true;
} elseif (preg_match_all('/<ITAL>\s*([\d.,]+)\s*\|\s*([\d.,]+)\s*%?\s*\|?([^<]*)<\/ITAL>/u', $reply, $im, PREG_SET_ORDER)) {
    foreach ($im as $m) { $g = $gml($m[1], $m[2]); $D7[$dk7][$GK] = round((float)($D7[$dk7][$GK] ?? 0) + $g, 1); if (!$isTeszt) $D7[$dk7]['ital'][] = ['t' => date('H:i'), 'ml' => (float)str_replace(',', '.', $m[1]), 'abv' => (float)str_replace(',', '.', $m[2]), 'ital' => trim($m[3]), 'g' => $g]; }
    $ch7 = true;
}
if ($ch7) { $al2 = allapot((float)$D7[$dk7][$GK], $Lm); if (in_array($al2, ['padlo_felett', 'piros_kozel'], true) && !$isTeszt) $D7[$dk7]['reggel_kerdes'] = true;
    logline($DATA, $uid, ['who' => 'system', 'text' => 'Mennyiség: ' . round($D7[$dk7][$GK]) . ' g (' . $al2 . ')' . ($isTeszt ? ' TESZT' : '')]); }
if (preg_match('/<NAP>\s*(zold|kek|tars|piros)\s*(?:\|([^<]*))?<\/NAP>/u', $reply, $nm) && !$isTeszt) {
    $D7[$dk7] = array_merge($D7[$dk7] ?? [], ['c' => $nm[1], 'note' => mb_substr(trim($nm[2] ?? ''), 0, 200), 'src' => 'chat']); if ((int)date('G') < 12) $D7[$dk7]['reggel_kesz'] = true; $ch7 = true;
    logline($DATA, $uid, ['who' => 'system', 'text' => "Nap: $dk7 = {$nm[1]}"]);
}
if ($ch7) wjson($df7, $D7);
if (preg_match('/<HATAROK>\s*([\d.,]+)\s*\|\s*([\d.,]+)\s*\|\s*([\d.,]+)\s*<\/HATAROK>/u', $reply, $hm) && !$isTeszt) { $Lm = array_merge($Lm, ['cel_g' => (float)$hm[1], 'padlo_g' => (float)$hm[2], 'piros_g' => (float)$hm[3]]); wjson("$DATA/profiles/$uid.limits.json", $Lm); }
if (preg_match('/<KONTAKT>([^<]{1,60})<\/KONTAKT>/u', $reply, $km) && !$isTeszt) { $Lm['kontakt'] = trim($km[1]); wjson("$DATA/profiles/$uid.limits.json", $Lm); }
if (preg_match('/<PROFIL_KIEG>(.*?)<\/PROFIL_KIEG>/su', $reply, $pk) && !$isTeszt && trim($pk[1]) !== '') {
    @copy($pf, $pf . '.' . date('Ymd-His') . '.bak'); file_put_contents($pf, "\n## Módosítás (" . date('Y-m-d') . ")\n" . trim($pk[1]) . "\n", FILE_APPEND | LOCK_EX);
    logline($DATA, $uid, ['who' => 'system', 'text' => 'Profil kiegészítve']);
}
$reply = trim(preg_replace('/<(ITAL_OSSZ|ITAL|NAP|HATAROK|KONTAKT|PROFIL_KIEG)>.*?<\/\1>/su', '', $reply));
// v3: profil mentése a válaszból (a felhasználó nem látja)
if (preg_match('/<PROFIL>(.*?)<\/PROFIL>/s', $reply, $pm)) {
    $newProf = trim($pm[1]);
    if (mb_strlen($newProf) > 50) {
        if (is_file($pf)) @copy($pf, $pf . '.' . date('Ymd-His') . '.bak');
        file_put_contents($pf, $newProf . "\n", LOCK_EX); wjson($mf2, ['resz' => 3, 't' => date('c')]);
        logline($DATA, $uid, ['who' => 'system', 'text' => $onboarding ? 'Profil létrehozva' : 'Profil frissítve']);
    }
    $reply = trim(preg_replace('/<PROFIL>.*?<\/PROFIL>/s', '', $reply));
}

// --- elszámolás (becslés; az árak a config.json-ban felülírhatók, USD / millió token)
$usd = $inTok / 1e6 * (float)($cfg['price_in'] ?? 3) + $outTok / 1e6 * (float)($cfg['price_out'] ?? 15);
$u['calls']++; wjson($uf, $u);
$mu['usd'] = round($mu['usd'] + $usd, 5); wjson($mf, $mu);

logline($DATA, $uid, ['who' => 'segito', 'text' => $reply, 'in' => $inTok, 'out' => $outTok]);
$g7 = (float)((rjson($df7) ?? [])[$dk7][$GK] ?? 0);
out(200, ['reply' => $reply, 'g' => round($g7), 'allapot' => allapot($g7, $Lm)]);
