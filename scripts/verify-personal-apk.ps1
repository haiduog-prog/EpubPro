# Kiem tra APK ARM64 truoc khi dang len trang cap nhat (Galaxy S25+ va S25 Ultra).
# Chi doc file, khong build va khong tai len. Thoat voi ma 1 neu co bat ky loi nao.
#
#   .\scripts\verify-personal-apk.ps1                      # APK vua build
#   .\scripts\verify-personal-apk.ps1 -PublishedCode 11    # va phai moi hon ban dang phat hanh

[CmdletBinding()]
param(
    [string]$ReleaseDir,
    [int]$PublishedCode = 0,
    [string]$ExpectedPackage = "com.epubpro.app",
    # Chung chi "CN=EpubPro Shared". Khac chung chi nay thi khong cai de len may duoc.
    [string]$ExpectedSigner = "391111263918047268fb4d1ab572f88a5bf94c118126e1bda8785b3d93d34b15",
    [int]$MaxMiB = 30
)

$ErrorActionPreference = "Stop"
if (-not $ReleaseDir) { $ReleaseDir = Join-Path (Split-Path -Parent $PSScriptRoot) "app\build\outputs\apk\release" }

# Dung kiem tra va bao loi.
function Stop-Check([string]$Message) {
    Write-Host "HONG: $Message" -ForegroundColor Red
    exit 1
}

# Tim ban build-tools moi nhat trong Android SDK.
function Get-BuildTools {
    $sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk") |
        Where-Object { $_ -and (Test-Path "$_\build-tools") } | Select-Object -First 1
    if (-not $sdk) { Stop-Check "Khong tim thay Android SDK build-tools" }
    (Get-ChildItem "$sdk\build-tools" -Directory |
        Where-Object { $_.Name -match '^\d+(\.\d+)*$' } |
        Sort-Object { [version]$_.Name } | Select-Object -Last 1).FullName
}

$metadataPath = Join-Path $ReleaseDir "output-metadata.json"
if (-not (Test-Path $metadataPath)) { Stop-Check "Khong co $metadataPath. Chay :app:assembleRelease truoc." }
$metadata = Get-Content $metadataPath -Raw | ConvertFrom-Json

# Khong lay APK universal thay the: file do nang gap ba va chua thu vien 32-bit khong dung toi.
$arm64 = @($metadata.elements | Where-Object {
    @($_.filters | Where-Object { $_.filterType -eq "ABI" -and $_.value -eq "arm64-v8a" }).Count -eq 1
})
if ($arm64.Count -ne 1) { Stop-Check "Can dung mot APK arm64-v8a, tim thay $($arm64.Count)" }
$apk = Join-Path $ReleaseDir $arm64[0].outputFile
if (-not (Test-Path $apk)) { Stop-Check "Khong co file $apk" }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
try {
    $abis = @($zip.Entries | Where-Object { $_.FullName -match '^lib/([^/]+)/' } |
        ForEach-Object { $_.FullName.Split('/')[1] } | Sort-Object -Unique)
} finally { $zip.Dispose() }
if (($abis -join ",") -ne "arm64-v8a") { Stop-Check "Thu vien native phai chi co arm64-v8a, thay: $($abis -join ', ')" }

$tools = Get-BuildTools
$badging = (& "$tools\aapt.exe" dump badging $apk) -join "`n"
if ($LASTEXITCODE -ne 0 -or $badging -notmatch "package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'") {
    Stop-Check "aapt khong doc duoc APK"
}
$package, $code, $name = $Matches[1], [int]$Matches[2], $Matches[3]
if ($package -ne $ExpectedPackage) { Stop-Check "Sai goi: $package" }
if ($code -ne $arm64[0].versionCode -or $name -ne $arm64[0].versionName) {
    Stop-Check "APK la $code / $name nhung output-metadata.json ghi $($arm64[0].versionCode) / $($arm64[0].versionName)"
}
if ($code -le $PublishedCode) { Stop-Check "versionCode $code khong moi hon ban dang phat hanh ($PublishedCode)" }

if (-not $env:JAVA_HOME) {
    $jbr = Get-ChildItem "$env:USERPROFILE\.jdks" -Directory -ErrorAction SilentlyContinue | Select-Object -Last 1
    if ($jbr) { $env:JAVA_HOME = $jbr.FullName }
}
$certs = (& "$tools\apksigner.bat" verify --print-certs $apk) -join "`n"
if ($LASTEXITCODE -ne 0) { Stop-Check "Chu ky APK khong hop le" }
$signers = @([regex]::Matches($certs, "certificate SHA-256 digest: ([0-9a-f]{64})") |
    ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique)
if ($signers.Count -ne 1 -or $signers[0] -ne $ExpectedSigner) { Stop-Check "Sai chung chi ky: $($signers -join ', ')" }

$bytes = (Get-Item $apk).Length
$mib = [math]::Round($bytes / 1MB, 1)
if ($mib -gt $MaxMiB) { Write-Host "LUU Y: APK nang $mib MiB, vuot muc $MaxMiB MiB" -ForegroundColor Yellow }

Write-Host "DAT: $package $name ($code), arm64-v8a, $mib MiB" -ForegroundColor Green
[pscustomobject]@{
    Apk = $apk; VersionCode = $code; VersionName = $name; Bytes = $bytes
    Sha256 = (Get-FileHash $apk -Algorithm SHA256).Hash.ToLower()
}
