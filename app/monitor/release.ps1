# ============================================================================
# 小严摄像头 APK 发布脚本【应急工具 · 常规发版不要用】
#
# ⚠ 常规发版已改为「打后端包即发版」：改 application.yml 的版本后运行 mvn package，
#   build-apk.ps1 会自动编译、签名、生成清单并复制 APK。见 docs/project/05。
#   本脚本只用于应急场景：你已用 Android Studio 手工打好一个签名 APK，
#   只想把它登记成后端更新清单（比如本机无 Gradle 环境时）。
#   注意：它按 version.properties 记录版本，与 application.yml 可能不一致；
#   用它发布后，请确认 application.yml 的 xiaoyan.apk 版本与之一致，避免下次打包回退。
#
# 作用：
#   1. 读取并递增 version.properties 里的 app.versionCode（只增不减）
#   2. 计算签名 APK 的 SHA-256
#   3. 生成后端版本清单 static/apk/manifest.json，并把 APK 复制进去
#
# 签名仍由 Android Studio 完成，本脚本不碰 keystore。
#
# 用法（PowerShell）：
#   .\release.ps1 -Apk "D:\...\app\release\app-release.apk" -ForceUpdate -MinSupportedCode 0
# 参数：
#   -Apk              签名后的 APK 路径（必填）
#   -ForceUpdate      可选：置为强制更新，用户不可跳过
#   -MinSupportedCode 可选：低于此版本号的强制更新，默认 0（不启用）
#   -BumpVersion      默认递增 versionCode；传 -NoBump 可跳过（调试清单时用）
# ============================================================================
param(
    [Parameter(Mandatory = $true)]
    [string]$Apk,
    [switch]$ForceUpdate,
    [int]$MinSupportedCode = 0,
    [switch]$NoBump
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# 脚本所在目录 = app/monitor
$projectDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$versionFile = Join-Path $projectDir 'version.properties'
$changelogFile = Join-Path $projectDir 'changelog.txt'
$backendStatic = Join-Path $projectDir '..\backend\xiaoyan-server\src\main\resources\static\apk'

# ---------- 1. 读取 version.properties ----------
if (-not (Test-Path $versionFile)) { throw "找不到 $versionFile" }
$lines = Get-Content $versionFile -Encoding UTF8
$code = $null
$name = $null
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match '^\s*app\.versionCode\s*=\s*(\d+)') { $code = [int]$Matches[1] }
    if ($lines[$i] -match '^\s*app\.versionName\s*=\s*(.+)$') { $name = $Matches[1].Trim() }
}
if ($null -eq $code -or [string]::IsNullOrEmpty($name)) { throw 'version.properties 缺少 app.versionCode / app.versionName' }

# ---------- 2. 递增 versionCode ----------
if (-not $NoBump) {
    $newCode = $code + 1
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -match '^\s*app\.versionCode\s*=') {
            $lines[$i] = 'app.versionCode=' + $newCode
        }
    }
    Set-Content -Path $versionFile -Value $lines -Encoding UTF8
    Write-Host "本次 APK 版本：versionCode=$code / versionName=$name"
    Write-Host "versionCode 已为下次发布递增到 $newCode（本次清单仍记录 $code，与 APK 一致）。"
} else {
    Write-Host "跳过递增，使用 versionCode=$code"
}

# ---------- 3. 校验 APK 并算 SHA-256 ----------
if (-not (Test-Path $Apk)) { throw "找不到 APK：$Apk" }
$apkItem = Get-Item $Apk
$hash = (Get-FileHash -Path $Apk -Algorithm SHA256).Hash.ToLowerInvariant()
Write-Host "APK 大小：$([math]::Round($apkItem.Length / 1MB, 2)) MB"
Write-Host "SHA-256：$hash"

# ---------- 4. 读取更新说明 ----------
$changelog = ''
if (Test-Path $changelogFile) {
    $changelog = (Get-Content $changelogFile -Encoding UTF8 -Raw).Trim()
}

# ---------- 5. 生成 manifest.json 并复制 APK ----------
if (-not (Test-Path $backendStatic)) { New-Item -ItemType Directory -Path $backendStatic -Force | Out-Null }
$apkFileName = "xiaoyan-monitor-$name.apk"
Copy-Item -Path $Apk -Destination (Join-Path $backendStatic $apkFileName) -Force

$manifest = [ordered]@{
    versionCode       = $code
    versionName       = $name
    changelog         = $changelog
    apkUrl            = "/apk/$apkFileName"
    sha256            = $hash
    forceUpdate       = [bool]$ForceUpdate
    minSupportedCode  = $MinSupportedCode
}
$json = $manifest | ConvertTo-Json -Depth 4
$manifestPath = Join-Path $backendStatic 'manifest.json'
[System.IO.File]::WriteAllText($manifestPath, $json, (New-Object System.Text.UTF8Encoding $false))

Write-Host "已生成：$manifestPath"
Write-Host "已复制：$apkFileName"
Write-Host ''
Write-Host '下一步：重新打后端 zip 并部署；APK 启动时会自动检查到新版本。'
