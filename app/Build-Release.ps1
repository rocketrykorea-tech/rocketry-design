#requires -Version 7
# Makes the Google Play bundle (AAB) from the last full, checked build (Build-SmokeApk.ps1 -Mobile):
# without the self-test, with the store's app id, signed with this app's own upload key.
# Uploads nothing. Until the app id, source code and privacy addresses are final, the file is a draft.
param([Parameter(Mandatory)][string]$EngineJar, [Parameter(Mandatory)][string]$Jdk,
      # Confirmed by the company on 2026-12-01; cannot be changed after the first upload to Google Play.
      [string]$AppId = 'com.rocketryindustry.design',
      [string]$UploadKey = (Join-Path $PSScriptRoot 'keys/rocketry-design-upload.p12'),
      # In the published source this script is in app/, one level below the source folder.
      [string]$Output = (Join-Path $PSScriptRoot ((Split-Path $PSScriptRoot -Leaf) -eq 'app' ? '../outputs/release' : '../../outputs/release')),
      # bundletool and its libraries, as downloaded by the Android Gradle plugin.
      [string]$GradleCache = (Join-Path $env:USERPROFILE '.gradle/caches/modules-2/files-2.1'),
      [string]$BundletoolVersion = '1.18.1',
      # Only when every open decision has been made.
      [switch]$Final)
$ErrorActionPreference = 'Stop'
if ($AppId -notmatch '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$') { throw "Not an app id: $AppId" }
$build = Join-Path $PSScriptRoot 'portable-build'
$work = Join-Path $build 'release'
$program = Join-Path $build 'program.jar'
$localApk = Join-Path $build 'unsigned.apk'
$tools = Join-Path $PSScriptRoot 'sdk/android-15'
$platform = Join-Path $PSScriptRoot 'sdk/android-36/android.jar'
$java = Join-Path $Jdk 'bin/java.exe'
foreach ($needed in $program, $localApk, (Join-Path $build 'r8-rules.pro'), (Join-Path $build 'resources.zip')) {
    if (!(Test-Path -LiteralPath $needed)) { throw "Run Build-SmokeApk.ps1 -Mobile first: no $needed" }
}
$newest = Get-ChildItem (Join-Path $PSScriptRoot 'mobile'), (Join-Path $PSScriptRoot 'src'), (Join-Path $PSScriptRoot 'figure'), (Join-Path $PSScriptRoot 'l10n') -Recurse -File |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if ($newest.LastWriteTime -gt (Get-Item -LiteralPath $localApk).LastWriteTime) { throw "Changed after the checked build: $($newest.Name)" }
$company = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'mobile/CompanyPage.java') -Raw
$open = @('PRIVACY', 'SOURCE' | Where-Object { $company -notmatch "\b$_ = ""https://" })
if ($Final -and $open) { throw "Not final: no address for $($open -join ', ') in CompanyPage.java" }

if (Test-Path -LiteralPath $work) { Remove-Item -LiteralPath $work -Recurse -Force -Confirm:$false }
New-Item -ItemType Directory -Force "$work/source", "$work/classes", "$work/dex", $Output | Out-Null

# 1. The activity without its self-test.
$mode = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'mobile/BuildMode.java') -Raw
if (!$mode.Contains('SELF_TEST = true;')) { throw 'Unexpected BuildMode.java' }
$mode.Replace('SELF_TEST = true;', 'SELF_TEST = false;') | Set-Content -LiteralPath "$work/source/BuildMode.java" -Encoding utf8NoBOM
$sources = @(Get-ChildItem (Join-Path $PSScriptRoot 'mobile') -Filter '*.java' | Where-Object Name -ne 'BuildMode.java' | ForEach-Object FullName) + "$work/source/BuildMode.java"
& (Join-Path $Jdk 'bin/javac.exe') --release 17 -encoding UTF-8 -nowarn -cp "$(Join-Path $build 'classes');$EngineJar;$platform" -d "$work/classes" @sources
if ($LASTEXITCODE) { throw 'Release compilation failed' }
Copy-Item -LiteralPath $program -Destination "$work/program.jar"
$zip = [IO.Compression.ZipFile]::Open("$work/program.jar", [IO.Compression.ZipArchiveMode]::Update)
try {
    foreach ($file in Get-ChildItem "$work/classes" -Recurse -Filter '*.class') {
        $name = $file.FullName.Substring((Resolve-Path "$work/classes").Path.Length + 1).Replace('\', '/')
        $old = $zip.GetEntry($name)
        if ($old) { $old.Delete() }
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $file.FullName, $name) | Out-Null
    }
} finally { $zip.Dispose() }
# The local rules keep everything in the activity, also the self-test.
$keepAll = '-keep class rocketry.offline.DesignActivity { *; }'
$rules = Get-Content -LiteralPath (Join-Path $build 'r8-rules.pro')
if ($rules -notcontains $keepAll) { throw 'Unexpected R8 rules' }
$rules | ForEach-Object { $_ -eq $keepAll ? '-keep class rocketry.offline.DesignActivity { public <init>(); }' : $_ } | Set-Content -LiteralPath "$work/rules.pro" -Encoding utf8NoBOM
& $java -Xmx2g -cp (Join-Path $tools 'lib/d8.jar') com.android.tools.r8.R8 --release --min-api 34 --lib $platform --pg-conf "$work/rules.pro" --output "$work/dex" "$work/program.jar"
if ($LASTEXITCODE) { throw 'Release R8 compilation failed' }
foreach ($dex in Get-ChildItem "$work/dex" -Filter '*.dex') {
    $text = [Text.Encoding]::Latin1.GetString([IO.File]::ReadAllBytes($dex.FullName))
    foreach ($left in 'Lrocketry/offline/SelfTest;', 'rocketry.selftest', 'Self-test failed') {
        if ($text.Contains($left)) { throw "The self-test is still in $($dex.Name): $left" }
    }
}

# 2. Manifest and resources with the store's app id. (aapt2's rename option would leave the resources
# under the old name, and the app finds its icons by package name.)
$manifest = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'mobile/AndroidManifest.xml') -Raw
if (!$manifest.Contains('package="rocketry.design.mobile"')) { throw 'Unexpected package in the manifest' }
$manifest.Replace('package="rocketry.design.mobile"', "package=""$AppId""") | Set-Content -LiteralPath "$work/AndroidManifest.xml" -Encoding utf8NoBOM
$version = [regex]::Match($manifest, 'android:versionName="([^"]+)"').Groups[1].Value
# Compiled again with a relative path: a bundle keeps the path of every resource file, which would
# otherwise include the name of the person who built it.
Push-Location $PSScriptRoot
try {
    & (Join-Path $tools 'aapt2.exe') compile --dir 'mobile/res' -o "$work/resources.zip"
    if ($LASTEXITCODE) { throw 'Release resource compilation failed' }
} finally { Pop-Location }
& (Join-Path $tools 'aapt2.exe') link --proto-format -I $platform --manifest "$work/AndroidManifest.xml" -o "$work/resources.apk" "$work/resources.zip"
if ($LASTEXITCODE) { throw 'Release packaging failed' }

# 3. The bundle's base module. Everything else (texts, examples, motors, license) comes from the checked APK.
$module = [IO.Compression.ZipFile]::Open("$work/base.zip", [IO.Compression.ZipArchiveMode]::Create)
function Add-Entries([string]$from, [scriptblock]$target) {
    $input = [IO.Compression.ZipFile]::OpenRead($from)
    try {
        foreach ($entry in $input.Entries) {
            if ($entry.FullName.EndsWith('/')) { continue }
            $name = & $target $entry.FullName
            if (!$name) { continue }
            $in = $entry.Open()
            $out = $module.CreateEntry($name).Open()
            try { $in.CopyTo($out) } finally { $in.Dispose(); $out.Dispose() }
        }
    } finally { $input.Dispose() }
}
try {
    Add-Entries "$work/resources.apk" { param($n) $n -eq 'AndroidManifest.xml' ? 'manifest/AndroidManifest.xml' : $n }
    foreach ($dex in Get-ChildItem "$work/dex" -Filter '*.dex') {
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($module, $dex.FullName, "dex/$($dex.Name)") | Out-Null
    }
    Add-Entries $localApk { param($n) $n -match '^(AndroidManifest\.xml|resources\.arsc|res/|META-INF/|.*\.dex$)' ? $null : $n.StartsWith('assets/') ? $n : "root/$n" }
} finally { $module.Dispose() }

# 4. bundletool with the libraries its own list (POM) names, and theirs.
$jars = [ordered]@{}
$seen = @{}
function Add-Library([string]$group, [string]$name, [string]$wanted) {
    $id = "${group}:$name"
    if ($seen[$id]) { return }
    $seen[$id] = $true
    $folder = Join-Path $GradleCache "$group/$name"
    if (!(Test-Path -LiteralPath $folder)) { return }
    $versions = @(Get-ChildItem -LiteralPath $folder -Directory | Where-Object { Get-ChildItem $_.FullName -Recurse -Filter "$name-*.jar" | Where-Object Name -notmatch 'sources|javadoc' })
    $chosen = $versions | Where-Object Name -eq $wanted | Select-Object -First 1
    if (!$chosen) { $chosen = $versions | Sort-Object { [regex]::Replace($_.Name, '\d+', { param($x) $x.Value.PadLeft(6, '0') }) } -Descending | Select-Object -First 1 }
    if (!$chosen) { return }
    $jars[$id] = (Get-ChildItem $chosen.FullName -Recurse -Filter "$name-*.jar" | Where-Object Name -notmatch 'sources|javadoc' | Select-Object -First 1).FullName
    $pom = Get-ChildItem $chosen.FullName -Recurse -Filter '*.pom' | Select-Object -First 1
    if (!$pom) { return }
    foreach ($dependency in ([xml](Get-Content -LiteralPath $pom.FullName -Raw)).project.dependencies.dependency) {
        if ($dependency -and $dependency.scope -notin 'test', 'provided' -and $dependency.optional -ne 'true') {
            Add-Library $dependency.groupId $dependency.artifactId $dependency.version
        }
    }
}
Add-Library 'com.android.tools.build' 'bundletool' $BundletoolVersion
if (!$jars.Count) { throw "No bundletool in $GradleCache" }
$bundletool = $jars.Values -join ';'
$aab = Join-Path $work 'app.aab'
& $java -cp $bundletool com.android.tools.build.bundletool.BundleToolMain build-bundle "--modules=$work/base.zip" "--output=$aab"
if ($LASTEXITCODE) { throw 'bundletool failed' }

# 5. This app's own upload key; made once and never replaced. The password is never shown.
$passFile = "$UploadKey.pass"
$exists = Test-Path -LiteralPath $UploadKey
if ($exists -ne (Test-Path -LiteralPath $passFile)) { throw 'The upload key or its password file is missing; nothing was replaced' }
try {
    if ($exists) {
        $env:ROCKETRY_UPLOAD_PASSWORD = (Get-Content -LiteralPath $passFile -Raw).Trim()
    } else {
        $env:ROCKETRY_UPLOAD_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
        & (Join-Path $Jdk 'bin/keytool.exe') -genkeypair -keystore $UploadKey -storetype PKCS12 -alias upload -storepass:env ROCKETRY_UPLOAD_PASSWORD -keyalg RSA -keysize 4096 -validity 10950 -dname 'CN=Rocketry Design upload, O=ROCKETRY, C=KR' 2>$null
        if ($LASTEXITCODE) { throw 'Upload key generation failed' }
        Set-Content -LiteralPath $passFile -Value $env:ROCKETRY_UPLOAD_PASSWORD -NoNewline -Encoding ascii
        Write-Output "New upload key: $UploadKey (back up both files)"
    }
    & (Join-Path $Jdk 'bin/jarsigner.exe') -keystore $UploadKey -storetype PKCS12 -storepass:env ROCKETRY_UPLOAD_PASSWORD -sigalg SHA256withRSA -digestalg SHA-256 $aab upload | Out-Null
    if ($LASTEXITCODE) { throw 'Bundle signing failed' }
    $verified = & (Join-Path $Jdk 'bin/jarsigner.exe') -verify $aab
    if ($LASTEXITCODE -or "$verified" -notmatch 'jar verified') { throw 'Bundle signature verification failed' }
    & $java -cp $bundletool com.android.tools.build.bundletool.BundleToolMain validate "--bundle=$aab" | Out-Null
    if ($LASTEXITCODE) { throw 'Bundle validation failed' }
    $bundle = [IO.Compression.ZipFile]::OpenRead($aab)
    try {
        foreach ($file in 'LICENSE.TXT', 'THIRD_PARTY.TXT') {
            if (!$bundle.GetEntry("base/root/$file")) { throw "The bundle has no $file" }
        }
        # Nothing of this computer may be in the bundle.
        foreach ($entry in $bundle.Entries) {
            $memory = [IO.MemoryStream]::new()
            $in = $entry.Open()
            try { $in.CopyTo($memory) } finally { $in.Dispose() }
            $text = [Text.Encoding]::Latin1.GetString($memory.ToArray())
            if ($text -match '(?i)[A-Z]:[\\/]+Users[\\/]+' -or $text.Contains($PSScriptRoot) -or $text.Contains($PSScriptRoot.Replace('\', '/')) -or
                    ($env:USERNAME.Length -ge 4 -and $text -match ('(?i)[\\/]' + [regex]::Escape($env:USERNAME) + '[\\/]'))) {
                throw "A path of this computer is in $($entry.FullName)"
            }
        }
    } finally { $bundle.Dispose() }
    # One installable APK made from the bundle, for testing only.
    & $java -cp $bundletool com.android.tools.build.bundletool.BundleToolMain build-apks "--bundle=$aab" "--output=$work/test.apks" --mode=universal --overwrite "--aapt2=$(Join-Path $tools 'aapt2.exe')" "--ks=$UploadKey" "--ks-pass=file:$passFile" --ks-key-alias=upload | Out-Null
    if ($LASTEXITCODE) { throw 'Test APK failed' }
    $apks = [IO.Compression.ZipFile]::OpenRead("$work/test.apks")
    try { [IO.Compression.ZipFileExtensions]::ExtractToFile($apks.GetEntry('universal.apk'), "$work/test.apk", $true) } finally { $apks.Dispose() }
} finally {
    Remove-Item Env:ROCKETRY_UPLOAD_PASSWORD -ErrorAction SilentlyContinue
}
$result = Join-Path $Output "Rocketry-Design-$version$($Final ? '' : '-draft').aab"
Copy-Item -LiteralPath $aab -Destination $result -Force
Write-Output "PASS: $AppId $version, no self-test: $((Resolve-Path $result).Path)"
if ($open) { Write-Output "DRAFT: no address yet for $($open -join ', ')" }
