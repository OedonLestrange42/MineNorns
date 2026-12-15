param(
    [string]$Root = "$PSScriptRoot\.runtime",
    [string]$LlamaHost = "127.0.0.1",
    [int]$LlamaPort = 8766,
    [string]$JevHost = "127.0.0.1",
    [int]$JevPort = 8765
)

$ErrorActionPreference = "Stop"

$llamaExe = Get-ChildItem -Path (Join-Path $Root "llama") -Recurse -Filter "llama-server.exe" | Select-Object -First 1
if (-not $llamaExe) { throw "llama-server.exe not found under $Root\llama. Run setup.ps1 first." }

$gguf = Join-Path $Root "models\Jev-Style-Qwen3.5-2B-Decision-Q8_0.gguf"
if (-not (Test-Path $gguf)) { throw "Model file not found at $gguf. Run setup.ps1 first." }

$llamaUrl = "http://${LlamaHost}:${LlamaPort}"
$llamaProc = Start-Process -FilePath $llamaExe.FullName `
    -ArgumentList "-m", $gguf, "-ngl", "99", "-c", "8192", "--parallel", "4", "--host", $LlamaHost, "--port", "$LlamaPort" `
    -PassThru -NoNewWindow

try {
    $deadline = (Get-Date).AddSeconds(120)
    $ready = $false
    while ((Get-Date) -lt $deadline) {
        if ($llamaProc.HasExited) { throw "llama-server exited early with code $($llamaProc.ExitCode)" }
        try {
            $resp = Invoke-RestMethod -Uri "$llamaUrl/health" -TimeoutSec 2
            if ($resp.status -eq "ok" -or $resp.ok -eq $true) { $ready = $true; break }
        } catch {
            Start-Sleep -Milliseconds 500
        }
    }
    if (-not $ready) { throw "Timed out waiting for llama-server at $llamaUrl/health" }

    Write-Host "llama-server is ready at $llamaUrl"
    & python (Join-Path $PSScriptRoot "jev_server.py") --backend llamacpp --host $JevHost --port $JevPort --llama-url $llamaUrl
} finally {
    if ($llamaProc -and -not $llamaProc.HasExited) {
        Stop-Process -Id $llamaProc.Id -Force -ErrorAction SilentlyContinue
    }
}
