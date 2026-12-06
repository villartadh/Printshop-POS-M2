param([Parameter(Mandatory=$true)][string]$AppRoot)
$ErrorActionPreference = 'Stop'
$app = (Resolve-Path (Join-Path $AppRoot 'Printshop POS.exe')).Path
$node = (Resolve-Path (Join-Path $AppRoot 'resources/pos/runtime/node.exe')).Path
$root = Join-Path $env:RUNNER_TEMP ('pos-pairing-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $root | Out-Null
$rsa = [System.Security.Cryptography.RSA]::Create(2048)
$p = $null
try {
    $request = [System.Security.Cryptography.X509Certificates.CertificateRequest]::new(
        'CN=127.0.0.1', $rsa, [System.Security.Cryptography.HashAlgorithmName]::SHA256,
        [System.Security.Cryptography.RSASignaturePadding]::Pkcs1)
    $san = [System.Security.Cryptography.X509Certificates.SubjectAlternativeNameBuilder]::new()
    $san.AddIpAddress([System.Net.IPAddress]::Loopback)
    $request.CertificateExtensions.Add($san.Build())
    $cert = $request.CreateSelfSigned([DateTimeOffset]::UtcNow.AddMinutes(-5), [DateTimeOffset]::UtcNow.AddHours(1))
    $env:POS_HTTPS_CERT = Join-Path $root 'test-cert.pem'
    $env:POS_HTTPS_KEY = Join-Path $root 'test-key.pem'
    $certBody = [Convert]::ToBase64String($cert.RawData, [Base64FormattingOptions]::InsertLineBreaks)
    [System.IO.File]::WriteAllText($env:POS_HTTPS_CERT, "-----BEGIN CERTIFICATE-----`n$certBody`n-----END CERTIFICATE-----`n")
    [System.IO.File]::WriteAllText($env:POS_HTTPS_KEY, $rsa.ExportPkcs8PrivateKeyPem())
    $env:LOCALAPPDATA = $root
    $env:POS_DESKTOP_PAIRING = '1'
    $env:POS_HTTPS_BIND = '127.0.0.1'
    $env:POS_HTTPS_ORIGIN = 'https://127.0.0.1:34431'
    $p = Start-Process -FilePath $app -PassThru
    @'
const assert = require('node:assert/strict');
const http = require('node:http');
const https = require('node:https');
const fs = require('node:fs');
const ca = fs.readFileSync(process.env.POS_HTTPS_CERT);
const origin = process.env.POS_HTTPS_ORIGIN;
function probe(url, {ca, headers} = {}) {
  return new Promise((resolve,reject) => {
    const mod = url.startsWith('https:') ? https : http;
    const req = mod.get(url, {ca, headers, timeout:1000}, res => { res.resume(); resolve(res.statusCode); });
    req.on('error',reject).on('timeout',() => req.destroy(new Error('Health timeout')));
  });
}
(async () => {
  let ready = false;
  for (let i = 0; i < 50 && !ready; i++) {
    try {
      ready = await probe(origin + '/api/health', {ca}) === 200 &&
        await probe('http://127.0.0.1:3000/api/health') === 200;
    } catch {}
    if (!ready) await new Promise(r => setTimeout(r,500));
  }
  assert.ok(ready, 'Packaged EXE did not serve local HTTP and certificate-verified HTTPS');
  assert.equal(await probe(origin + '/api/health', {ca, headers:{Origin:'https://wrong.invalid'}}),403);
  await assert.rejects(probe(origin + '/api/health'), e => e.code === 'DEPTH_ZERO_SELF_SIGNED_CERT' || e.code === 'SELF_SIGNED_CERT_IN_CHAIN');
  console.log('POS_PACKAGED_PAIRING_HTTPS_PASS: explicit opt-in, pinned synthetic trust, local HTTP, and wrong-origin denial');
})().catch(e=>{console.error(e);process.exitCode=1;});
'@ | & $node -
    if ($LASTEXITCODE -ne 0) { throw 'Packaged HTTPS pairing smoke test failed' }
}
finally {
    if ($p -and -not $p.HasExited) {
        if ($p.CloseMainWindow()) { $null = $p.WaitForExit(10000) }
        if (-not $p.HasExited) { & taskkill /PID $p.Id /T /F | Out-Null }
    }
    $rsa.Dispose()
    Remove-Item -LiteralPath $root -Recurse -Force -ErrorAction SilentlyContinue
}
