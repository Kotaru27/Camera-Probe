# Run locally on Windows. Never paste this script's clipboard contents into chat.
$ErrorActionPreference = 'Stop'
$dir = Join-Path $env:LOCALAPPDATA 'Camera-Probe'
[void][IO.Directory]::CreateDirectory($dir)
$path = Join-Path $dir 'pro-camera.pfx'
$pass = Read-Host 'Enter a strong backup password (16+ letters/digits, save it in your password manager)' -AsSecureString
$plain = [Net.NetworkCredential]::new('', $pass).Password
if ($plain -cnotmatch '^[a-zA-Z0-9]{16,128}$') { throw 'Use 16-128 letters and digits.' }
if (!(Test-Path -LiteralPath $path)) {
    $rsa = [Security.Cryptography.RSA]::Create()
    $rsa.KeySize = 3072
    $req = [Security.Cryptography.X509Certificates.CertificateRequest]::new(
        'CN=Pro Camera', $rsa, [Security.Cryptography.HashAlgorithmName]::SHA256,
        [Security.Cryptography.RSASignaturePadding]::Pkcs1)
    $now = [DateTimeOffset]::UtcNow
    $cert = $req.CreateSelfSigned($now.AddDays(-1), $now.AddYears(35))
    $data = $cert.Export([Security.Cryptography.X509Certificates.X509ContentType]::Pfx, $plain)
    $stream = [IO.File]::Open($path, [IO.FileMode]::CreateNew)
    try { $stream.Write($data, 0, $data.Length) } finally { $stream.Dispose(); $cert.Dispose(); $rsa.Dispose() }
}
$bytes = [IO.File]::ReadAllBytes($path)
$cert = [Security.Cryptography.X509Certificates.X509Certificate2]::new($bytes, $plain, [Security.Cryptography.X509Certificates.X509KeyStorageFlags]::EphemeralKeySet)
if (!$cert.HasPrivateKey) { throw 'Missing private key' }
$sha = [Security.Cryptography.SHA256]::Create()
$id = [BitConverter]::ToString($sha.ComputeHash($cert.RawData)).Replace('-', '').ToLowerInvariant()
$sha.Dispose()
$cert.Dispose()
Write-Host "Back up $path securely. Certificate SHA-256 $id"
Write-Host 'Add a repository Actions secret named PRO_CAMERA_SIGNING_BUNDLE. Disable clipboard history and sync before copying.'
Start-Process 'https://github.com/Kotaru27/Camera-Probe/settings/secrets/actions/new'
[void](Read-Host 'When the secret value box is ready, press Enter here to copy the secret')
try {
    Set-Clipboard -Value ($id + '.' + $plain + '.' + [Convert]::ToBase64String($bytes))
    [void](Read-Host 'Paste ONLY into the GitHub secret value, save, then press Enter to clear clipboard')
} finally {
    Set-Clipboard -Value ' '
    Remove-Variable plain, pass, bytes
}
