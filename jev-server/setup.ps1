param(
    [string]$Root = "$PSScriptRoot\.runtime",
    [ValidateSet("MiniCPM","Qwen","Qwen8")][string]$Model = "MiniCPM",
    [switch]$Cpu,
    [switch]$Force
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "models.ps1")

function Receive-MineNornsFile($Url, $Path, $SHA256) {
    if (Test-MineNornsFile $Path $SHA256) {
        Write-Host "Verified $Path"
        return
    }
    Write-Host "Downloading $Path"
    $partial = "$Path.part"
    if (!(Test-MineNornsFile $partial $SHA256)) {
        for ($attempt = 1; $attempt -le 5; $attempt++) {
            & curl.exe -fL -C - --connect-timeout 15 --speed-time 30 --speed-limit 1024 -o $partial $Url
            if ($LASTEXITCODE -eq 0) { break }
            Start-Sleep -Seconds 3
        }
        if ($LASTEXITCODE -ne 0) { throw "Failed to download $Url. Run setup.ps1 again to resume." }
        if (!(Test-MineNornsFile $partial $SHA256)) {
            Remove-Item -LiteralPath $partial
            throw "SHA-256 mismatch downloading $Url. Run setup.ps1 again to retry."
        }
    }
    Move-Item -LiteralPath $partial -Destination $Path -Force
}

# Keep the CPU and CUDA installations separate so that switching builds leaves no stale DLLs.
$mode = if ($Cpu) { "cpu" } else { "cuda" }
$llamaDir = if ($Cpu) { Join-Path $Root "llama-cpu" } else { Join-Path $Root "llama" }
$modelsDir = Join-Path $Root "models"
$downloadsDir = Join-Path $Root "downloads"
New-Item -ItemType Directory -Force -Path $llamaDir, $modelsDir, $downloadsDir | Out-Null

$llamaExe = Join-Path $llamaDir "llama-server.exe"
$release = "https://github.com/ggml-org/llama.cpp/releases/download/b13331"
$packages = if ($Cpu) {
    @{
        "llama-b13331-bin-win-cpu-x64.zip" = "0bd6766ed70482cdc66a5cf51353df63129fdf85d85e963289ad05fcf413ff2f"
    }
} else {
    @{
        "llama-b13331-bin-win-cuda-12.4-x64.zip" = "30d0ca4291b16c4123c9c08b9dfcfc79e40e2493a6d40c4c908ae90b4067ed26"
        "cudart-llama-bin-win-cuda-12.4-x64.zip" = "8c79a9b226de4b3cacfd1f83d24f962d0773be79f1e7b75c6af4ded7e32ae1d6"
    }
}
if ($Force -or !(Test-Path -LiteralPath $llamaExe) -or !(& $llamaExe --help | Select-String 'draft-dspark')) {
    foreach ($name in $packages.Keys) {
        $zip = Join-Path $downloadsDir $name
        Receive-MineNornsFile "$release/$name" $zip $packages[$name]
        Expand-Archive -LiteralPath $zip -DestinationPath $llamaDir -Force
    }
}
if (!(& $llamaExe --help | Select-String 'draft-dspark')) {
    throw "This llama-server lacks DSpark support. Run setup.ps1 -Force to reinstall."
}

$weights = @(Get-MineNornsWeights $Model)
foreach ($weight in $weights) {
    $url = "https://huggingface.co/$($weight.Repository)/resolve/$($weight.Revision)/$($weight.Name)"
    Receive-MineNornsFile $url (Join-Path $modelsDir $weight.Name) $weight.SHA256
}
Set-Content -LiteralPath (Join-Path $Root "minicpm-backend.txt") -Value $mode -Encoding ascii
Set-Content -LiteralPath (Join-Path $Root "minenorns-model.txt") -Value $Model -Encoding ascii
Write-Host "$Model ready ($mode). Run smoke.ps1 to test."
