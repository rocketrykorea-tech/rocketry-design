#requires -Version 7
# Builds the engine JAR from OpenRocket's core source, for Build-SmokeApk.ps1 -BuiltEngine.
# -Core      : .../engine/core (the folder that holds src/main)
# -Libraries : a folder with the JARs of core's dependencies (see README.md), or one JAR with their classes
param([Parameter(Mandatory)][string]$Core, [Parameter(Mandatory)][string]$Libraries,
      [Parameter(Mandatory)][string]$Jdk, [Parameter(Mandatory)][string]$Output)
$ErrorActionPreference = 'Stop'
$Output = [IO.Path]::GetFullPath($Output, $PWD.Path) # .NET does not follow PowerShell's current folder
$java = Join-Path $Core 'src/main/java'
$resources = Join-Path $Core 'src/main/resources'
foreach ($folder in $java, $resources) { if (!(Test-Path -LiteralPath $folder)) { throw "Not found: $folder" } }
$jars = @(if (Test-Path -LiteralPath $Libraries -PathType Leaf) { (Resolve-Path -LiteralPath $Libraries).Path }
    else { Get-ChildItem -LiteralPath $Libraries -Filter '*.jar' | Where-Object Name -notmatch '-(sources|javadoc)\.jar$' | ForEach-Object FullName })
if (!$jars) { throw "No JAR files in $Libraries" }

$work = Join-Path ([IO.Path]::GetTempPath()) "rocketry-engine-$([Guid]::NewGuid().ToString('N'))"
New-Item -ItemType Directory -Force "$work/java", "$work/classes", (Split-Path $Output) | Out-Null
try {
    # javac cannot read non-ASCII paths in a file list, so it gets short relative names.
    # module-info.java has no code and would need every library as a named module.
    Copy-Item -Path (Join-Path $java '*') -Destination "$work/java" -Recurse
    $list = Get-ChildItem "$work/java" -Recurse -Filter '*.java' | Where-Object Name -ne 'module-info.java' |
        ForEach-Object { '"' + $_.FullName.Substring("$work/java".Length + 1).Replace('\', '/') + '"' }
    Set-Content -LiteralPath "$work/sources.txt" -Value $list -Encoding utf8NoBOM
    Push-Location "$work/java"
    try {
        & (Join-Path $Jdk 'bin/javac.exe') -encoding UTF-8 -g -nowarn -proc:none -cp ($jars -join ';') -d "$work/classes" '@../sources.txt'
        if ($LASTEXITCODE) { throw 'Engine compilation failed' }
    } finally { Pop-Location }

    if (Test-Path -LiteralPath $Output) { Remove-Item -LiteralPath $Output -Confirm:$false }
    $seen = [Collections.Generic.HashSet[string]]::new()
    $zip = [IO.Compression.ZipFile]::Open($Output, [IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($root in "$work/classes", $resources) {
            $base = (Resolve-Path -LiteralPath $root).Path
            foreach ($file in Get-ChildItem -LiteralPath $base -Recurse -File) {
                $name = $file.FullName.Substring($base.Length + 1).Replace('\', '/')
                if ($seen.Add($name)) { [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $file.FullName, $name) | Out-Null }
            }
        }
        $own = $seen.Count
        # The libraries' classes; R8 later removes everything that the app does not use.
        foreach ($jar in $jars) {
            $source = [IO.Compression.ZipFile]::OpenRead($jar)
            try {
                foreach ($entry in $source.Entries) {
                    if ($entry.FullName -notmatch '\.class$' -or $entry.FullName -match '^META-INF/|(^|/)module-info\.class$' -or !$seen.Add($entry.FullName)) { continue }
                    $in = $entry.Open()
                    $out = $zip.CreateEntry($entry.FullName).Open()
                    try { $in.CopyTo($out) } finally { $in.Dispose(); $out.Dispose() }
                }
            } finally { $source.Dispose() }
        }
    } finally { $zip.Dispose() }
    Write-Output "PASS: engine with $($list.Count) source files, $own own entries: $((Resolve-Path -LiteralPath $Output).Path)"
} finally {
    Remove-Item -LiteralPath $work -Recurse -Force -Confirm:$false -ErrorAction SilentlyContinue
}
