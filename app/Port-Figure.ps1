param([Parameter(Mandatory)][string]$Swing, [Parameter(Mandatory)][string]$Output)
# Copies the desktop OpenRocket figure shapes (swing/gui/rocketfigure) and swaps java.awt geometry
# for the rocketry.geom stand-ins so the unchanged drawing logic runs on Android.
# -Swing  : .../openrocket/swing/src/main/java/info/openrocket/swing
# -Output : folder that receives the generated .java files (package rocketry.figure.shapes)
$ErrorActionPreference = 'Stop'
$source = Join-Path $Swing 'gui/rocketfigure'
if (!(Test-Path -LiteralPath (Join-Path $source 'RocketComponentShapes.java'))) {
    throw "Desktop figure sources not found under $source"
}
if (Test-Path -LiteralPath $Output) { Remove-Item -LiteralPath $Output -Recurse -Force }
New-Item -ItemType Directory -Force $Output | Out-Null
$allowed = 'Shape','Path2D','Rectangle2D','Ellipse2D','RoundRectangle2D','Arc2D','Line2D','Point2D','AffineTransform'
$files = @()
foreach ($file in Get-ChildItem -LiteralPath $source -Filter '*.java') {
    # The provider uses ServiceLoader; rocketry.figure.ShapeRegistry replaces it with a fixed list.
    if ($file.Name -eq 'RocketComponentShapeProvider.java') { continue }
    $src = Get-Content -LiteralPath $file.FullName -Raw -Encoding utf8
    $src = $src.Replace('package info.openrocket.swing.gui.rocketfigure;', 'package rocketry.figure.shapes;')
    $src = [regex]::Replace($src, '(?m)^import java\.awt\.(?:geom\.)?(\w+);', {
        param($m)
        $name = $m.Groups[1].Value
        if ($allowed -notcontains $name) { throw "Unsupported AWT type $name in $($file.Name)" }
        "import rocketry.geom.$name;"
    })
    if ($src -match 'java\.awt|javax\.swing|info\.openrocket\.swing') {
        throw "Desktop-only reference left in $($file.Name)"
    }
    $target = Join-Path $Output $file.Name
    $src | Set-Content -LiteralPath $target -Encoding utf8NoBOM
    $files += $target
}
if ($files.Count -lt 16) { throw "Expected the 17 desktop figure classes, found $($files.Count + 1)" }
$files
