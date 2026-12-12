param([Parameter(Mandatory=$true)][string]$Bundle,
      [Parameter(Mandatory=$true)][string]$Proof)
$ErrorActionPreference = 'Stop'
$root = Join-Path (Join-Path $env:PUBLIC 'Documents') ('EmberRouteShellQA-' + [Guid]::NewGuid().ToString('N'))
$principal = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    & (Join-Path $PSScriptRoot 'Smoke.ps1') -App (Join-Path $Bundle 'EmberRoute.exe') -Proof $Proof
    exit
}
$name = 'EmberUI' + [Guid]::NewGuid().ToString('N').Substring(0,10)
$password = ConvertTo-SecureString ('Qa1!'+[Guid]::NewGuid().ToString('N')+[Guid]::NewGuid().ToString('N')) -AsPlainText -Force
$created = $false
try {
    New-Item -ItemType Directory -Path $root | Out-Null
    Copy-Item -Path (Join-Path $Bundle '*') -Destination $root -Recurse
    Copy-Item (Join-Path $PSScriptRoot 'Smoke.ps1') $root
    $user = New-LocalUser -Name $name -Password $password -Description 'Disposable EmberRoute Windows UI smoke account'
    $created = $true
    Add-LocalGroupMember -SID ([Security.Principal.SecurityIdentifier]::new("S-1-5-32-545")) -Member $user
    & icacls.exe $root /grant ('*' + $user.SID.Value + ':(OI)(CI)M') | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Could not scope proof directory to the disposable test account.' }
    $cred = [pscredential]::new("$env:COMPUTERNAME\$name",$password)
    $script = Join-Path $root 'Smoke.ps1'
    $app = Join-Path $root 'EmberRoute.exe'
    $result = Join-Path $root 'proof.txt'
    $child = Start-Process -FilePath "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" `
        -ArgumentList "-NoProfile -NonInteractive -File `"$script`" -App `"$app`" -Proof `"$result`"" `
        -Credential $cred -LoadUserProfile -PassThru -WorkingDirectory $root `
        -RedirectStandardError (Join-Path $root 'smoke.stderr.txt')
    if (!$child.WaitForExit(180000)) { throw 'Disposable standard-user smoke timed out.' }
    if ($child.ExitCode -ne 0 -or !(Test-Path $result)) {
        Get-Content -LiteralPath (Join-Path $root 'smoke.stderr.txt')
        throw 'Disposable Windows native-shell smoke failed.'
    }
    Copy-Item -LiteralPath $result -Destination $Proof
}
finally {
    if ($created) { Remove-LocalUser -Name $name }
    Remove-Item -LiteralPath $root -Recurse -Force -ErrorAction SilentlyContinue
}
