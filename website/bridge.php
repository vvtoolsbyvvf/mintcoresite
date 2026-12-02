<?php
declare(strict_types=1);

const MAX_BODY_BYTES = 1048576;
const MAX_EVENTS = 500;
const MAX_COMMANDS = 100;

header('X-Content-Type-Options: nosniff');
header('X-Frame-Options: DENY');
header('Referrer-Policy: no-referrer');
header('Cache-Control: no-store');

$forwardedProto = strtolower(trim((string)($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '')));
$isHttps = (isset($_SERVER['HTTPS']) && strtolower((string)$_SERVER['HTTPS']) !== 'off')
    || $forwardedProto === 'https';
$isLocalRequest = in_array($_SERVER['REMOTE_ADDR'] ?? '', ['127.0.0.1', '::1'], true);
if (!$isHttps && !$isLocalRequest) {
    send_json(400, ['error' => 'HTTPS is required.']);
}
if ($isHttps) {
    header('Strict-Transport-Security: max-age=31536000');
}

$settings = require __DIR__ . '/bridge-config.php';
if (!is_array($settings)) {
    send_json(500, ['error' => 'Relay configuration is invalid.']);
}

$action = (string)($_GET['action'] ?? '');
if ($action === 'plugin' || ($action === '' && $_SERVER['REQUEST_METHOD'] === 'POST')) {
    handle_plugin_request($settings);
}

if ($action === 'login') {
    start_dashboard_session($isHttps);
    handle_login($settings);
}

if ($action === 'second-factor') {
    start_dashboard_session($isHttps);
    handle_second_factor($settings);
}

if ($action === 'activate') {
    start_dashboard_session($isHttps);
    handle_activate($settings);
}

if ($action === 'discord-callback') {
    start_dashboard_session($isHttps);
    handle_discord_callback($settings);
}

start_dashboard_session($isHttps);
if (!is_dashboard_authorized($settings)) {
    send_json(401, ['error' => 'Zaloguj sie ponownie.']);
}

if ($action === 'state' && $_SERVER['REQUEST_METHOD'] === 'GET') {
    handle_state();
}

if ($action === 'command' && $_SERVER['REQUEST_METHOD'] === 'POST') {
    handle_command();
}

if ($action === 'complete' && $_SERVER['REQUEST_METHOD'] === 'POST') {
    handle_completion_request();
}

if ($action === 'completion-result' && $_SERVER['REQUEST_METHOD'] === 'GET') {
    handle_completion_result();
}

send_json(404, ['error' => 'Unknown relay action.']);

function send_json(int $status, array $data): never
{
    http_response_code($status);
    header('Content-Type: application/json; charset=utf-8');
    echo json_encode($data, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_INVALID_UTF8_SUBSTITUTE);
    exit;
}

function handle_login(array $settings): never
{
    if ($_SERVER['REQUEST_METHOD'] !== 'POST') {
        send_json(405, ['error' => 'Use POST to log in.']);
    }

    $now = time();
    $windowStart = (int)($_SESSION['login_window'] ?? 0);
    if ($now - $windowStart > 600) {
        $_SESSION['login_window'] = $now;
        $_SESSION['login_attempts'] = 0;
    }
    if ((int)($_SESSION['login_attempts'] ?? 0) >= 8) {
        send_json(429, ['error' => 'Za duzo prob. Sprobuj ponownie za 10 minut.']);
    }
    $_SESSION['login_attempts'] = (int)($_SESSION['login_attempts'] ?? 0) + 1;

    $expected = (string)($settings['dashboard_password'] ?? '');
    $supplied = (string)($_POST['password'] ?? '');
    if (strlen($expected) < 16 || str_starts_with($expected, 'CHANGE_THIS_') || !hash_equals($expected, $supplied)) {
        send_json(401, ['error' => 'Nieprawidlowe haslo panelu.']);
    }

    $_SESSION['login_attempts'] = 0;
    $_SESSION['login_window'] = $now;
    if (!session_regenerate_id(true)) {
        send_json(500, ['error' => 'Nie udało się zabezpieczyć sesji logowania.']);
    }
    $_SESSION['primary_authenticated'] = true;
    $_SESSION['second_factor_verified'] = false;
    $_SESSION['second_factor_passed'] = false;
    $_SESSION['discord_authenticated'] = false;
    $_SESSION['primary_password_hash'] = hash('sha256', $expected);
    $_SESSION['authenticated_at'] = $now;
    send_json(200, ['ok' => true]);
}

function handle_second_factor(array $settings): never
{
    if ($_SERVER['REQUEST_METHOD'] !== 'POST') {
        send_json(405, ['error' => 'Use POST to verify the additional password.']);
    }
    if (empty($_SESSION['primary_authenticated'])) {
        send_json(401, ['error' => 'Zaloguj sie ponownie.']);
    }

    $now = time();
    $windowStart = (int)($_SESSION['factor_window'] ?? 0);
    if ($now - $windowStart > 600) {
        $_SESSION['factor_window'] = $now;
        $_SESSION['factor_attempts'] = 0;
    }
    if ((int)($_SESSION['factor_attempts'] ?? 0) >= 8) {
        send_json(429, ['error' => 'Za duzo prob. Sprobuj ponownie za 10 minut.']);
    }
    $_SESSION['factor_attempts'] = (int)($_SESSION['factor_attempts'] ?? 0) + 1;

    $expected = (string)($settings['second_factor_password'] ?? '');
    if (strlen($expected) < 24) {
        send_json(503, ['error' => 'Dodatkowe zabezpieczenie nie jest skonfigurowane.']);
    }
    $supplied = (string)($_POST['password'] ?? '');
    if (!hash_equals($expected, $supplied)) {
        send_json(401, ['error' => 'Nieprawidlowe haslo.']);
    }

    $_SESSION['factor_attempts'] = 0;
    $_SESSION['second_factor_verified'] = true;
    $_SESSION['second_factor_passed'] = false;
    $_SESSION['second_factor_password_hash'] = hash('sha256', $expected);
    send_json(200, ['ok' => true]);
}

function handle_activate(array $settings): never
{
    if ($_SERVER['REQUEST_METHOD'] !== 'POST') {
        send_json(405, ['error' => 'Use POST to start Discord login.']);
    }
    if (!are_passwords_verified($settings)) {
        send_json(401, ['error' => 'Weryfikacja dostepu nie powiodla sie.']);
    }

    try {
        $discord = discord_oauth_settings($settings);
    } catch (RuntimeException $error) {
        send_json(503, ['error' => $error->getMessage()]);
    }

    $state = bin2hex(random_bytes(32));
    $_SESSION['discord_oauth_state'] = $state;
    $_SESSION['discord_oauth_started'] = time();
    $_SESSION['discord_authenticated'] = false;
    $_SESSION['second_factor_passed'] = false;
    $authorizeUrl = 'https://discord.com/oauth2/authorize?' . http_build_query([
        'client_id' => $discord['client_id'],
        'response_type' => 'code',
        'redirect_uri' => $discord['redirect_uri'],
        'scope' => 'identify guilds.members.read',
        'state' => $state,
        'prompt' => 'consent',
    ], '', '&', PHP_QUERY_RFC3986);
    send_json(200, ['authorizationUrl' => $authorizeUrl]);
}

function start_dashboard_session(bool $secure): void
{
    if (session_status() === PHP_SESSION_ACTIVE) {
        return;
    }
    ini_set('session.use_strict_mode', '1');
    ini_set('session.use_only_cookies', '1');
    session_set_cookie_params([
        'lifetime' => 0,
        'path' => '/',
        'secure' => $secure,
        'httponly' => true,
        'samesite' => 'Lax',
    ]);
    if (!session_start()) {
        send_json(500, ['error' => 'Nie udało się uruchomić sesji logowania.']);
    }
}

function is_dashboard_authorized(array $settings): bool
{
    $guildId = (string)($settings['discord_guild_id'] ?? '');
    $roleId = (string)($settings['discord_role_id'] ?? '');
    $verifiedAt = (int)($_SESSION['discord_verified_at'] ?? 0);
    if (!are_passwords_verified($settings)
        || empty($_SESSION['second_factor_passed'])
        || empty($_SESSION['discord_authenticated'])
        || $verifiedAt === 0
        || time() - $verifiedAt > 43200
        || $guildId === ''
        || $roleId === ''
        || !hash_equals($guildId, (string)($_SESSION['discord_guild_id'] ?? ''))
        || !hash_equals($roleId, (string)($_SESSION['discord_role_id'] ?? ''))) {
        return false;
    }
    return true;
}

function are_passwords_verified(array $settings): bool
{
    $authenticatedAt = (int)($_SESSION['authenticated_at'] ?? 0);
    $dashboardPassword = (string)($settings['dashboard_password'] ?? '');
    $secondFactorPassword = (string)($settings['second_factor_password'] ?? '');
    return !empty($_SESSION['primary_authenticated'])
        && !empty($_SESSION['second_factor_verified'])
        && $authenticatedAt !== 0
        && time() - $authenticatedAt <= 43200
        && strlen($dashboardPassword) >= 16
        && !str_starts_with($dashboardPassword, 'CHANGE_THIS_')
        && strlen($secondFactorPassword) >= 24
        && hash_equals(hash('sha256', $dashboardPassword), (string)($_SESSION['primary_password_hash'] ?? ''))
        && hash_equals(hash('sha256', $secondFactorPassword), (string)($_SESSION['second_factor_password_hash'] ?? ''));
}

function discord_oauth_settings(array $settings): array
{
    $clientId = (string)($settings['discord_client_id'] ?? '');
    $clientSecret = (string)($settings['discord_client_secret'] ?? '');
    $redirectUri = (string)($settings['discord_redirect_uri'] ?? '');
    $guildId = (string)($settings['discord_guild_id'] ?? '');
    $roleId = (string)($settings['discord_role_id'] ?? '');
    $parts = parse_url($redirectUri);
    if (!is_array($parts)) {
        throw new RuntimeException('Logowanie Discord nie jest skonfigurowane. Sprawdz Redirect URI.');
    }
    parse_str((string)($parts['query'] ?? ''), $query);
    if (!ctype_digit($clientId)
        || $clientSecret === ''
        || str_starts_with($clientSecret, 'REPLACE_')
        || strtolower((string)($parts['scheme'] ?? '')) !== 'https'
        || empty($parts['host'])
        || ($query['action'] ?? '') !== 'discord-callback'
        || !ctype_digit($guildId)
        || !ctype_digit($roleId)) {
        throw new RuntimeException('Logowanie Discord nie jest skonfigurowane. Sprawdz Client ID, Client Secret i Redirect URI.');
    }
    return [
        'client_id' => $clientId,
        'client_secret' => $clientSecret,
        'redirect_uri' => $redirectUri,
        'guild_id' => $guildId,
        'role_id' => $roleId,
    ];
}

function handle_discord_callback(array $settings): never
{
    if ($_SERVER['REQUEST_METHOD'] !== 'GET') {
        redirect_after_discord('error');
    }

    $expectedState = (string)($_SESSION['discord_oauth_state'] ?? '');
    $startedAt = (int)($_SESSION['discord_oauth_started'] ?? 0);
    $suppliedState = (string)($_GET['state'] ?? '');
    unset($_SESSION['discord_oauth_state'], $_SESSION['discord_oauth_started']);
    if ($expectedState === ''
        || $suppliedState === ''
        || !hash_equals($expectedState, $suppliedState)
        || $startedAt === 0
        || time() - $startedAt > 600
        || !are_passwords_verified($settings)) {
        redirect_after_discord('invalid');
    }
    if (isset($_GET['error'])) {
        redirect_after_discord('cancelled');
    }

    $code = (string)($_GET['code'] ?? '');
    if ($code === '' || strlen($code) > 2048) {
        redirect_after_discord('invalid');
    }

    try {
        $discord = discord_oauth_settings($settings);
        $token = discord_request_json('https://discord.com/api/v10/oauth2/token', 'POST', [
            'client_id' => $discord['client_id'],
            'client_secret' => $discord['client_secret'],
            'grant_type' => 'authorization_code',
            'code' => $code,
            'redirect_uri' => $discord['redirect_uri'],
        ]);
        $accessToken = (string)($token['access_token'] ?? '');
        if ($accessToken === '') {
            throw new RuntimeException('Discord did not return an access token.');
        }
        $user = discord_request_json('https://discord.com/api/v10/users/@me', 'GET', [], $accessToken);
    } catch (RuntimeException $error) {
        error_log('MintCore Discord OAuth: ' . $error->getMessage());
        redirect_after_discord('error');
    }

    $userId = (string)($user['id'] ?? '');
    if (!ctype_digit($userId)) {
        error_log('MintCore Discord OAuth: Discord returned an invalid user id.');
        redirect_after_discord('error');
    }

    try {
        $member = discord_request_json(
            'https://discord.com/api/v10/users/@me/guilds/' . $discord['guild_id'] . '/member',
            'GET',
            [],
            $accessToken
        );
    } catch (RuntimeException $error) {
        error_log('MintCore Discord guild check: ' . $error->getMessage());
        redirect_after_discord('membership');
    }

    $roles = array_map('strval', is_array($member['roles'] ?? null) ? $member['roles'] : []);
    if (!in_array($discord['role_id'], $roles, true)) {
        redirect_after_discord('role');
    }
    if (!session_regenerate_id(true)) {
        error_log('MintCore Discord OAuth: session id regeneration failed.');
        redirect_after_discord('error');
    }

    $_SESSION['discord_authenticated'] = true;
    $_SESSION['discord_user_id'] = $userId;
    $_SESSION['discord_guild_id'] = $discord['guild_id'];
    $_SESSION['discord_role_id'] = $discord['role_id'];
    $_SESSION['discord_verified_at'] = time();
    $_SESSION['second_factor_passed'] = true;
    redirect_after_discord('success');
}

function discord_request_json(string $url, string $method, array $fields = [], string $accessToken = ''): array
{
    $headers = [
        'Accept: application/json',
        'User-Agent: MintCoreDashboard/1.0',
    ];
    $options = [
        'method' => $method,
        'header' => '',
        'timeout' => 12,
        'ignore_errors' => true,
    ];
    if ($method === 'POST') {
        $headers[] = 'Content-Type: application/x-www-form-urlencoded';
        $options['content'] = http_build_query($fields, '', '&', PHP_QUERY_RFC3986);
    }
    if ($accessToken !== '') {
        $headers[] = 'Authorization: Bearer ' . $accessToken;
    }
    $options['header'] = implode("\r\n", $headers);
    $context = stream_context_create([
        'http' => $options,
        'ssl' => ['verify_peer' => true, 'verify_peer_name' => true],
    ]);
    $response = @file_get_contents($url, false, $context);
    $status = 0;
    foreach ($http_response_header ?? [] as $header) {
        if (preg_match('/^HTTP\/\S+\s+(\d{3})/', $header, $match) === 1) {
            $status = (int)$match[1];
        }
    }
    if (!is_string($response) || $status < 200 || $status >= 300) {
        throw new RuntimeException('Discord API returned HTTP ' . $status . '.');
    }
    $data = json_decode($response, true);
    if (!is_array($data)) {
        throw new RuntimeException('Discord API returned invalid JSON.');
    }
    return $data;
}

function redirect_after_discord(string $result): never
{
    $allowed = ['success', 'cancelled', 'membership', 'role', 'invalid', 'error'];
    if (!in_array($result, $allowed, true)) {
        $result = 'error';
    }
    header('Location: ./index.html?discord=' . rawurlencode($result), true, 303);
    exit;
}

function handle_state(): never
{
    $watch = (string)($_GET['watch'] ?? '');
    if ($watch !== '' && !valid_uuid($watch)) {
        send_json(400, ['error' => 'Invalid player id.']);
    }

    $snapshot = update_store(static function (array &$store) use ($watch): array {
        $store['watch'] = $watch === '' ? null : $watch;
        return [
            'online' => (int)($store['state']['online'] ?? 0),
            'players' => $store['state']['players'] ?? [],
            'sectors' => $store['state']['sectors'] ?? [],
            'gui' => $store['state']['gui'] ?? null,
            'events' => $store['events'] ?? [],
        ];
    });

    send_json(200, $snapshot);
}

function handle_command(): never
{
    $command = trim((string)($_POST['command'] ?? ''));
    $player = trim((string)($_POST['player'] ?? ''));
    if (str_starts_with($command, '/')) {
        $command = substr($command, 1);
    }
    if ($command === '' || strlen($command) > 1024 || preg_match('/[\r\n\x00]/', $command) === 1) {
        send_json(400, ['error' => 'Wpisz jedna komende do 1024 znakow.']);
    }
    if ($player !== '' && !valid_uuid($player)) {
        send_json(400, ['error' => 'Invalid player id.']);
    }

    $id = bin2hex(random_bytes(16));
    $queued = update_store(static function (array &$store) use ($id, $command, $player): bool {
        if (count($store['commands']) >= MAX_COMMANDS) {
            return false;
        }
        $store['commands'][] = [
            'id' => $id,
            'command' => $command,
            'player' => $player === '' ? null : $player,
            'state' => 'pending',
        ];
        return true;
    });
    if (!$queued) {
        send_json(503, ['error' => 'Command queue is full. Try again shortly.']);
    }

    send_json(200, ['ok' => true, 'message' => 'Komenda dodana do kolejki serwera.']);
}

function handle_completion_request(): never
{
    $command = (string)($_POST['command'] ?? '');
    $player = trim((string)($_POST['player'] ?? ''));
    $id = strtolower(trim((string)($_POST['requestId'] ?? '')));
    if ($command === '' || strlen($command) > 1024 || preg_match('/[\r\n\x00]/', $command) === 1 || !valid_uuid($id)) {
        send_json(400, ['error' => 'Nieprawidłowe żądanie podpowiedzi komendy.']);
    }
    if ($player !== '' && !valid_uuid($player)) {
        send_json(400, ['error' => 'Invalid player id.']);
    }

    $queued = update_store(static function (array &$store) use ($id, $command, $player): bool {
        if (count($store['commands']) >= MAX_COMMANDS) {
            return false;
        }
        $store['commands'][] = [
            'id' => $id,
            'kind' => 'complete',
            'command' => $command,
            'player' => $player === '' ? null : $player,
            'state' => 'pending',
        ];
        return true;
    });
    if (!$queued) {
        send_json(503, ['error' => 'Command queue is full. Try again shortly.']);
    }
    send_json(200, ['requestId' => $id]);
}

function handle_completion_result(): never
{
    $id = strtolower(trim((string)($_GET['id'] ?? '')));
    if (!valid_uuid($id)) {
        send_json(400, ['error' => 'Invalid completion request id.']);
    }
    $result = update_store(static function (array &$store) use ($id): ?array {
        $results = is_array($store['completion_results'] ?? null) ? $store['completion_results'] : [];
        if (!isset($results[$id]) || !is_array($results[$id])) {
            return null;
        }
        unset($store['completion_results'][$id]);
        return $results[$id];
    });
    if ($result === null) {
        send_json(200, ['pending' => true]);
    }
    send_json(200, [
        'pending' => false,
        'suggestions' => is_array($result['suggestions'] ?? null) ? array_slice($result['suggestions'], 0, 100) : [],
    ]);
}

function handle_plugin_request(array $settings): never
{
    if ($_SERVER['REQUEST_METHOD'] !== 'POST') {
        http_response_code(405);
        exit;
    }

    $expected = (string)($settings['bridge_secret'] ?? '');
    $headers = function_exists('getallheaders') ? getallheaders() : [];
    $supplied = (string)($_SERVER['HTTP_X_MINTCORE_RELAY_KEY'] ?? '');
    if ($supplied === '') {
        foreach ($headers as $name => $value) {
            if (strcasecmp((string)$name, 'X-MintCore-Relay-Key') === 0) {
                $supplied = (string)$value;
                break;
            }
        }
    }
    if (strlen($expected) < 64 || str_starts_with($expected, 'REPLACE_')) {
        error_log('MintCore relay: MINTCORE_BRIDGE_SECRET is missing or still a placeholder; configured length=' . strlen($expected) . '.');
        http_response_code(401);
        exit;
    }
    if (!hash_equals($expected, $supplied)) {
        error_log('MintCore relay: relay key mismatch; configured length=' . strlen($expected) . ', received length=' . strlen($supplied) . '.');
        http_response_code(401);
        exit;
    }

    $length = (int)($_SERVER['CONTENT_LENGTH'] ?? 0);
    if ($length > MAX_BODY_BYTES) {
        http_response_code(413);
        exit;
    }
    $raw = file_get_contents('php://input', false, null, 0, MAX_BODY_BYTES + 1);
    if ($raw === false || strlen($raw) > MAX_BODY_BYTES) {
        http_response_code(413);
        exit;
    }
    $payload = json_decode($raw, true);
    if (!is_array($payload) || !is_array($payload['state'] ?? null) || !is_array($payload['events'] ?? null)) {
        http_response_code(400);
        exit;
    }

    $pluginResponse = update_store(static function (array &$store) use ($payload): array {
        $incoming = $payload['state'];
        $store['state'] = [
            'online' => max(0, min(1000, (int)($incoming['online'] ?? 0))),
            'players' => is_array($incoming['players'] ?? null) ? array_slice($incoming['players'], 0, 1000) : [],
            'sectors' => is_array($incoming['sectors'] ?? null) ? array_slice($incoming['sectors'], 0, 1000) : [],
            'gui' => is_array($incoming['gui'] ?? null) ? $incoming['gui'] : null,
        ];
        $store['completion_results'] = is_array($store['completion_results'] ?? null) ? $store['completion_results'] : [];
        $completionAcks = [];
        foreach (array_slice(is_array($incoming['completionResults'] ?? null) ? $incoming['completionResults'] : [], 0, 100) as $result) {
            if (!is_array($result) || !valid_uuid((string)($result['id'] ?? ''))) {
                continue;
            }
            $id = strtolower((string)$result['id']);
            $store['completion_results'][$id] = [
                'suggestions' => is_array($result['suggestions'] ?? null) ? array_slice($result['suggestions'], 0, 100) : [],
            ];
            if (count($store['completion_results']) > 200) {
                $store['completion_results'] = array_slice($store['completion_results'], -200, null, true);
            }
            $completionAcks[] = $id;
        }

        $knownIds = [];
        foreach ($store['events'] as $event) {
            if (is_array($event) && isset($event['id'])) {
                $knownIds[(string)$event['id']] = true;
            }
        }
        foreach (array_slice($payload['events'], 0, 100) as $event) {
            if (!is_array($event) || !isset($event['id']) || isset($knownIds[(string)$event['id']])) {
                continue;
            }
            $store['events'][] = $event;
            $knownIds[(string)$event['id']] = true;
        }
        $store['events'] = array_slice($store['events'], -MAX_EVENTS);

        foreach ($store['commands'] as $index => $command) {
            if (($command['state'] ?? '') === 'pending') {
                $store['commands'] = array_values(array_filter(
                    $store['commands'],
                    static fn(array $entry): bool => ($entry['id'] ?? '') !== ($command['id'] ?? '')
                ));
                return ['command' => $command, 'completion_acks' => $completionAcks];
            }
        }
        return ['command' => null, 'completion_acks' => $completionAcks];
    });
    if (!is_array($pluginResponse) || !isset($pluginResponse['command'])) {
        $pluginResponse = ['command' => null, 'completion_acks' => []];
    }

    $watch = update_store(static fn(array &$store): ?string => isset($store['watch']) ? (string)$store['watch'] : null);
    $nextCommand = $pluginResponse['command'];
    $fields = [
        $watch ?? '-',
        $nextCommand['id'] ?? '-',
        $nextCommand['player'] ?? '-',
        isset($nextCommand['command']) ? base64_encode((string)$nextCommand['command']) : '-',
        (string)($nextCommand['kind'] ?? 'command'),
        implode(',', $pluginResponse['completion_acks']),
    ];
    header('Content-Type: text/plain; charset=utf-8');
    echo implode("\t", $fields);
    exit;
}

function update_store(callable $callback): mixed
{
    $configuredDirectory = getenv('MINTCORE_STORAGE_DIR');
    $directory = $configuredDirectory !== false && $configuredDirectory !== ''
        ? $configuredDirectory
        : (is_dir('/data') ? '/data' : __DIR__ . '/storage');
    if (!is_dir($directory) && !mkdir($directory, 0700, true) && !is_dir($directory)) {
        send_json(500, ['error' => 'Relay storage is not writable.']);
    }
    if (!is_file($directory . '/.htaccess')
        && file_put_contents($directory . '/.htaccess', "Require all denied\n", LOCK_EX) === false) {
        send_json(500, ['error' => 'Could not protect relay storage.']);
    }
    $path = $directory . '/state.json';
    $file = fopen($path, 'c+');
    if ($file === false || !flock($file, LOCK_EX)) {
        send_json(500, ['error' => 'Could not open relay storage.']);
    }

    try {
        rewind($file);
        $raw = stream_get_contents($file);
        $store = is_string($raw) && $raw !== '' ? json_decode($raw, true) : null;
        if (!is_array($store)) {
            $store = [
                'state' => ['online' => 0, 'players' => [], 'gui' => null],
                'events' => [],
                'commands' => [],
                'watch' => null,
            ];
        }
        $store += [
            'state' => ['online' => 0, 'players' => [], 'gui' => null],
            'events' => [],
            'commands' => [],
            'watch' => null,
        ];
        if (!is_array($store['events'])) {
            $store['events'] = [];
        }
        if (!is_array($store['commands'])) {
            $store['commands'] = [];
        }
        if (!is_array($store['completion_results'] ?? null)) {
            $store['completion_results'] = [];
        }
        $result = $callback($store);
        ftruncate($file, 0);
        rewind($file);
        $encoded = json_encode($store, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_INVALID_UTF8_SUBSTITUTE);
        if ($encoded === false || fwrite($file, $encoded) !== strlen($encoded) || !fflush($file)) {
            throw new RuntimeException('Could not write relay storage.');
        }
        return $result;
    } finally {
        flock($file, LOCK_UN);
        fclose($file);
    }
}

function valid_uuid(string $value): bool
{
    return preg_match('/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i', $value) === 1;
}
