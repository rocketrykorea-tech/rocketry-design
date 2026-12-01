param([Parameter(Mandatory)][string]$Core, [Parameter(Mandatory)][string]$EngineJar,
      [Parameter(Mandatory)][string]$Jdk, [string]$Ork,
      # The engine was made by Build-Engine.ps1 (see Verify-Portable.ps1).
      [switch]$BuiltEngine,
      [string]$Runtime = $Jdk, [switch]$Mobile,
      # Optional persistent local key (e.g. work/android/keys/rocketry-local.p12) so later builds can update an installed app.
      [string]$KeyStore,
      # Desktop swing sources for the design view; default: next to -Core (see Verify-Portable.ps1).
      [string]$Swing)
$ErrorActionPreference = 'Stop'
$EngineJar = (Resolve-Path -LiteralPath $EngineJar).Path
if ($Ork) { $Ork = (Resolve-Path -LiteralPath $Ork).Path } elseif (!$BuiltEngine -or !$Mobile) { throw '-Ork is needed, except with -Mobile -BuiltEngine' }
& (Join-Path $PSScriptRoot 'Verify-Portable.ps1') -Core $Core -EngineJar $EngineJar -Jdk $Jdk -Ork $Ork -Runtime $Runtime -Swing $Swing -BuiltEngine:$BuiltEngine
$platformVersion = if ($Mobile) { 36 } else { 35 }
$platform = Join-Path $PSScriptRoot "sdk/android-$platformVersion/android.jar"
$activity = if ($Mobile) { @(Get-ChildItem (Join-Path $PSScriptRoot 'mobile') -Filter '*.java' | Select-Object -ExpandProperty FullName) } else { @(Join-Path $PSScriptRoot 'portable/SmokeActivity.java') }
$manifestPath = if ($Mobile) { 'mobile/AndroidManifest.xml' } else { 'portable/AndroidManifest.xml' }
$tools = Join-Path $PSScriptRoot 'sdk/android-15'
$build = Join-Path $PSScriptRoot 'portable-build'
$classes = Join-Path $build 'classes'
& (Join-Path $Jdk 'bin/javac.exe') --release 17 -encoding UTF-8 -cp "$classes;$EngineJar;$platform" -d $classes @activity
if ($LASTEXITCODE) { throw 'Android activity compilation failed' }

function Copy-ZipEntry($sourceEntry, $destination, [string]$name) {
    $target = $destination.CreateEntry($name)
    $from = $sourceEntry.Open()
    $to = $target.Open()
    try { $from.CopyTo($to) } finally { $from.Dispose(); $to.Dispose() }
}
# Android reads .properties only as UTF-8; one engine translation (German) is ISO-8859-1.
function Copy-TextEntry($sourceEntry, $destination, [string]$name) {
    $memory = [IO.MemoryStream]::new()
    $from = $sourceEntry.Open()
    try { $from.CopyTo($memory) } finally { $from.Dispose() }
    $bytes = $memory.ToArray()
    try { $text = [Text.UTF8Encoding]::new($false, $true).GetString($bytes) }
    catch [Text.DecoderFallbackException] { $text = [Text.Encoding]::Latin1.GetString($bytes) }
    $to = $destination.CreateEntry($name).Open()
    try { $to.Write([Text.UTF8Encoding]::new($false).GetBytes($text)) } finally { $to.Dispose() }
}
function Add-ZipFile($destination, [string]$path, [string]$name) {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($destination, $path, $name) | Out-Null
}

$staged = Join-Path $build 'program.jar'
$source = [IO.Compression.ZipFile]::OpenRead($EngineJar)
try {
    $stream = [IO.File]::Create($staged)
    try {
        $zip = [IO.Compression.ZipArchive]::new($stream, [IO.Compression.ZipArchiveMode]::Create)
        try {
            foreach ($entry in $source.Entries) {
                if ($entry.FullName -notmatch '\.class$' -or $entry.FullName -match '^(META-INF/|module-info\.class$|info/openrocket/swing/|ch/qos/logback/)') { continue }
                if (Test-Path -LiteralPath (Join-Path $classes $entry.FullName)) { continue }
                Copy-ZipEntry $entry $zip $entry.FullName
            }
            foreach ($file in Get-ChildItem (Join-Path $classes info),(Join-Path $classes rocketry) -Recurse -Filter '*.class') {
                if ($Mobile -and $file.Name -like 'SmokeActivity*.class') { continue }
                if (!$Mobile -and ($file.Name -like 'DesignActivity*.class' -or $file.Name -like 'RocketView*.class' -or $file.Name -like 'MotorPicker*.class' -or $file.Name -like 'PlotView*.class' -or $file.Name -like 'CompanyPage*.class' -or $file.Name -like 'ExamplesScreen*.class' -or $file.Name -like 'FinEditor*.class' -or $file.Name -like 'BuildMode*.class' -or $file.Name -like 'Ui*.class')) { continue }
                Add-ZipFile $zip $file.FullName $file.FullName.Substring($classes.Length + 1).Replace('\','/')
            }
        } finally { $zip.Dispose() }
    } finally { $stream.Dispose() }

    $dex = Join-Path $build 'dex'
    New-Item -ItemType Directory -Force $dex | Out-Null
    $java = Join-Path $Jdk 'bin/java.exe'
    $rules = Join-Path $build 'r8-rules.pro'
    Get-Content (Join-Path $PSScriptRoot 'portable/r8.pro') | Set-Content -Encoding utf8NoBOM $rules
    if ($Mobile) { Add-Content -LiteralPath $rules '-keep class rocketry.offline.DesignActivity { *; }' }
    $importer = Join-Path $Core 'file/openrocket/importt'
    foreach ($file in Get-ChildItem -LiteralPath $importer -Filter '*.java') {
        $text = Get-Content -LiteralPath $file.FullName -Raw
        foreach ($match in [regex]::Matches($text, 'Reflection\.findMethod\(\s*(\w+)\.class,\s*"(\w+)"')) {
            $type = $match.Groups[1].Value
            $member = $match.Groups[2].Value
            Add-Content -LiteralPath $rules "-keepclassmembers class info.openrocket.core.rocketcomponent.$type { *** $member(...); }"
        }
    }
    & $java -Xmx2g -cp (Join-Path $tools 'lib/d8.jar') com.android.tools.r8.R8 --release --min-api 34 --lib $platform --pg-conf $rules --output $dex $staged
    if ($LASTEXITCODE) { throw 'Android engine R8 compilation failed' }

    $manifest = Join-Path $PSScriptRoot $manifestPath
    $unsigned = Join-Path $build 'unsigned.apk'
    $resources = @()
    if ($Mobile) {
        # Theme, app icon and vector icons (the icons are written by mobile/Make-Icons.ps1).
        $resources = @(Join-Path $build 'resources.zip')
        & (Join-Path $tools 'aapt2.exe') compile --dir (Join-Path $PSScriptRoot 'mobile/res') -o $resources[0]
        if ($LASTEXITCODE) { throw 'Resource compilation failed' }
    }
    & (Join-Path $tools 'aapt2.exe') link -I $platform --manifest $manifest -o $unsigned @resources
    if ($LASTEXITCODE) { throw 'Manifest packaging failed' }
    $apk = [IO.Compression.ZipFile]::Open($unsigned, [IO.Compression.ZipArchiveMode]::Update)
    try {
        foreach ($file in Get-ChildItem $dex -Filter 'classes*.dex') { Add-ZipFile $apk $file.FullName $file.Name }
        foreach ($entry in $source.Entries) {
            if ($entry.FullName -match '^(l10n/.+\.properties|build\.properties)$') {
                if ($entry.FullName -like '*.properties') { Copy-TextEntry $entry $apk $entry.FullName }
                else { Copy-ZipEntry $entry $apk $entry.FullName }
            }
        }
        Copy-ZipEntry ($source.GetEntry('datafiles/thrustcurves/thrustcurves.ser')) $apk 'assets/thrustcurves.ser'
        Add-ZipFile $apk (Join-Path $PSScriptRoot 'l10n/texts.tsv') 'l10n/texts.tsv'
        # Shown in the app; they must be distributed with it. (The engine JAR does not contain the GPL text.)
        foreach ($license in @{ 'LICENSE.TXT' = 'GNU GENERAL PUBLIC LICENSE'; 'THIRD_PARTY.TXT' = 'Apache License' }.GetEnumerator()) {
            $path = Join-Path $PSScriptRoot "licenses/$($license.Key)"
            $terms = Get-Content -LiteralPath $path -Raw
            if (!$terms.Contains($license.Value) -or !$terms.Contains('END OF TERMS AND CONDITIONS')) { throw "Incomplete license $path" }
            Add-ZipFile $apk $path $license.Key
        }
        # OpenRocket's own examples that the app shows (Builder.EXAMPLES).
        foreach ($example in 'A simple model rocket','Tube fin rocket','3D printable nose cone and fins','Clustered motors','Pods--airframes and winglets',
                'Base drag hack (short-wide)','Chute release','Dual parachute deployment','Airstart timing') {
            foreach ($folder in 'examples','examples-ko') {
                Copy-ZipEntry ($source.GetEntry("datafiles/$folder/$example.ork")) $apk "datafiles/$folder/$example.ork"
            }
        }
        if (!$Mobile) { Add-ZipFile $apk $Ork 'assets/reference.ork' }
    } finally { $apk.Dispose() }
    $aligned = Join-Path $build 'aligned.apk'
    & (Join-Path $tools 'zipalign.exe') -f 4 $unsigned $aligned
    if ($LASTEXITCODE) { throw 'APK alignment failed' }

    $persistent = [bool]$KeyStore
    $key = if ($persistent) { [IO.Path]::GetFullPath($KeyStore) } else { Join-Path $build 'debug.p12' }
    $passFile = "$key.pass"
    try {
        if ($persistent -and (Test-Path -LiteralPath $key)) {
            if (!(Test-Path -LiteralPath $passFile)) { throw "Missing password file $passFile" }
            $env:ROCKETRY_EPHEMERAL_APK_PASSWORD = (Get-Content -LiteralPath $passFile -Raw).Trim()
        } else {
            $env:ROCKETRY_EPHEMERAL_APK_PASSWORD = [Guid]::NewGuid().ToString('N')
            if (Test-Path -LiteralPath $key) { Remove-Item -LiteralPath $key }
            New-Item -ItemType Directory -Force (Split-Path $key) | Out-Null
            $validity = if ($persistent) { 10000 } else { 30 }
            & (Join-Path $Jdk 'bin/keytool.exe') -genkeypair -keystore $key -storetype PKCS12 -alias smoke -storepass:env ROCKETRY_EPHEMERAL_APK_PASSWORD -keyalg RSA -keysize 2048 -validity $validity -dname 'CN=Rocketry local smoke test'
            if ($LASTEXITCODE) { throw 'Local signing key generation failed' }
            if ($persistent) { Set-Content -LiteralPath $passFile -Value $env:ROCKETRY_EPHEMERAL_APK_PASSWORD -NoNewline -Encoding ascii }
        }
        $signer = Join-Path $tools 'lib/apksigner.jar'
        $apkName = if ($Mobile) { 'rocketry-v1-local.apk' } else { 'rocketry-smoke.apk' }
        $signed = Join-Path $build $apkName
        & $java -jar $signer sign --ks $key --ks-pass env:ROCKETRY_EPHEMERAL_APK_PASSWORD --out $signed $aligned
        if ($LASTEXITCODE) { throw 'APK signing failed' }
        & $java -jar $signer verify $signed
        if ($LASTEXITCODE) { throw 'APK signature verification failed' }
        Write-Output "PASS: local APK at $signed"
    } finally {
        Remove-Item Env:ROCKETRY_EPHEMERAL_APK_PASSWORD -ErrorAction SilentlyContinue
        if (!$persistent -and (Test-Path -LiteralPath $key)) { Remove-Item -LiteralPath $key }
    }
} finally { $source.Dispose() }



