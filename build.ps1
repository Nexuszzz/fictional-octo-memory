param([switch]$Test)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
if (Test-Path 'C:\Program Files\Eclipse Adoptium\jdk-21.0.10.7-hotspot') {
    $env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.10.7-hotspot'
    $env:Path = "$env:JAVA_HOME\bin;$env:Path"
}
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not (Test-Path -LiteralPath (Join-Path $sdk 'platforms\android-35\android.jar'))) {
    throw 'Android SDK Platform 35 diperlukan.'
}
[IO.File]::WriteAllText((Join-Path $PSScriptRoot 'local.properties'), 'sdk.dir=' + $sdk.Replace('\', '/') + "`n")

if ($Test) {
    Write-Host '=== 1/3: Moontopia (Neo 1) JS & Java protocol tests ==='
    Push-Location (Join-Path $PSScriptRoot 'neo')
    try {
        & node --test tests/input.test.cjs tests/camera.test.cjs
        if ($LASTEXITCODE -ne 0) { throw 'Tes JS Moontopia gagal' }
        $neoClasses = Join-Path $PSScriptRoot 'neo\build\offline-test-classes'
        New-Item -ItemType Directory -Path $neoClasses -Force | Out-Null
        $neoJava = Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'neo\src\main\java\id\zekken\moontopia\core') -Filter '*.java' | ForEach-Object FullName
        $neoTestFiles = Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'neo\tests') -Filter '*Tests.java' | ForEach-Object FullName
        & javac -encoding UTF-8 -d $neoClasses @neoJava @neoTestFiles
        if ($LASTEXITCODE -ne 0) { throw 'Kompilasi tes Java Moontopia gagal' }
        foreach ($suite in @(
            'RcN3AnalyzerTests',
            'MoontopiaFixTests',
            'CoreTests',
            'AuditTests',
            'NegotiationTests',
            'TransportCaptureTests',
            'WlmRoutingTests',
            'WlmStatusStartTests',
            'SessionStartupTests',
            'BleRegistrationTests',
            'BleApprovalTests',
            'BleTwoBytePairingTests',
            'TelemetryStatusTests',
            'VideoOrderTests',
            'OpenLoopAndGamepadTests',
            'BleTransferTests',
            'SafetyRegressionTests',
            'WireProtocolFixTests',
            'BackgroundQueueTests',
            'ProtocolPriorityTests',
            'SkyskoStabilityTests',
            'VideoRecoveryLoopbackTests',
            'VideoRecoveryTests',
            'PersonPipelineTests'
        )) {
            & java -ea -cp $neoClasses $suite
            if ($LASTEXITCODE -ne 0) { throw "Tes Moontopia $suite gagal" }
        }
    } finally {
        Pop-Location
    }

    Write-Host '=== 2/3: Tello 1.15.2, camera sharing & Hub JUnit tests ==='
    & (Join-Path $PSScriptRoot 'gradlew.bat') --console=plain :share:testDebugUnitTest :tello:testDebugUnitTest :app:testDebugUnitTest
    if ($LASTEXITCODE -ne 0) { throw 'Tes JUnit Tello / Hub gagal' }
}

Write-Host '=== 3/3: Assemble SKOM DRONE 2.0.0 APKs ==='
& (Join-Path $PSScriptRoot 'gradlew.bat') --console=plain :app:assembleDebug
if ($LASTEXITCODE -ne 0) { throw 'Build Android SKOM DRONE Hub gagal' }

$outDir = Join-Path $PSScriptRoot 'dist'
New-Item -ItemType Directory -Path $outDir -Force | Out-Null
$armSrc = Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-arm64-v8a-debug.apk'
$uniSrc = Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-universal-debug.apk'
$armDst = Join-Path $outDir 'SKOM-DRONE-2.0.1-arm64-debug.apk'
$uniDst = Join-Path $outDir 'SKOM-DRONE-2.0.1-universal-debug.apk'
Copy-Item -LiteralPath $armSrc -Destination $armDst -Force
Copy-Item -LiteralPath $uniSrc -Destination $uniDst -Force

$armHash = (Get-FileHash -LiteralPath $armDst -Algorithm SHA256).Hash
$uniHash = (Get-FileHash -LiteralPath $uniDst -Algorithm SHA256).Hash
Write-Output "APK ARM64:     dist/SKOM-DRONE-2.0.1-arm64-debug.apk"
Write-Output "SHA256 ARM64:  $armHash"
Write-Output "APK UNIVERSAL: dist/SKOM-DRONE-2.0.1-universal-debug.apk"
Write-Output "SHA256 UNIV:   $uniHash"
