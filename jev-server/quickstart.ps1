param(
    [string]$Root = "$PSScriptRoot\.runtime",
    [ValidateSet("Auto","MiniCPM","Qwen","Qwen8")][string]$Model = "Auto",
    [switch]$Cpu
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "models.ps1")
$Root = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Root)
$pythonVersion = "3.13.12"
$pythonFolder = Join-Path $Root "python-$pythonVersion"
$embedded = Join-Path $pythonFolder "python.exe"
$pythonHash = "76f238f606250c87c6beac75dccd35ee99070a13490555936abb6cb64ecce3d0"

function Find-MineNornsPython {
    $candidates = @($embedded)
    foreach ($name in "python.exe","python3.exe") {
        $candidates += @(Get-Command -Name $name -CommandType Application -All -ErrorAction SilentlyContinue |
            Where-Object { $_.Source -notlike "*\Microsoft\WindowsApps\*" } |
            Select-Object -ExpandProperty Source)
    }
    foreach ($candidate in $candidates) {
        if (!(Test-Path -LiteralPath $candidate -PathType Leaf)) { continue }
        try {
            $ok = & $candidate -B -I -c "import sys; print(int(sys.version_info >= (3,10)))"
            if ($LASTEXITCODE -eq 0 -and $ok -eq "1") { return $candidate }
        } catch { continue }
    }
}

function Install-MineNornsPython {
    $file = "python-$pythonVersion-embed-amd64.zip"
    $cache = Join-Path $Root "downloads"
    New-Item -ItemType Directory -Path $cache -Force | Out-Null
    $zip = Join-Path $cache $file
    if (!(Test-MineNornsFile $zip $pythonHash)) {
        Write-Host "正在从 python.org 获取 Windows x64 嵌入版 Python…"
        & curl.exe -fL --retry 2 --connect-timeout 15 -o "$zip.part" "https://www.python.org/ftp/python/$pythonVersion/$file"
        if ($LASTEXITCODE -ne 0 -or !(Test-MineNornsFile "$zip.part" $pythonHash)) {
            throw "Python 下载或 SHA-256 校验失败。请检查网络后重试。"
        }
        Move-Item -LiteralPath "$zip.part" -Destination $zip -Force
    }
    Expand-Archive -LiteralPath $zip -DestinationPath $pythonFolder -Force
    # Embeddable Python ignores PYTHONPATH and the script's own directory.
    # A relative search path lets the extracted release move with its runtime.
    $modules = if ((Split-Path -Parent $Root) -eq $PSScriptRoot) { "..\.." } else { $PSScriptRoot }
    [IO.File]::WriteAllLines((Join-Path $pythonFolder "python313._pth"),
        [string[]]@("python313.zip",".",$modules), [Text.UTF8Encoding]::new($false))
}

function Test-MineNornsCuda {
    $smi = Get-Command -Name "nvidia-smi.exe" -CommandType Application -ErrorAction SilentlyContinue
    if (!$smi) { return $false }
    try {
        $info = & $smi.Source | Out-String
        if ($LASTEXITCODE -eq 0 -and $info -match 'CUDA(?: UMD)? Version:\s*(\d+)\.(\d+)') {
            return [int]$Matches[1] -gt 12 -or ([int]$Matches[1] -eq 12 -and [int]$Matches[2] -ge 4)
        }
    } catch { return $false }
    return $false
}

function Read-MineNornsSetting($Name) {
    $path = Join-Path $Root $Name
    if (Test-Path -LiteralPath $path -PathType Leaf) { return ([string](Get-Content -LiteralPath $path -Raw)).Trim() }
    return ""
}

function Test-MineNornsWeightsPresent($Choice) {
    foreach ($weight in Get-MineNornsWeights $Choice) {
        if (!(Test-Path -LiteralPath (Join-Path $Root "models\$($weight.Name)") -PathType Leaf)) { return $false }
    }
    return $true
}

try {
    Write-Host "MineNorns  |  启动本地 AI" -ForegroundColor Cyan
    if (![Environment]::Is64BitOperatingSystem) { throw "此版本需要 64 位 Windows。" }
    foreach ($script in "jev_server.py","work_log.py","setup.ps1","start.ps1") {
        if (!(Test-Path -LiteralPath (Join-Path $PSScriptRoot $script) -PathType Leaf)) {
            throw "缺少 $script。请完整解压安装包后再运行。"
        }
    }
    $ports = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
    if (8765 -in $ports -or 8766 -in $ports) {
        throw "端口 8765 或 8766 已在使用。若已有 AI 正在运行，可直接进游戏。"
    }
    $python = Find-MineNornsPython
    $savedModel = Read-MineNornsSetting "minenorns-model.txt"
    $savedMode = Read-MineNornsSetting "minicpm-backend.txt"
    $sizes = @{ Qwen8 = "4.48 GB"; Qwen = "2.74 GB"; MiniCPM = "910 MB" }
    if ($Model -eq "Auto") {
        if ($sizes.ContainsKey($savedModel)) { $Model = $savedModel }
        else {
            $Model = "Qwen8"
            foreach ($installed in "Qwen8","Qwen","MiniCPM") {
                if (Test-MineNornsWeightsPresent $installed) { $Model = $installed; break }
            }
        }
    }
    $mode = if ($Cpu) { "cpu" } elseif ($savedMode -in "cuda","cpu") { $savedMode }
        elseif (Test-MineNornsCuda) { "cuda" } else { "cpu" }
    Write-Host "模型与权重大小：1  Qwen8 (4.48 GB)    2  Qwen (2.74 GB)    3  MiniCPM (910 MB)"
    $choice = Read-Host "回车使用 $Model，或输入编号切换。输入 Q 退出"
    switch ($choice.Trim()) {
        "1" { $Model = "Qwen8" }
        "2" { $Model = "Qwen" }
        "3" { $Model = "MiniCPM" }
        "Q" { return }
        "" {}
        default { throw "无效选项，未安装任何文件。" }
    }
    if (!$Cpu) {
        $choice = Read-Host "回车使用 $($mode.ToUpperInvariant())，C 仅用 CPU，N 用 NVIDIA CUDA 12.4，Q 退出"
        switch ($choice.Trim()) {
            "C" { $mode = "cpu" }
            "N" { $mode = "cuda" }
            "Q" { return }
            "" {}
            default { throw "无效选项，未安装任何文件。" }
        }
    }
    $cpuOnly = $mode -eq "cpu"
    $exe = if ($cpuOnly) { "llama-cpu\llama-server.exe" } else { "llama\llama-server.exe" }
    $hasBackend = Test-Path -LiteralPath (Join-Path $Root $exe) -PathType Leaf
    $hasModel = Test-MineNornsWeightsPresent $Model
    $setup = !$hasBackend -or !$hasModel -or $savedModel -ne $Model -or $savedMode -ne $mode
    Write-Host "即将使用 $Model / $($mode.ToUpperInvariant())。本地文件夹：$Root"
    if (!$hasModel) { Write-Host "需从 Hugging Face 获取 $Model 权重，合计约 $($sizes[$Model])。" }
    if (!$hasBackend) {
        $size = if ($cpuOnly) { "27 MB" } else { "779 MB" }
        Write-Host "需从 GitHub 获取 llama.cpp，压缩包约 $size。解压还需额外磁盘空间。"
    }
    if (!$python) { Write-Host "未发现 Python 3.10+。需从 python.org 获取约 11 MB 的便携版，不更改系统设置。" }
    if (!$hasModel -or !$hasBackend -or !$python) {
        Write-Host "已缓存并通过校验的文件会复用。"
        if ((Read-Host "允许下载并启动？输入 Y 确认，其他输入退出").Trim() -ne "Y") { return }
        if (!(Get-Command curl.exe -ErrorAction SilentlyContinue)) { throw "请使用带 curl.exe 的 Windows 10 或 11。" }
    }
    if (!$python) { Install-MineNornsPython; $python = $embedded }
    $bridge = Join-Path $PSScriptRoot "jev_server.py"
    & $python -B -X utf8 $bridge --help | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Python 无法加载 AI 服务。请检查 jev-server 文件是否齐全。" }
    if ($setup) { & (Join-Path $PSScriptRoot "setup.ps1") -Root $Root -Model $Model -Cpu:$cpuOnly }
    Write-Host "正在校验并加载模型。看到 MineNorns is ready 后即可进游戏。请保留此窗口，按 Ctrl+C 停止。" -ForegroundColor Green
    & (Join-Path $PSScriptRoot "start.ps1") -Root $Root -Model $Model -PythonExe $python
} catch {
    Write-Host ("启动失败。{0}" -f $_.Exception.Message) -ForegroundColor Red
    Write-Host "请检查网络、可用磁盘空间和内存。若显卡不兼容，请重新启动并选 C。"
    exit 1
}
