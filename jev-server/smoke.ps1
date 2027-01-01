param(
    [string]$Root = "$PSScriptRoot\.runtime",
    [ValidateSet("Auto","MiniCPM","Qwen","Qwen8")][string]$Model = "Auto",
    [string]$LlamaHost = "127.0.0.1",
    [int]$LlamaPort = 8766,
    [string]$JevHost = "127.0.0.1",
    [int]$JevPort = 8765
)

# Exercise the same selected weights, launch flags and readiness checks as normal startup.
& (Join-Path $PSScriptRoot "start.ps1") @PSBoundParameters -Probe
