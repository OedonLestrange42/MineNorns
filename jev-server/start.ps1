param(
    [string]$Root = "$PSScriptRoot\.runtime",
    [ValidateSet("Auto","MiniCPM","Qwen","Qwen8")][string]$Model = "Auto",
    [string]$LlamaHost = "127.0.0.1",
    [ValidateRange(1, 65535)][int]$LlamaPort = 8766,
    [string]$JevHost = "127.0.0.1",
    [ValidateRange(1, 65535)][int]$JevPort = 8765,
    [switch]$Probe,
    [string]$PythonExe
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "models.ps1")

function Wait-MineNornsService($Process, $Url, $ErrorLog) {
    $deadline = (Get-Date).AddSeconds(120)
    while ((Get-Date) -lt $deadline) {
        if ($Process.HasExited) {
            throw "Service at $Url exited with code $($Process.ExitCode). See $ErrorLog"
        }
        try {
            $health = Invoke-RestMethod -Uri "$Url/health" -TimeoutSec 2
            if ($health.status -eq "ok" -or $health.ok -eq $true) { return }
        } catch {
            # The HTTP listener may still be starting or loading the model.
        }
        Start-Sleep -Milliseconds 300
    }
    throw "Timed out waiting for $Url/health. See $ErrorLog"
}

function Test-MineNornsDraft($Url) {
    # A healthy target can still serve text if draft initialization failed.
    $body = @{
        model = "minicpm-v-4.7-1b"
        messages = @(@{ role = "user"; content = "Count from one to ten in English." })
        max_tokens = 24
        temperature = 0
    } | ConvertTo-Json -Depth 4
    $result = Invoke-RestMethod -Uri "$Url/v1/chat/completions" -Method Post `
        -ContentType "application/json" -Body $body -TimeoutSec 30
    if (!$result.timings.draft_n) { throw "No draft tokens reported. Verify DSpark support with setup.ps1 -Force." }
    Write-Host "DSpark proposed $($result.timings.draft_n) tokens, target accepted $($result.timings.draft_n_accepted)."
}

$listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
if ($LlamaPort -eq $JevPort -or $LlamaPort -in $listeners.Port -or $JevPort -in $listeners.Port) {
    throw "Choose distinct free ports with -LlamaPort and -JevPort. Requested $LlamaPort and $JevPort."
}
$modeFile = Join-Path $Root "minicpm-backend.txt"
if (!(Test-Path -LiteralPath $modeFile)) { throw "Run setup.ps1 first to install the local model." }
$cpu = (Get-Content -LiteralPath $modeFile -Raw).Trim() -eq "cpu"
$llamaExe = if ($cpu) { Join-Path $Root "llama-cpu\llama-server.exe" } else { Join-Path $Root "llama\llama-server.exe" }
$layers = if ($cpu) { 0 } else { 99 }
if (!(Test-Path -LiteralPath $llamaExe) -or !(& $llamaExe --help | Select-String 'draft-dspark')) {
    throw "A DSpark-capable llama-server is required. Run setup.ps1 -Force."
}
$modelsDir = Join-Path $Root "models"
$selection = Join-Path $Root "minenorns-model.txt"
if ($Model -eq "Auto") {
    $Model = if (Test-Path -LiteralPath $selection) { (Get-Content -LiteralPath $selection -Raw).Trim() } else { "MiniCPM" }
}
$large = $Model -ne "MiniCPM"
$weights = @(Get-MineNornsWeights $Model)
foreach ($weight in $weights) {
    if (!(Test-MineNornsFile (Join-Path $modelsDir $weight.Name) $weight.SHA256)) {
        throw "Missing or mismatched $($weight.Name). Run setup.ps1 -Model $Model to repair."
    }
}

$llamaUrl = "http://$($LlamaHost):$LlamaPort"
$jevUrl = "http://$($JevHost):$JevPort"
$llamaErr = Join-Path $Root "llama-$LlamaPort.err.log"
$jevErr = Join-Path $Root "jev-$JevPort.err.log"
$pythonServer = Join-Path $PSScriptRoot "jev_server.py"
if (!$PythonExe) {
    $embedded = Join-Path $Root "python-3.13.12\python.exe"
    $PythonExe = if (Test-Path -LiteralPath $embedded -PathType Leaf) { $embedded } else { "python" }
}
$alias = if ($Model -eq 'Qwen8') { 'qwen3.5-4b-q8_0' } elseif ($large) { "qwen3.5-4b" } else { "minicpm-v-4.7-1b" }
$primary = $weights[0]
$llamaArgs = @(
    "-m", ('"{0}"' -f (Join-Path $modelsDir $primary.Name)),
    "-ngl", $layers, "-fa", "on", "-c", "16384", "--parallel", "4",
    "-b", "512", "-ub", "256", "--cache-ram", "128",
    "-a", $alias, "--no-mmproj", "--jinja", "--reasoning", "off",
    "--no-chat-input-special", "--host", $LlamaHost, "--port", $LlamaPort
)
if (!$large) {
    $llamaArgs += @("-md", ('"{0}"' -f (Join-Path $modelsDir $Draft.Name)), "-ngld", $layers,
        "--spec-type", "draft-dspark", "--spec-draft-n-max", "15")
}
$jevArgs = @(
    "-B", "-X", "utf8", "-u", ('"{0}"' -f $pythonServer), "--backend", "llamacpp", "--llama-url", $llamaUrl,
    "--host", $JevHost, "--port", $JevPort, "--llama-model", $alias
)

$llamaProc = $null
$jevProc = $null
try {
    Write-Host "Starting $alias at $llamaUrl"
    $llamaProc = Start-Process -FilePath $llamaExe -ArgumentList $llamaArgs -PassThru -WindowStyle Hidden `
        -RedirectStandardError $llamaErr -RedirectStandardOutput (Join-Path $Root "llama-$LlamaPort.log")
    Wait-MineNornsService $llamaProc $llamaUrl $llamaErr
    if (!$large) { Test-MineNornsDraft $llamaUrl }

    $jevProc = Start-Process -FilePath $PythonExe -ArgumentList $jevArgs -PassThru -WindowStyle Hidden `
        -RedirectStandardError $jevErr -RedirectStandardOutput (Join-Path $Root "jev-$JevPort.log")
    Wait-MineNornsService $jevProc $jevUrl $jevErr
    if ($Probe) {
        & $PythonExe -B -X utf8 $pythonServer --probe $jevUrl
        if ($LASTEXITCODE -ne 0) { throw "MineNorns probe failed. See $jevErr and $llamaErr" }
    } else {
        Write-Host "MineNorns is ready at $jevUrl. Press Ctrl+C to stop both services."
        while (!$jevProc.HasExited -and !$llamaProc.HasExited) { Start-Sleep -Milliseconds 500 }
        throw "A service stopped unexpectedly. See $jevErr and $llamaErr"
    }
} finally {
    foreach ($process in $jevProc, $llamaProc) {
        if ($process -and !$process.HasExited) { $process.Kill() }
    }
}
