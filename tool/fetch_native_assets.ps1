# Downloads the large binaries that are not committed to git:
#   - sherpa-onnx Android AAR (ONNX Runtime + Pocket TTS pipeline)
#   - Pocket TTS int8 ONNX model  -> Play asset pack (android/model_pack)
#   - Commercial-safe reference voices (CC0 / CC-BY 4.0) -> android/app/src/main/assets/voices
# Run from the project root:  powershell -ExecutionPolicy Bypass -File tool\fetch_native_assets.ps1
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$sherpaVersion = "2.0.1"
$model = "sherpa-onnx-pocket-tts-int8-2026-01-26"

$libs = Join-Path $root "android\app\libs"
$pack = Join-Path $root "android\model_pack\src\main\assets\pocket"
$voices = Join-Path $root "android\app\src\main\assets\voices"
New-Item -ItemType Directory -Force $libs, $pack, $voices | Out-Null

$aar = Join-Path $libs "sherpa-onnx-$sherpaVersion.aar"
if (-not (Test-Path $aar)) {
    Write-Host "Downloading sherpa-onnx $sherpaVersion AAR..."
    Invoke-WebRequest "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar" -OutFile $aar
}

if (-not (Test-Path (Join-Path $pack "lm_main.int8.onnx"))) {
    Write-Host "Downloading Pocket TTS model..."
    $tmp = Join-Path $env:TEMP "$model.tar.bz2"
    Invoke-WebRequest "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$model.tar.bz2" -OutFile $tmp
    $ex = Join-Path $env:TEMP "voxly_model"
    New-Item -ItemType Directory -Force $ex | Out-Null
    tar -xjf $tmp -C $ex
    Get-ChildItem (Join-Path $ex $model) -File | Where-Object { $_.Extension -in ".onnx", ".json" -or $_.Name -eq "LICENSE" } |
        Copy-Item -Destination $pack
    Remove-Item $tmp, $ex -Recurse -Force
}

# Only voices licensed for commercial use. (Expresso + EARS clips are non-commercial: excluded.)
$base = "https://huggingface.co/kyutai/tts-voices/resolve/main"
$map = [ordered]@{
    alba = "alba-mackenna/casual.wav"; marius = "voice-donations/Selfie.wav"; javert = "voice-donations/Butter.wav"
    anna = "vctk/p228_023_enhanced.wav"; vera = "vctk/p229_023_enhanced.wav"; fantine = "vctk/p244_023_enhanced.wav"
    charles = "vctk/p254_023_enhanced.wav"; paul = "vctk/p259_023_enhanced.wav"; eponine = "vctk/p262_023_enhanced.wav"
    azelma = "vctk/p303_023_enhanced.wav"; george = "vctk/p315_023_enhanced.wav"; mary = "vctk/p333_023_enhanced.wav"
    jane = "vctk/p339_023_enhanced.wav"; michael = "vctk/p360_023_enhanced.wav"; eve = "vctk/p361_023_enhanced.wav"
    bill_boerst = "voice-zero/bill_boerst.wav"; peter_yearsley = "voice-zero/peter_yearsley.wav"
    stuart_bell = "voice-zero/stuart_bell.wav"; caro_davy = "voice-zero/caro_davy.wav"
}
foreach ($k in $map.Keys) {
    $out = Join-Path $voices "$k.wav"
    if (-not (Test-Path $out)) {
        Write-Host "Voice $k"
        Invoke-WebRequest "$base/$($map[$k])" -OutFile $out
    }
}
Write-Host "Done."
