[CmdletBinding()]
param([switch]$ChecksAlreadyPassed)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $projectRoot
try {
    if (-not $ChecksAlreadyPassed) {
        & .\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
        if ($LASTEXITCODE -ne 0) { throw 'Build or verification failed.' }
    }
    $metadata = Get-Content -LiteralPath 'app\build\outputs\apk\release\output-metadata.json' -Raw | ConvertFrom-Json
    $version = $metadata.elements[0].versionName
    if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Expected a semantic release version.' }
    $unsigned = Join-Path $projectRoot ('app\build\outputs\apk\release\' + $metadata.elements[0].outputFile)
    if (-not (Test-Path -LiteralPath $unsigned)) { throw 'Missing unsigned release APK.' }
    $privateRoot = Join-Path $projectRoot '.private'
    New-Item -ItemType Directory -Path $privateRoot -Force | Out-Null
    $principal = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
    & icacls.exe $privateRoot /inheritance:r /grant:r "${principal}:(OI)(CI)F" 'SYSTEM:(OI)(CI)F' | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Could not protect the signing directory.' }
    $keystore = Join-Path $privateRoot 'rail-viewer-release.p12'
    $passwordFile = Join-Path $privateRoot 'signing-password.dpapi'
    if ((Test-Path -LiteralPath $keystore) -and -not (Test-Path -LiteralPath $passwordFile)) { throw 'Signing key password is missing. Do not replace the key.' }
    if (-not (Test-Path -LiteralPath $passwordFile)) {
        $randomBytes = New-Object byte[] 48
        [System.Security.Cryptography.RandomNumberGenerator]::Fill($randomBytes)
        $secure = ConvertTo-SecureString ([Convert]::ToBase64String($randomBytes)) -AsPlainText -Force
        $secure | ConvertFrom-SecureString | Set-Content -LiteralPath $passwordFile
    }
    $securePassword = (Get-Content -LiteralPath $passwordFile -Raw).Trim() | ConvertTo-SecureString
    $env:RAIL_SIGNING_PASSWORD = [System.Net.NetworkCredential]::new('', $securePassword).Password
    if (-not (Test-Path -LiteralPath $keystore)) {
        & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -keystore $keystore -storetype PKCS12 -alias railviewer -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Rail Viewer Android' -storepass:env RAIL_SIGNING_PASSWORD -keypass:env RAIL_SIGNING_PASSWORD
        if ($LASTEXITCODE -ne 0) { throw 'Signing key generation failed.' }
    }
    $sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
    $buildTools = Join-Path $sdkRoot 'build-tools\36.0.0'
    $dist = Join-Path $projectRoot 'dist'
    New-Item -ItemType Directory -Path $dist -Force | Out-Null
    $name = "Rail Viewer Android v$version.apk"
    $target = Join-Path $dist $name
    $temporary = Join-Path $dist ('.signing-' + [guid]::NewGuid().ToString('N') + '.apk')
    try {
        & "$buildTools\apksigner.bat" sign --ks $keystore --ks-key-alias railviewer --ks-pass env:RAIL_SIGNING_PASSWORD --key-pass env:RAIL_SIGNING_PASSWORD --v4-signing-enabled false --out $temporary $unsigned
        if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }
        & "$buildTools\apksigner.bat" verify --verbose $temporary
        if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
        & "$buildTools\zipalign.exe" -c -P 16 4 $temporary
        if ($LASTEXITCODE -ne 0) { throw 'APK alignment verification failed.' }
        $hash = (Get-FileHash -LiteralPath $temporary -Algorithm SHA256).Hash
        if (Test-Path -LiteralPath $target) {
            if ((Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash -ne $hash) { throw "Release conflict: $name already exists with different contents." }
        } else {
            [System.IO.File]::Move($temporary, $target)
        }
        if ((Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash -ne $hash) { throw 'Final package hash mismatch.' }
        Write-Output "PACKAGE=$target"
        Write-Output "SHA256=$hash"
    } finally {
        if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary }
    }
} finally {
    Remove-Item Env:RAIL_SIGNING_PASSWORD -ErrorAction SilentlyContinue
    Pop-Location
}
