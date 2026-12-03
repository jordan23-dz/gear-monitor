# 불법어구 모니터링 — Android Studio 없이 APK 만들기
# APK_만들기.bat 에서 실행됩니다. 처음 한 번은 도구를 내려받느라 10~30분 걸립니다(약 1.5GB).
# 모든 도구와 서명 키는 C:\GearMonitorBuild 에 저장되어 다음부터는 몇 분 안에 끝납니다.

# 외부 프로그램(gradle 등)이 경고를 내도 멈추지 않도록 Continue, 대신 단계마다 결과를 직접 확인
$ErrorActionPreference = "Continue"
$ProgressPreference = "SilentlyContinue"   # 다운로드 진행 표시를 끄면 훨씬 빠름
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Base    = "C:\GearMonitorBuild"            # 영문 경로(한글 경로면 안드로이드 빌드가 실패함)
$Src     = Join-Path $Base "src"
$JdkDir  = Join-Path $Base "jdk"
$SdkDir  = Join-Path $Base "sdk"
$KeyFile = Join-Path $Base "gearmonitor-key.jks"
$KeyPass = Join-Path $Base "gearmonitor-key-password.txt"
$Project = Split-Path -Parent $PSScriptRoot  # gear_android 폴더

$JdkUrl  = "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk"
$SdkUrl  = "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip"

function Step($n, $msg) { Write-Host ""; Write-Host "=== $n $msg ===" -ForegroundColor Cyan }
function Fail($msg) {
    Write-Host ""
    Write-Host "실패: $msg" -ForegroundColor Red
    Write-Host "위 내용을 그대로 복사해 보내 주시면 해결해 드립니다." -ForegroundColor Yellow
    exit 1
}
function Download($url, $out) {
    try { Invoke-WebRequest -Uri $url -OutFile $out -UseBasicParsing -ErrorAction Stop }
    catch { Fail "내려받기 실패: $url`n$($_.Exception.Message)`n→ 인터넷 연결이나 기관 방화벽(프록시)을 확인하세요." }
}

try {
    New-Item -ItemType Directory -Force -Path $Base -ErrorAction Stop | Out-Null

    # 1. 소스 복사(한글·OneDrive 경로 문제 피하기)
    Step "1/6" "소스를 $Src 로 복사"
    robocopy $Project $Src /MIR /XD build .gradle .idea /XF local.properties /NFL /NDL /NJH /NJS /NP | Out-Null
    if ($LASTEXITCODE -ge 8) { Fail "소스 복사 실패(robocopy 코드 $LASTEXITCODE)" }

    # 2. Java(JDK 17)
    Step "2/6" "Java(JDK 17) 준비"
    $java = Get-ChildItem -Path $JdkDir -Recurse -Filter java.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $java) {
        Write-Host "Java를 내려받습니다(약 190MB)..."
        $zip = Join-Path $Base "jdk.zip"
        Download $JdkUrl $zip
        Remove-Item -Recurse -Force $JdkDir -ErrorAction SilentlyContinue
        Expand-Archive -Path $zip -DestinationPath $JdkDir -Force -ErrorAction Stop
        Remove-Item $zip
        $java = Get-ChildItem -Path $JdkDir -Recurse -Filter java.exe | Select-Object -First 1
        if (-not $java) { Fail "Java 압축을 풀었지만 java.exe를 찾지 못했습니다." }
    }
    $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $java.FullName)
    $env:Path = (Join-Path $env:JAVA_HOME "bin") + ";" + $env:Path
    Write-Host "Java: $env:JAVA_HOME"

    # 3. 안드로이드 SDK 명령줄 도구
    Step "3/6" "안드로이드 SDK 준비"
    $sdkmanager = Join-Path $SdkDir "cmdline-tools\latest\bin\sdkmanager.bat"
    if (-not (Test-Path $sdkmanager)) {
        Write-Host "안드로이드 명령줄 도구를 내려받습니다(약 150MB)..."
        $zip = Join-Path $Base "cmdline-tools.zip"
        Download $SdkUrl $zip
        $tmp = Join-Path $Base "cmdline-tmp"
        Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
        Expand-Archive -Path $zip -DestinationPath $tmp -Force -ErrorAction Stop
        New-Item -ItemType Directory -Force -Path (Join-Path $SdkDir "cmdline-tools") | Out-Null
        Remove-Item -Recurse -Force (Join-Path $SdkDir "cmdline-tools\latest") -ErrorAction SilentlyContinue
        Move-Item (Join-Path $tmp "cmdline-tools") (Join-Path $SdkDir "cmdline-tools\latest") -ErrorAction Stop
        Remove-Item -Recurse -Force $tmp, $zip
    }
    $env:ANDROID_HOME = $SdkDir
    $env:ANDROID_SDK_ROOT = $SdkDir
    $env:ANDROID_USER_HOME = Join-Path $Base "android-home"
    $env:GRADLE_USER_HOME = Join-Path $Base "gradle-home"   # 사용자 폴더 이름이 한글이어도 안전하게

    if (-not (Test-Path (Join-Path $SdkDir "platforms\android-35"))) {
        Write-Host "라이선스 동의 후 안드로이드 35 플랫폼·빌드 도구를 내려받습니다(약 300MB)..."
        ("y`n" * 40) | & $sdkmanager --sdk_root=$SdkDir --licenses | Out-Null
        & $sdkmanager --sdk_root=$SdkDir "platforms;android-35" "build-tools;35.0.0" "platform-tools"
        if ($LASTEXITCODE -ne 0) { Fail "SDK 구성요소 설치 실패" }
    }
    Set-Content -Path (Join-Path $Src "local.properties") -Value ("sdk.dir=" + ($SdkDir -replace '\\', '/')) -Encoding ASCII

    # 4. 서명 키(처음 한 번 만들고 계속 재사용)
    Step "4/6" "앱 서명 키 확인"
    if (-not (Test-Path $KeyFile)) {
        $chars = (48..57) + (65..90) + (97..122)
        $pw = -join ($chars | Get-Random -Count 24 | ForEach-Object { [char]$_ })
        & (Join-Path $env:JAVA_HOME "bin\keytool.exe") -genkeypair -keystore $KeyFile -alias gearmonitor -keyalg RSA -keysize 2048 `
            -validity 36500 -storepass $pw -keypass $pw -dname "CN=GearMonitor, O=Illegal Fishing Gear Monitoring, C=KR"
        if ($LASTEXITCODE -ne 0) { Fail "서명 키 만들기 실패" }
        Set-Content -Path $KeyPass -Value $pw -Encoding ASCII
        Write-Host ""
        Write-Host "새 서명 키를 만들었습니다: $KeyFile" -ForegroundColor Yellow
        Write-Host "이 키 파일과 $KeyPass 를 USB 등 안전한 곳에 꼭 백업하세요." -ForegroundColor Yellow
        Write-Host "잃어버리면 이미 설치된 앱을 업데이트할 수 없습니다(지우고 새로 설치 → 휴대폰 자료 사라짐)." -ForegroundColor Yellow
    }
    $env:GEAR_KEYSTORE = $KeyFile
    $env:GEAR_KEYSTORE_PASS = (Get-Content $KeyPass -Raw).Trim()

    # 5. 빌드
    Step "5/6" "APK 빌드(처음에는 Gradle을 내려받느라 오래 걸립니다)"
    Push-Location $Src
    & .\gradlew.bat assembleRelease --no-daemon
    $code = $LASTEXITCODE
    Pop-Location
    if ($code -ne 0) { Fail "빌드 실패(위쪽 'What went wrong' 부분을 확인하세요)" }

    # 6. 결과 복사
    Step "6/6" "완료"
    $apk = Join-Path $Src "app\build\outputs\apk\release\app-release.apk"
    if (-not (Test-Path $apk)) { Fail "APK 파일을 찾지 못했습니다: $apk" }
    $ver = (Select-String -Path (Join-Path $Src "app\build.gradle") -Pattern 'versionName "([^"]+)"').Matches[0].Groups[1].Value
    $out = Join-Path $Project ("불법어구모니터링_v" + $ver + ".apk")
    Copy-Item $apk $out -Force -ErrorAction Stop
    Write-Host ""
    Write-Host "APK를 만들었습니다: $out" -ForegroundColor Green
    Write-Host "이 파일을 휴대폰으로 옮겨(카카오톡 나에게 보내기·USB 등) 열면 설치됩니다."
    Write-Host "처음 설치 때 '출처를 알 수 없는 앱 설치 허용'을 한 번 켜야 합니다."
    Start-Process explorer.exe "/select,`"$out`""
}
catch {
    Fail $_.Exception.Message
}
