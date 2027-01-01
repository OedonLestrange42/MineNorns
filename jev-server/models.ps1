# Pinned text-only weights. SHA-256 values are the Hugging Face LFS object IDs.
$Qwen = @{
    Name = "Qwen3.5-4B-Q4_K_M.gguf"
    Repository = "unsloth/Qwen3.5-4B-GGUF"
    Revision = "e87f176479d0855a907a41277aca2f8ee7a09523"
    SHA256 = "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4"
}
$Qwen8 = @{
    Name = "Qwen3.5-4B-Q8_0.gguf"
    Repository = $Qwen.Repository
    Revision = $Qwen.Revision
    SHA256 = "10cc391b403021dd11c614679d2fd92f611c3681d29e29651b717316965d61e1"
}

function Get-MineNornsWeights([string]$Choice) {
    switch ($Choice) {
        "Qwen8" { $Qwen8 }
        "Qwen" { $Qwen }
        "MiniCPM" { $Target, $Draft }
        default { throw "Unknown model $Choice" }
    }
}
$Target = @{
    Name = "MiniCPM-V-4_7-1B-Q4_K_M.gguf"
    Repository = "openbmb/MiniCPM-V-4.7-1B-gguf"
    Revision = "e81247fa2eac0d99e43aeac55da199221959af15"
    SHA256 = "f18f594747e5317ab490cff9c06339c9cfb89acbe2f02ebc48a4e167bc23576d"
}
$Draft = @{
    Name = "dspark-MiniCPM-V-4_7-1B-Q8_0.gguf"
    Repository = "openbmb/MiniCPM-V-4.7-1B-DSpark-gguf"
    Revision = "2158deac9b84332810676e8dee826135af92014d"
    SHA256 = "3ab2149d8820038907f2d2ea24d0a3299f4f6fcf5c1c5713970f3023cdfb27cf"
}

function Test-MineNornsFile($Path, $SHA256) {
    return (Test-Path -LiteralPath $Path -PathType Leaf) -and
        (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash -eq $SHA256
}
