# Opt-in CI only. These fixed Windows-provided executables are signature data;
# no candidate is executed, copied out, installed or added to a trust store.
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$programFiles = [Environment]::GetFolderPath([Environment+SpecialFolder]::ProgramFiles)
$system = [Environment]::SystemDirectory
$candidates = @(
  (Join-Path $programFiles 'PowerShell\7\pwsh.exe'),
  (Join-Path $system 'WindowsPowerShell\v1.0\powershell.exe'),
  (Join-Path $system 'notepad.exe'),
  (Join-Path $system 'cmd.exe'),
  (Join-Path $system 'msiexec.exe')
)
$go = (Get-Command go -CommandType Application | Select-Object -First 1).Source
$verified = 0
try {
  foreach ($path in $candidates) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { continue }
    $item = Get-Item -LiteralPath $path
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
    $s = Get-AuthenticodeSignature -LiteralPath $path
    if ($s.Status -ne 'Valid' -or $s.SignatureType -ne 'Authenticode' -or -not $s.SignerCertificate) {
      Write-Host "Skipped $($item.Name): not a verified embedded OS signature ($($s.Status), $($s.SignatureType))."
      continue
    }
    if ($item.Name -ne 'pwsh.exe' -and -not $s.IsOSBinary) { continue }
    if ($s.SignerCertificate.GetNameInfo([Security.Cryptography.X509Certificates.X509NameType]::SimpleName,$true) -notlike 'Microsoft*') { continue }
    if ($s.SignerCertificate.GetNameInfo([Security.Cryptography.X509Certificates.X509NameType]::SimpleName,$false) -notin @('Microsoft Windows','Microsoft Corporation','Microsoft Windows Publisher')) { continue }
    $verified++
    $env:EMBER_QA_MICROSOFT_FIXTURE = $path
    $bytes = [Security.Cryptography.SHA256]::HashData($s.SignerCertificate.RawData)
    $env:EMBER_QA_MICROSOFT_CERT_DER_SHA256 = [Convert]::ToHexString($bytes).ToLowerInvariant()
    # WinVerifyTrust may reject this fixture (e.g. absent cached chain
    # revocation or a secondary signature), even if the cmdlet accepted it.
    & $go test -mod=readonly -count=1 -v -tags ember_authenticode_native_fixture -run '^TestNativeMicrosoftFixtureVerifiedLeaf$' ./brokerproto
    if ($LASTEXITCODE -eq 0) { Write-Host "Exact copied DER matched Windows for $($item.Name)."; exit 0 }
  }
  if ($verified -eq 0) { throw 'No qualifying Microsoft-signed embedded fixture found; catalog-only files are intentionally unsupported.' }
  throw 'No qualifying fixture passed the strict primary-only Authenticode and DER comparison. There is no positive verification.'
} finally {
  Remove-Item Env:EMBER_QA_MICROSOFT_FIXTURE, Env:EMBER_QA_MICROSOFT_CERT_DER_SHA256 -ErrorAction SilentlyContinue
}
