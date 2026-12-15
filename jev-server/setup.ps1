param(
    [string]$Root = "$PSScriptRoot\.runtime",
    [switch]$Cpu,
    [switch]$Force
)

$ErrorActionPreference = "Stop"

$llamaDir = Join-Path $Root "llama"
$modelsDir = Join-Path $Root "models"
$downloadsDir = Join-Path $Root "downloads"
New-Item -ItemType Directory -Force -Path $llamaDir, $modelsDir, $downloadsDir | Out-Null

$existingLlama = Get-ChildItem -Path $llamaDir -Recurse -Filter "llama-server.exe" -ErrorAction SilentlyContinue | Select-Object -First 1
if ($existingLlama -and -not $Force) {
    Write-Host "llama.cpp already installed"
} else {
    Write-Host "Querying latest llama.cpp release..."
    $headers = @{ "User-Agent" = "MineNorns-Jev-Setup" }
    $releases = Invoke-RestMethod -Uri "https://api.github.com/repos/ggml-org/llama.cpp/releases?per_page=10" -Headers $headers
    $release = $releases | Where-Object { $_.assets | Where-Object { $_.name -match 'bin-win-.*-x64\.zip$' } } | Select-Object -First 1
    if (-not $release) { throw "Could not find a llama.cpp release with Windows x64 binaries" }
    Write-Host "Using llama.cpp release $($release.tag_name)"
    $assets = $release.assets

    function Download-Asset($asset) {
        $dest = Join-Path $downloadsDir $asset.name
        if ((Test-Path $dest) -and ((Get-Item $dest).Length -eq $asset.size)) {
            Write-Host "Using cached $($asset.name)"
            return $dest
        }
        Write-Host "Downloading $($asset.name)..."
        & curl.exe -L -C - -o $dest $asset.browser_download_url
        if ($LASTEXITCODE -ne 0) { throw "Failed to download $($asset.name)" }
        return $dest
    }

    $selected = @()
    if ($Cpu) {
        $cpuAsset = $assets | Where-Object { $_.name -match 'bin-win-cpu-x64\.zip$' } | Select-Object -First 1
        if (-not $cpuAsset) { throw "Could not find bin-win-cpu-x64.zip in latest llama.cpp release" }
        $selected += $cpuAsset
    } else {
        $cudaBin = $assets | Where-Object { $_.name -match 'bin-win-cuda-12\.4-x64\.zip$' -and $_.name -notmatch 'cudart' } | Select-Object -First 1
        $cudaRt = $assets | Where-Object { $_.name -match 'cudart-llama-bin-win-cuda-12\.4-x64\.zip$' } | Select-Object -First 1
        if (-not $cudaBin) {
            $cudaBin = $assets |
                Where-Object { $_.name -match 'bin-win-cuda-1\d+(\.\d+)?-x64\.zip$' -and $_.name -notmatch 'cudart' } |
                Sort-Object name -Descending |
                Select-Object -First 1
            if ($cudaBin -and $cudaBin.name -match 'bin-win-cuda-([0-9.]+)-x64\.zip$') {
                $ver = [regex]::Escape($Matches[1])
                $cudaRt = $assets | Where-Object { $_.name -match "cudart-llama-bin-win-cuda-$ver-x64\.zip$" } | Select-Object -First 1
            }
        }
        if (-not $cudaBin) { throw "Could not find a Windows CUDA x64 release asset in latest llama.cpp release" }
        $selected += $cudaBin
        if ($cudaRt) { $selected += $cudaRt }
    }

    foreach ($asset in $selected) {
        $zipPath = Download-Asset $asset
        $extractTmp = Join-Path $downloadsDir ("extract_" + [IO.Path]::GetFileNameWithoutExtension($asset.name))
        if (Test-Path $extractTmp) { Remove-Item -Recurse -Force $extractTmp }
        Expand-Archive -Path $zipPath -DestinationPath $extractTmp -Force
        Get-ChildItem -Path $extractTmp -Recurse -File | ForEach-Object {
            Copy-Item -Path $_.FullName -Destination (Join-Path $llamaDir $_.Name) -Force
        }
        Remove-Item -Recurse -Force $extractTmp
    }
}

$ggufPath = Join-Path $modelsDir "Jev-Style-Qwen3.5-2B-Decision-Q8_0.gguf"
$ggufUrl = "https://huggingface.co/chaoliangUNSW/Jev-Style-Qwen3.5-2B-Decision-GGUF/resolve/main/Jev-Style-Qwen3.5-2B-Decision-Q8_0.gguf"
Write-Host "Downloading Jev-Style-Qwen3.5-2B-Decision-Q8_0.gguf..."
$ggufOk = $false
for ($attempt = 1; $attempt -le 20; $attempt++) {
    Write-Host "GGUF download attempt $attempt/20..."
    & curl.exe -L -C - --connect-timeout 15 --speed-limit 1024 --speed-time 20 --retry 3 --retry-delay 5 -o $ggufPath $ggufUrl
    if ($LASTEXITCODE -eq 0) {
        $ggufOk = $true
        break
    }
    Start-Sleep -Seconds 3
}
if (-not $ggufOk) { throw "Failed to download GGUF model after 20 attempts" }

$llamaExe = Join-Path $llamaDir "llama-server.exe"
if (-not (Test-Path $llamaExe)) {
    $found = Get-ChildItem -Path $llamaDir -Recurse -Filter "llama-server.exe" | Select-Object -First 1
    if (-not $found) { throw "llama-server.exe not found in $llamaDir" }
    $llamaExe = $found.FullName
}
Write-Host "Installed llama-server:"
& $llamaExe --version
