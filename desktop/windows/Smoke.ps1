param([Parameter(Mandatory=$true)][string]$App,
      [Parameter(Mandatory=$true)][string]$Proof)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName UIAutomationClient,UIAutomationTypes
$principal = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
if ($principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Interactive smoke must run as an unprivileged user.'
}
$root = [System.Windows.Automation.AutomationElement]::RootElement
function Until([scriptblock]$Predicate,[string]$Failure) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    while ($timer.Elapsed.TotalSeconds -lt 45) {
        try {
            $value = & $Predicate
            if ($null -ne $value -and $value -ne $false) { return $value }
        } catch [System.Windows.Automation.ElementNotAvailableException] { }
        Start-Sleep -Milliseconds 250
    }
    if ($script:window) {
        try {
            $items = $script:window.FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition)
            foreach ($item in $items) {
                if ($item.Current.Name -match '^EmberRoute startup failed \([A-Za-z0-9_-]+\)') {
                    $Failure += " " + $Matches[0]
                    break
                }
            }
        } catch [System.Windows.Automation.ElementNotAvailableException] { }
    }
    throw $Failure
}
function FindNamed($Element,[string]$Name) {
    $test = New-Object System.Windows.Automation.PropertyCondition (
        [System.Windows.Automation.AutomationElement]::NameProperty, $Name)
    $Element.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $test)
}
function PressNamed($Element,[string]$Name) {
    $button = Until { FindNamed $Element $Name } "Expected control missing: $Name"
    $pattern = $button.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern)
    $pattern.Invoke()
}
$appProcess = Start-Process -FilePath $App -PassThru
try {
    $window = Until {
        $appProcess.Refresh()
        if ($appProcess.HasExited) { throw 'Native app exited during startup.' }
        if ($appProcess.MainWindowHandle -ne [IntPtr]::Zero) {
            [System.Windows.Automation.AutomationElement]::FromHandle($appProcess.MainWindowHandle)
        }
    } 'Native EmberRoute window did not appear.'
    if ($window.Current.Name -ne 'EmberRoute') { throw 'Unexpected native program window' }
    $null = Until { FindNamed $window 'Windows tunneling is unavailable in this interface preview.' } 'Local EmberRoute status did not render.'
    PressNamed $window 'Configs'
    $null = Until { FindNamed $window 'Import collection' } 'Native Configs tab did not render.'
    PressNamed $window 'Add a profile'
    $null = Until { FindNamed $window 'Import config' } 'Native import dialog did not render.'
    PressNamed $window 'Cancel'
    PressNamed $window 'Settings'
    $null = Until { FindNamed $window 'Session privacy' } 'Native Settings tab did not render.'
    $backend = @(Get-CimInstance Win32_Process -Filter "ParentProcessId = $($appProcess.Id)" |
        Where-Object Name -eq 'emberroute-backend.exe')
    if ($backend.Count -ne 1) { throw 'Expected one private backend child process.' }
    $backendId = $backend[0].ProcessId
    $null = $appProcess.CloseMainWindow()
    if (!$appProcess.WaitForExit(14000)) { throw 'Native window did not close.' }
    $null = Until { !(Get-Process -Id $backendId -ErrorAction SilentlyContinue) } 'The backend did not stop when the UI closed.'
    Set-Content -LiteralPath $Proof 'PASS: non-elevated native WebView2 window; Home, Configs, import, Settings, backend lease shutdown.'
}
finally {
    if (!$appProcess.HasExited) { $null = $appProcess.CloseMainWindow() }
}
