# Windows PowerShell 5.1. Passing -GameDir selects a target without showing dialogs.
param([string]$GameDir)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

function Get-FabricModInfo([string]$Path) {
    $jar = [IO.Compression.ZipFile]::OpenRead($Path)
    try {
        $meta = $jar.GetEntry('fabric.mod.json')
        if (!$meta) { return }
        $reader = [IO.StreamReader]::new($meta.Open())
        try { $json = $reader.ReadToEnd() } finally { $reader.Dispose() }
        return ConvertFrom-Json -InputObject $json
    } finally { $jar.Dispose() }
}

function Get-FabricApi($Info, [string]$OutputFile) {
    $url = [Uri]$Info.downloads[0]
    if ($url.Scheme -ne 'https' -or $url.Host -ne 'cdn.modrinth.com') {
        throw 'Fabric API 下载地址无效。'
    }
    Write-Host "正在下载 Fabric API（约 1.8 MB）…"
    & "$env:SystemRoot\System32\curl.exe" --fail --show-error --silent --location --proto '=https' --connect-timeout 15 --max-time 120 --retry 2 --output $OutputFile $url.AbsoluteUri
    if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $OutputFile -Algorithm SHA512).Hash -ne $Info.hashes.sha512) {
        throw '下载或校验失败。请从 Modrinth 手动安装 Fabric API 0.169.0+26.3 后重试。'
    }
}

try {
    $interactive = !$GameDir
    $manifest = Join-Path $PSScriptRoot 'install.json'
    if (!(Test-Path -LiteralPath $manifest)) { throw '请下载并完整解压 Release 中的 MineNorns 安装包，再双击 Install.cmd。' }
    $info = Get-Content -Raw -Encoding UTF8 -LiteralPath $manifest | ConvertFrom-Json
    if ($info.jar -notmatch '^minenorns-[\d.]+\.jar$') { throw '安装文件名无效。' }
    $source = Join-Path $PSScriptRoot $info.jar
    if ((Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash -ne $info.sha256) {
        throw 'MineNorns 文件损坏，请重新下载。'
    }
    Write-Host 'MineNorns | Minecraft Java 26.3 | Fabric Loader 0.20.1 | Java 25'
    Write-Host '请先退出游戏并另行备份存档。旧世界首次加载会清空旧剧本并停用 Dolores 以外的模组角色。' -ForegroundColor Yellow
    if ($interactive) {
        Add-Type -AssemblyName System.Windows.Forms
        [Windows.Forms.Application]::EnableVisualStyles()
        $picker = [Windows.Forms.FolderBrowserDialog]::new()
        $picker.Description = '请选择 Fabric 26.3 实例文件夹或它的 mods 文件夹。使用版本隔离时，请在启动器中查看实例路径。'
        $picker.ShowNewFolderButton = $false
        $picker.SelectedPath = Join-Path $env:APPDATA '.minecraft'
        try {
            if ($picker.ShowDialog() -ne 'OK') { return }
            $GameDir = $picker.SelectedPath
        } finally { $picker.Dispose() }
    }

    $game = Get-Item -LiteralPath $GameDir
    if ($game.Name -eq 'mods') { $game = Get-Item -LiteralPath $game.Parent.FullName }
    $mods = Join-Path $game.FullName 'mods'
    if (!$game.PSIsContainer -or !(('mods','saves','config','options.txt','server.properties') |
        Where-Object { Test-Path -LiteralPath (Join-Path $game.FullName $_) })) {
        throw '找不到实例。请先运行一次 Fabric 26.3，退出游戏后选择实例目录或 mods。'
    }
    $old = @()
    $needsApi = $true
    $installed = $false
    if (Test-Path -LiteralPath $mods) {
        foreach ($file in Get-ChildItem -LiteralPath $mods -File -Filter '*.jar') {
            try { $mod = Get-FabricModInfo $file.FullName }
            catch { throw "无法读取 $($file.Name)，请先检查这个模组或关闭游戏。$($_.Exception.Message)" }
            if ($mod.id -eq 'minenorns') {
                if (!$installed -and (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash -eq $info.sha256) {
                    $installed = $true
                } else { $old += $file }
            } elseif ($mod.id -eq 'fabric-api') {
                if (!$needsApi -or $mod.version -notmatch '^0\.(\d+)\.\d+\+26\.3$' -or [int]$Matches[1] -lt 169) {
                    throw "检测到重复或不兼容的 Fabric API ($($mod.version))。请只保留适用于 26.3 的 0.169.0 或更高版本。"
                }
                $needsApi = $false
            }
        }
    }
    if ($installed -and !$needsApi -and !$old.Count) {
        Write-Host '当前版本和 Fabric API 已安装。进游戏后按 N 打开面板。' -ForegroundColor Green
        return
    }

    $plan = @("目标目录  $mods", "请确认已安装 Fabric Loader 0.20.1、游戏版本为 26.3，且已另行备份存档。")
    if (!$installed) { $plan += "安装  $($info.jar)" }
    if ($needsApi) { $plan += '从 Modrinth 下载并校验 Fabric API 0.169.0+26.3。' }
    if ($old.Count) { $plan += "备份到实例下的 MineNorns-backups  $($old.Name -join ', ')" }
    Write-Host ($plan -join [Environment]::NewLine)
    if ($interactive -and [Windows.Forms.MessageBox]::Show(($plan -join [Environment]::NewLine),
        'MineNorns 安装确认', 'OKCancel', 'Information') -ne 'OK') { return }

    # Stage on the same volume. File.Move never overwrites an unrelated file.
    $job = (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [Guid]::NewGuid().ToString('N').Substring(0,8)
    $stage = Join-Path $game.FullName ".minenorns-$job"
    $backup = Join-Path $game.FullName "MineNorns-backups\$job"
    $new = @()
    $saved = @()
    $placed = @()
    [IO.Directory]::CreateDirectory($stage) | Out-Null
    try {
        if ($needsApi) {
            $download = Join-Path $stage ([IO.Path]::GetFileName($info.fabricApi.path))
            $new += $download
            Get-FabricApi $info.fabricApi $download
        }
        if (!$installed) {
            $localJar = Join-Path $stage $info.jar
            $new += $localJar
            [IO.File]::Copy($source, $localJar)
            if ((Get-FileHash -LiteralPath $localJar -Algorithm SHA256).Hash -ne $info.sha256) {
                throw '复制模组后校验失败。'
            }
        }
        [IO.Directory]::CreateDirectory($mods) | Out-Null
        if ($old.Count) {
            [IO.Directory]::CreateDirectory($backup) | Out-Null
            Write-Host "旧版 JAR 备份  $backup"
            foreach ($file in $old) {
                [IO.File]::Move($file.FullName, (Join-Path $backup $file.Name))
                $saved += $file
            }
        }
        foreach ($file in $new) {
            $dest = Join-Path $mods ([IO.Path]::GetFileName($file))
            [IO.File]::Move($file, $dest)
            $placed += $dest
        }
    } catch {
        foreach ($dest in $placed) { [IO.File]::Delete($dest) }
        foreach ($file in $saved) { [IO.File]::Move((Join-Path $backup $file.Name), $file.FullName) }
        throw
    } finally {
        foreach ($file in $new) { [IO.File]::Delete($file) }
        [IO.Directory]::Delete($stage)
    }
    Write-Host '安装完成。用启动器进入 Fabric 26.3，按 N 或输入 /minenorns。可选本地对话请双击 Start-AI.cmd。' -ForegroundColor Green
} catch {
    Write-Host ("安装失败。{0}" -f $_.Exception.Message) -ForegroundColor Red
    exit 1
}
