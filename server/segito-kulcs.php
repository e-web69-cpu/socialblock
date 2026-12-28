<?php
/**
 * Egyszeri kulcsbeállító a Segítőhöz. Csak érvényes, egyszer használható tokennel működik
 * (../socialock-private/segito/setup-token.txt). Sikeres mentés után a token törlődik.
 * A kulcs a config.json-ba kerül; az oldal soha nem írja vissza.
 */
declare(strict_types=1);
header('Cache-Control: no-store');
header('X-Robots-Tag: noindex');
$DATA = dirname(__DIR__) . '/socialock-private/segito';
$tf = "$DATA/setup-token.txt";
$tok = is_file($tf) ? trim((string)file_get_contents($tf)) : '';
$given = (string)($_GET['t'] ?? $_POST['t'] ?? '');
if ($tok === '' || !hash_equals($tok, $given)) { http_response_code(403); echo 'Nincs jogosultság.'; exit; }
$msg = '';
if (($_SERVER['REQUEST_METHOD'] ?? '') === 'POST') {
    $k = trim((string)($_POST['k'] ?? ''));
    if (!preg_match('/^sk-ant-[A-Za-z0-9_\-]{20,}$/', $k)) $msg = 'Ez nem Anthropic API-kulcsnak látszik.';
    else {
        $cf = "$DATA/config.json";
        $c = is_file($cf) ? (json_decode((string)file_get_contents($cf), true) ?: []) : [];
        $c['api_key'] = $k;
        file_put_contents($cf, json_encode($c, JSON_UNESCAPED_SLASHES | JSON_PRETTY_PRINT), LOCK_EX);
        @chmod($cf, 0600);
        @unlink($tf);
        echo '<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width"><p style="font:18px system-ui;padding:24px">A kulcs elmentve. Ez az oldal többé nem használható.</p>';
        exit;
    }
}
?><!doctype html><html lang="hu"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><meta name="robots" content="noindex"><title>Segítő kulcs</title></head>
<body style="font:16px system-ui;padding:24px;max-width:520px">
<h2>Segítő – API-kulcs</h2>
<p><?= htmlspecialchars($msg) ?></p>
<form method="post" autocomplete="off">
<input type="hidden" name="t" value="<?= htmlspecialchars($given) ?>">
<label for="k">API-kulcs</label><br>
<input type="password" id="k" name="k" style="width:100%;padding:10px;font-size:16px" autocomplete="off"><br><br>
<button type="submit" style="padding:10px 18px;font-size:16px">Mentés</button>
</form></body></html>
