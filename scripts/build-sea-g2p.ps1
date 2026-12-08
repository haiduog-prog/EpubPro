# Build lại libsea_g2p_rs.so (arm64-v8a) từ nguồn đã ghim, căn segment 16 KB.
#
# Yêu cầu: git, rustup target add aarch64-linux-android, NDK trùng ndkVersion của :core:tts.
# Bản đang đóng gói được build bằng rustc 1.100.0. Khi đổi $Commit phải kiểm tra lại
# sea_g2p.h và SEA_G2P_URL trong VieNeuModelDownloader.kt cho khớp phiên bản từ điển.

[CmdletBinding()]
param(
    [string]$NdkDir,
    [string]$WorkDir = (Join-Path ([IO.Path]::GetTempPath()) "epubpro-sea-g2p")
)

$ErrorActionPreference = "Stop"

$Repo = "https://github.com/pnnbao97/sea-g2p.git"
$Commit = "dae5ca83ea45f356c43bdb70a1bcd42e8729ff16" # v0.10.0
$NdkVersion = "25.1.8937393"
$Target = "aarch64-linux-android"
$PageSize = 16384

$root = Split-Path $PSScriptRoot -Parent
$output = Join-Path $root "core/tts/src/main/jniLibs/arm64-v8a/libsea_g2p_rs.so"

<#
.SYNOPSIS
Dừng script nếu lệnh native vừa chạy thất bại.
.PARAMETER Step
Tên bước để ghi vào thông báo lỗi.
#>
function Assert-NativeSuccess([string]$Step) {
    if ($LASTEXITCODE -ne 0) { throw "$Step thất bại (mã $LASTEXITCODE)" }
}

if (-not $NdkDir) {
    $sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA "Android\Sdk")) |
        Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
    if (-not $sdk) { throw "Không tìm thấy Android SDK, hãy truyền -NdkDir" }
    $NdkDir = Join-Path $sdk "ndk\$NdkVersion"
}
$bin = Join-Path $NdkDir "toolchains\llvm\prebuilt\windows-x86_64\bin"
$linker = Join-Path $bin "aarch64-linux-android26-clang.cmd"
if (-not (Test-Path $linker)) { throw "Không tìm thấy NDK linker: $linker" }

if (-not (Test-Path (Join-Path $WorkDir ".git"))) {
    git clone --quiet $Repo $WorkDir
    Assert-NativeSuccess "git clone"
}
git -C $WorkDir checkout --quiet --detach $Commit
Assert-NativeSuccess "git checkout"

# common-page-size giúp vùng GNU_RELRO cũng kết thúc ở biên 16 KB.
# -Wl,-soname bắt buộc phải có để lld ghi DT_NEEDED = libsea_g2p_rs.so (không ghi đường dẫn Windows tuyệt đối vào libsea_g2p_jni.so).
$oldFlags = $env:RUSTFLAGS
$oldLinker = $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER
try {
    $env:RUSTFLAGS = "-C link-arg=-Wl,-z,max-page-size=$PageSize -C link-arg=-Wl,-z,common-page-size=$PageSize -C link-arg=-Wl,-soname,libsea_g2p_rs.so"
    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $linker
    cargo build --release --locked --no-default-features --features capi --target $Target `
        --manifest-path (Join-Path $WorkDir "Cargo.toml") --target-dir (Join-Path $WorkDir "target")
    Assert-NativeSuccess "cargo build"
} finally {
    $env:RUSTFLAGS = $oldFlags
    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $oldLinker
}

$built = Join-Path $WorkDir "target/$Target/release/libsea_g2p_rs.so"
$readelf = Join-Path $bin "llvm-readelf.exe"
$loads = @(& $readelf -lW $built | Where-Object { $_ -match '^\s+LOAD\s' })
Assert-NativeSuccess "llvm-readelf"
if ($loads.Count -eq 0) { throw "Không đọc được segment LOAD của $built" }
foreach ($line in $loads) {
    $align = [Convert]::ToInt64(($line.Trim() -split '\s+')[-1], 16)
    if ($align -lt $PageSize) { throw "Segment chưa căn 16 KB: $line" }
}
$soname = @(& $readelf -dW $built | Where-Object { $_ -match '\(SONAME\).*\[libsea_g2p_rs\.so\]' })
Assert-NativeSuccess "llvm-readelf -dW"
if ($soname.Count -eq 0) { throw "Thiếu DT_SONAME [libsea_g2p_rs.so] trong $built" }

Copy-Item $built $output -Force
Write-Host "Đã cập nhật $output"
Write-Host "SHA-256: $((Get-FileHash $output -Algorithm SHA256).Hash.ToLower())"
