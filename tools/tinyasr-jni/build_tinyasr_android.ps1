# Builds tinyasr + JNI shim (libtinyasr.so) for Android arm64-v8a.
# Requirements: Rust (rustup target aarch64-linux-android), Android NDK r27, NDK clang.
# Usage: powershell -ExecutionPolicy Bypass -File build_tinyasr_android.ps1 [-TinyAsrDir <path>] [-OutSo <path>]
param(
    [string]$TinyAsrDir = 'D:\Sapo\work\tinyasr\src',
    [string]$Ndk = 'C:\Users\NextAdmin\AppData\Local\Android\Sdk\ndk\27.2.12479018',
    [string]$OutSo = ''
)
$ErrorActionPreference = 'Stop'
$cargo = Join-Path $env:USERPROFILE '.cargo\bin\cargo.exe'
$hostTag = 'x86_64-pc-windows-msvc'
$toolBin = Join-Path $Ndk "toolchains\llvm\prebuilt\windows-x86_64\bin"
$clang = Join-Path $toolBin 'aarch64-linux-android28-clang.cmd'
if (-not (Test-Path $clang)) { throw "NDK clang not found: $clang" }
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $clang
$env:CC_aarch64_linux_android = $clang
$env:AR_aarch64_linux_android = Join-Path $toolBin 'llvm-ar.exe'

Push-Location $TinyAsrDir
try {
    & $cargo build --release --features c-api --target aarch64-linux-android
    if ($LASTEXITCODE -ne 0) { throw "cargo build failed: $LASTEXITCODE" }
} finally {
    Pop-Location
}
$staticLib = Join-Path $TinyAsrDir 'target\aarch64-linux-android\release\libtinyasr.a'
if (-not (Test-Path $staticLib)) { throw "static lib not found: $staticLib" }

$shim = Join-Path $PSScriptRoot 'tinyasr_jni.c'
$include = Join-Path $TinyAsrDir 'include'
# NDK sysroot already provides jni.h for the Android target.
$outDir = if ($OutSo) { Split-Path $OutSo -Parent } else { Join-Path $PSScriptRoot 'out' }
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$so = if ($OutSo) { $OutSo } else { Join-Path $outDir 'libtinyasr.so' }

& $clang --target=aarch64-linux-android28 -shared -fPIC -O2 -s `
    "-I$include" `
    $shim $staticLib `
    '-Wl,--gc-sections' '-Wl,--exclude-libs,ALL' -lm -ldl -llog -o $so
if ($LASTEXITCODE -ne 0) { throw "clang link failed: $LASTEXITCODE" }
Write-Host "Built: $so ($((Get-Item $so).Length) bytes)"
