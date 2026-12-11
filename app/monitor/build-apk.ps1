# ============================================================================
# 小严摄像头 APK —— 后端打包时自动编译 + 签名 + 发布
#
# 触发：本脚本由后端 pom.xml 在 prepare-package 阶段调用（也可手动运行）。
# 版本：APK 版本的唯一真相源是后端 application.yml 的 xiaoyan.apk 节点。
#       本脚本读取它 → 写回 version.properties（Gradle 用）→ 编译签名 → 
#       生成后端 static/apk/manifest.json + 复制 APK，三者版本始终一致。
#
# 签名：全自动。密钥库密码不写死在仓库里，按以下优先级读取：
#       1) 环境变量 XIAOYAN_KEYSTORE_PASSWORD / XIAOYAN_KEY_ALIAS / XIAOYAN_KEY_PASSWORD
#       2) 项目根 app/monitor/signing.local.ps1（本地私有文件，已被 .gitignore 忽略）
#       若都没有则报错退出，绝不使用空密码或猜测密码。
#
# Gradle / JDK：AGP 7.4.2 需要 Java 11+（本机默认 java 是 8，必须用 JDK 17）。
#       Gradle 按以下顺序定位，找不到则报错：
#       1) 环境变量 XIAOYAN_GRADLE（可指向 gradle.bat 全路径）
#       2) 常见安装目录下的 gradle-7.* 发行版
#       3) PATH 中的 gradle
#       JDK 按以下顺序定位，找不到则报错：
#       1) 环境变量 XIAOYAN_JAVA_HOME
#       2) Gradle 同级的 .jdks 目录
#       3) Android Studio 自带 jbr
#
# 用法（PowerShell）：
#   .\build-apk.ps1
#   .\build-apk.ps1 -ApplicationYml "D:\...\application.yml" -SkipBumpCheck
# ============================================================================
param(
    [string]$ApplicationYml = "",
    # 开启「versionCode 必须大于已发布版本」的检查。
    # 默认关闭：mvn package 每次打包都会重编同版本 APK，应允许覆盖，不因版本未变而中断构建。
    [switch]$RequireBump
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# ---------- 路径 ----------
$monitorDir = Split-Path -Parent $MyInvocation.MyCommand.Path          # app/monitor
$projectRoot = Split-Path -Parent (Split-Path -Parent $monitorDir)     # 项目根
if ([string]::IsNullOrEmpty($ApplicationYml)) {
    $ApplicationYml = Join-Path $projectRoot 'backend\xiaoyan-server\src\main\resources\application.yml'
}
$versionFile = Join-Path $monitorDir 'version.properties'
$keystore = Join-Path (Split-Path -Parent $monitorDir) 'xiaoyan-monitor.jks'
$signingLocal = Join-Path $monitorDir 'signing.local.ps1'
$apkOutput = Join-Path $monitorDir 'app\build\outputs\apk\release\app-release.apk'
$backendStatic = Join-Path $projectRoot 'backend\xiaoyan-server\src\main\resources\static\apk'

Write-Host "[APK] 项目根：$projectRoot"

# ---------- 1. 读取签名凭据（不写死在仓库） ----------
$storePass = $env:XIAOYAN_KEYSTORE_PASSWORD
$keyAlias = $env:XIAOYAN_KEY_ALIAS
$keyPass = $env:XIAOYAN_KEY_PASSWORD
if ([string]::IsNullOrEmpty($storePass) -and (Test-Path $signingLocal)) {
    . $signingLocal   # 该文件设置 $XIAOYAN_KEYSTORE_PASSWORD 等普通变量
    if ([string]::IsNullOrEmpty($storePass)) { $storePass = $XIAOYAN_KEYSTORE_PASSWORD }
    if ([string]::IsNullOrEmpty($keyAlias)) { $keyAlias = $XIAOYAN_KEY_ALIAS }
    if ([string]::IsNullOrEmpty($keyPass)) { $keyPass = $XIAOYAN_KEY_PASSWORD }
}
if ([string]::IsNullOrEmpty($storePass)) {
    throw "未提供签名密码：请设置环境变量 XIAOYAN_KEYSTORE_PASSWORD，或在 $signingLocal 中配置。"
}
if ([string]::IsNullOrEmpty($keyAlias)) { $keyAlias = 'xiaoyan' }
if ([string]::IsNullOrEmpty($keyPass)) { $keyPass = $storePass }
if (-not (Test-Path $keystore)) { throw "找不到密钥库：$keystore" }

# ---------- 2. 解析 application.yml 的 xiaoyan.apk 节点 ----------
if (-not (Test-Path $ApplicationYml)) { throw "找不到配置文件：$ApplicationYml" }
$lines = Get-Content $ApplicationYml -Encoding UTF8
$inXiaoyan = $false
$inApk = $false
$cfg = @{}
foreach ($line in $lines) {
    # 顶层 xiaoyan: （无缩进）
    if ($line -match '^xiaoyan:\s*(#.*)?$') { $inXiaoyan = $true; $inApk = $false; continue }
    if ($line -match '^[^\s#]') { $inXiaoyan = $false; $inApk = $false }
    if (-not $inXiaoyan) { continue }
    # xiaoyan 下的 apk: （2 空格缩进）
    if ($line -match '^\s{2}apk:\s*(#.*)?$') { $inApk = $true; continue }
    if ($line -match '^\s{2}[a-zA-Z]') { $inApk = $false }
    if (-not $inApk) { continue }
    # apk 下的字段（4 空格缩进）
    if ($line -match '^\s{4}(version-code|version-name|changelog|force-update|min-supported-code):\s*(.*)$') {
        $key = $Matches[1]
        $val = $Matches[2].Trim()
        # 去掉行内注释与首尾引号
        $val = $val -replace '\s+#.*$', ''
        $val = $val.Trim().Trim('"').Trim("'")
        $cfg[$key] = $val
    }
}
foreach ($need in 'version-code','version-name','changelog','force-update','min-supported-code') {
    if (-not $cfg.ContainsKey($need)) { throw "application.yml 的 xiaoyan.apk 缺少字段：$need" }
}
$code = [int]$cfg['version-code']
$name = $cfg['version-name']
$changelog = $cfg['changelog']
$forceUpdate = $cfg['force-update'] -eq $true -or $cfg['force-update'] -eq 'true'
$minSupported = [int]$cfg['min-supported-code']
if ($code -lt 1) { throw "version-code 必须是正整数：$code" }
Write-Host "[APK] 版本：$code / $name"

# ---------- 3. 校验 versionCode 递增（可选；防止装回旧版） ----------
$manifestPath = Join-Path $backendStatic 'manifest.json'
if ($RequireBump -and (Test-Path $manifestPath)) {
    try {
        $old = Get-Content $manifestPath -Encoding UTF8 -Raw | ConvertFrom-Json
        if ($code -le [int]$old.versionCode) {
            throw "version-code 必须大于已发布的 $($old.versionCode)，当前是 $code。请到 application.yml 调大。"
        }
    } catch {
        Write-Host "[APK] 提示：旧 manifest 解析失败，跳过递增校验：$($_.Exception.Message)"
    }
}

# ---------- 4. 写回 version.properties（Gradle 的唯一输入） ----------
$vlines = @(
    '# 由 build-apk.ps1 从后端 application.yml 自动生成，请勿手改。',
    "app.versionCode=$code",
    "app.versionName=$name"
)
[System.IO.File]::WriteAllLines($versionFile, $vlines, (New-Object System.Text.UTF8Encoding $false))
Write-Host "[APK] 已写回 version.properties"

# ---------- 5. 定位 Gradle ----------
$gradle = $env:XIAOYAN_GRADLE
if ([string]::IsNullOrEmpty($gradle) -or -not (Test-Path $gradle)) {
    $gradle = $null
    $searchRoots = @(
        "$env:USERPROFILE\.gradle\wrapper\dists",
        'D:\software\Android\gradle\.gradle\wrapper\dists',
        'C:\Users\Administrator\.gradle\wrapper\dists'
    )
    foreach ($root in $searchRoots) {
        if (Test-Path $root) {
            $hit = Get-ChildItem -Path $root -Filter 'gradle.bat' -Recurse -File -ErrorAction SilentlyContinue |
                   Where-Object { $_.FullName -match 'gradle-7\.' } |
                   Select-Object -First 1
            if ($hit) { $gradle = $hit.FullName; break }
        }
    }
}
if ([string]::IsNullOrEmpty($gradle)) {
    $inPath = Get-Command gradle -ErrorAction SilentlyContinue
    if ($inPath) { $gradle = $inPath.Source }
}
if ([string]::IsNullOrEmpty($gradle) -or -not (Test-Path $gradle)) {
    throw "找不到 Gradle。请设置环境变量 XIAOYAN_GRADLE 指向 gradle.bat。"
}
Write-Host "[APK] Gradle：$gradle"

# ---------- 5b. 定位 JDK 17（AGP 7.4.2 要求 Java 11+） ----------
$javaHome = $env:XIAOYAN_JAVA_HOME
if ([string]::IsNullOrEmpty($javaHome) -or -not (Test-Path (Join-Path $javaHome 'bin\java.exe'))) {
    $javaHome = $null
    $jdkCandidates = @(
        'D:\software\Android\gradle\.gradle\.jdks',
        (Join-Path $env:USERPROFILE '.gradle\jdks\17.0.21'),
        'D:\software\Android Studio\jbr'
    )
    foreach ($cand in $jdkCandidates) {
        if (-not [string]::IsNullOrEmpty($cand) -and (Test-Path (Join-Path $cand 'bin\java.exe'))) {
            $javaHome = $cand; break
        }
    }
}
if ([string]::IsNullOrEmpty($javaHome)) {
    throw "找不到 JDK 11+。请设置环境变量 XIAOYAN_JAVA_HOME 指向 JDK 17 目录。"
}
Write-Host "[APK] JDK：$javaHome"

# ---------- 6. 编译并签名 ----------
Write-Host "[APK] 开始编译 release 包…"
$oldJavaHome = $env:JAVA_HOME
$env:JAVA_HOME = $javaHome
Push-Location $monitorDir
try {
    & $gradle assembleRelease --no-daemon `
        "-PapkStoreFile=$keystore" `
        "-PapkStorePass=$storePass" `
        "-PapkKeyAlias=$keyAlias" `
        "-PapkKeyPass=$keyPass"
    if ($LASTEXITCODE -ne 0) { throw "Gradle 编译失败（退出码 $LASTEXITCODE）" }
} finally {
    Pop-Location
    $env:JAVA_HOME = $oldJavaHome
}
if (-not (Test-Path $apkOutput)) { throw "编译成功但找不到 APK：$apkOutput" }

# ---------- 7. 生成 manifest.json + 复制 APK ----------
if (-not (Test-Path $backendStatic)) { New-Item -ItemType Directory -Path $backendStatic -Force | Out-Null }
$hash = (Get-FileHash -Path $apkOutput -Algorithm SHA256).Hash.ToLowerInvariant()
$apkFileName = "xiaoyan-monitor-$name.apk"
Copy-Item -Path $apkOutput -Destination (Join-Path $backendStatic $apkFileName) -Force

$manifest = [ordered]@{
    versionCode      = $code
    versionName      = $name
    changelog        = $changelog
    apkUrl           = "/apk/$apkFileName"
    sha256           = $hash
    forceUpdate      = [bool]$forceUpdate
    minSupportedCode = $minSupported
}
$json = $manifest | ConvertTo-Json -Depth 4
[System.IO.File]::WriteAllText($manifestPath, $json, (New-Object System.Text.UTF8Encoding $false))

Write-Host "[APK] 完成：$apkFileName"
Write-Host "[APK] manifest：$manifestPath"
Write-Host "[APK] SHA-256：$hash"
