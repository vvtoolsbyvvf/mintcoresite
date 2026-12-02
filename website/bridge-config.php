<?php
$bridgeSecret = getenv('MINTCORE_BRIDGE_SECRET');
$dashboardPassword = getenv('MINTCORE_DASHBOARD_PASSWORD');
$secondFactorPassword = getenv('MINTCORE_SECOND_FACTOR_PASSWORD');
$discordClientId = getenv('MINTCORE_DISCORD_CLIENT_ID');
$discordClientSecret = getenv('MINTCORE_DISCORD_CLIENT_SECRET');
$discordRedirectUri = getenv('MINTCORE_DISCORD_REDIRECT_URI');

return [
    'bridge_secret' => $bridgeSecret !== false && $bridgeSecret !== ''
        ? $bridgeSecret
        : 'REPLACE_WITH_A_RANDOM_SECRET_OF_AT_LEAST_64_CHARACTERS',
    'dashboard_password' => $dashboardPassword !== false && $dashboardPassword !== ''
        ? $dashboardPassword
        : 'CHANGE_THIS_TO_A_LONG_UNIQUE_PASSWORD',
    'second_factor_password' => $secondFactorPassword !== false && $secondFactorPassword !== ''
        ? $secondFactorPassword
        : '',
    'discord_client_id' => $discordClientId !== false && $discordClientId !== ''
        ? $discordClientId
        : 'REPLACE_WITH_DISCORD_CLIENT_ID',
    'discord_client_secret' => $discordClientSecret !== false && $discordClientSecret !== ''
        ? $discordClientSecret
        : 'REPLACE_WITH_DISCORD_CLIENT_SECRET',
    'discord_redirect_uri' => $discordRedirectUri !== false && $discordRedirectUri !== ''
        ? $discordRedirectUri
        : 'https://mintcoresite-production.up.railway.app/bridge.php?action=discord-callback',
    'discord_guild_id' => '1510345407539187762',
    'discord_role_id' => '1577359317546565774',
];
