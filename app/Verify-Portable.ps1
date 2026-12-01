param([Parameter(Mandatory)][string]$Core, [Parameter(Mandatory)][string]$EngineJar,
      [Parameter(Mandatory)][string]$Jdk,
      # A reference design with known results; not needed with -BuiltEngine.
      [string]$Ork,
      # The engine was made by Build-Engine.ps1: checked by the self-test instead of its file hash. The
      # reference design and the comparison with the desktop's drawing classes are skipped.
      [switch]$BuiltEngine,
      [string]$Runtime = $Jdk,
      # Desktop swing sources (.../openrocket/swing/src/main/java/info/openrocket/swing); default: next to -Core.
      [string]$Swing)
$ErrorActionPreference = 'Stop'
if (!$BuiltEngine -and !$Ork) { throw 'The v11.1 engine also needs -Ork' }
if (!$Swing) { $Swing = Join-Path $Core '..\..\..\..\..\..\..\swing\src\main\java\info\openrocket\swing' }
$expectedJar = 'A231FC93FF9D8E618841833E4F5A4AC5D9E1FFC3C6B4272B1871036663F3F7EF'
if (!$BuiltEngine -and (Get-FileHash -LiteralPath $EngineJar).Hash -ne $expectedJar) {
    throw 'Expected the verified v11.1 OpenRocket JAR'
}
$build = Join-Path $PSScriptRoot 'portable-build'
$classes = Join-Path $build 'classes'
New-Item -ItemType Directory -Force $classes | Out-Null
$portableSources = Join-Path $PSScriptRoot 'portable'
$sources = @(Join-Path $portableSources 'Application.java')
foreach ($name in 'document/Simulation.java','rocketcomponent/FlightConfiguration.java',
                  'file/openrocket/importt/SingleSimulationHandler.java','rocketcomponent/FinSet.java','rocketcomponent/FreeformFinSet.java','file/simplesax/SimpleSAX.java') {
    $src = Get-Content -LiteralPath (Join-Path $Core $name) -Raw
    switch -Wildcard ($name) {
        '*/SingleSimulationHandler.java' {
            $pattern = '(?s)extensions\.add\(compatibilityExtension\(content\.trim\(\)\)\);.*?(?=\r?\n\t\t}\r?\n\r?\n\t})'
            if (![regex]::IsMatch($src,$pattern)) { throw 'Unexpected extension handler' }
            $src = $src -replace $pattern, ('warnings.add("Desktop simulation listeners are unsupported.");' + "`n" +
                    "`t`t} else if (element.equals(""extension"")) {" + "`n" +
                    "`t`t`twarnings.add(""Desktop simulation extensions are unsupported."");")
            $src = $src -replace '(?s)\r?\n\tprivate SimulationExtension compatibilityExtension\(.*?(?=\r?\n})', ''
        }
        '*/FinSet.java' {
            $src = $src -replace '(?m)^import java\.awt\.geom\.Point2D;\r?\n', ''
            $src = $src.Replace('Point2D.Double.distance(prev.x, prev.y, cur.x, cur.y)',
                'Math.sqrt((cur.x - prev.x) * (cur.x - prev.x) + (cur.y - prev.y) * (cur.y - prev.y))')
        }
        '*/FreeformFinSet.java' {
            $src = $src -replace '(?m)^import java\.awt\.geom\.(?:Line2D|Point2D);\r?\n', ''
            $src = $src.Replace('Point2D.Double location','Coordinate location')
            $src = $src -replace 'Point2D\.Double (pt[12]|pc[12]) = new Point2D\.Double\(points\.get\((.*?)\)\.x, points\.get\(\2\)\.y\);','org.locationtech.jts.geom.Coordinate $1 = new org.locationtech.jts.geom.Coordinate(points.get($2).x, points.get($2).y);'
            $src = $src -replace 'final Line2D\.Double targetLine = new Line2D\.Double\(pt1, pt2\);','final var intersector = new org.locationtech.jts.algorithm.RobustLineIntersector();'
            $src = $src -replace 'final Line2D\.Double comparisonLine = new Line2D\.Double\(pc1, pc2\);','intersector.computeIntersection(pt1, pt2, pc1, pc2);'
            $src = $src.Replace('targetLine.intersectsLine(comparisonLine)', 'intersector.hasIntersection()')
            if ($src -match '\b(?:Line2D|Point2D)\b') { throw 'Unexpected freeform geometry source' }
        }
        '*/SimpleSAX.java' {
            if (!$src.Contains('reader = XMLReaderFactory.createXMLReader();')) { throw 'Unexpected XML reader bootstrap' }
            $src = $src -replace '(?m)^\s*reader = XMLReaderFactory\.createXMLReader\(\);\r?\n', [Environment]::NewLine
            $src = $src.Replace('System.out.print(ignore);', 'throw new SAXException("Cannot create the ORK XML parser", ignore);')
            $src = $src -replace '(?m)^import org\.xml\.sax\.helpers\.XMLReaderFactory;\r?\n', ''
        }
        default {
            $src = $src.Replace('Application.getInjector().getInstance(RocketDescriptor.class)', 'Application.getRocketDescriptor()')
            $src = $src.Replace('Application.getInjector().getInstance(DefaultSimulationOptionFactory.class)', 'new DefaultSimulationOptionFactory(Application.getPreferences())')
        }
    }
    $target = Join-Path $build (Split-Path $name -Leaf)
    $src | Set-Content -LiteralPath $target -Encoding utf8NoBOM
    $sources += $target
}
$sources += @(Get-ChildItem (Join-Path $PSScriptRoot 'src') -Filter '*.java' | Select-Object -ExpandProperty FullName |
    Where-Object { (Split-Path $_ -Leaf) -ne 'OfflineSmoke.java' })
$sources += Join-Path $portableSources 'PortableSmoke.java'
$sources += Join-Path $portableSources 'MemoryFactory.java'
# Design view: desktop figure shapes with java.awt swapped for rocketry.geom, plus the figure model.
$sources += @(& (Join-Path $PSScriptRoot 'Port-Figure.ps1') -Swing $Swing -Output (Join-Path $build 'figure-src'))
$sources += @(Get-ChildItem (Join-Path $PSScriptRoot 'figure') -Recurse -Filter '*.java' | Select-Object -ExpandProperty FullName)
& (Join-Path $Jdk 'bin/javac.exe') --release 17 -encoding UTF-8 -cp $EngineJar -d $classes @sources
if ($LASTEXITCODE) { throw 'Portable engine compilation failed' }
New-Item -ItemType Directory -Force (Join-Path $classes 'l10n') | Out-Null
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'l10n/texts.tsv') -Destination (Join-Path $classes 'l10n/texts.tsv') -Force
$parity = Join-Path $build 'parity-classes'
New-Item -ItemType Directory -Force $parity | Out-Null
if (!$BuiltEngine) {
& (Join-Path $Runtime 'bin/java.exe') '-Djava.awt.headless=true' -cp "$classes;$EngineJar" PortableSmoke $Ork
if ($LASTEXITCODE) { throw 'Portable engine smoke test failed' }
# PC-only: compare the ported outlines with the desktop classes in the engine JAR (needs java.awt).
& (Join-Path $Jdk 'bin/javac.exe') --release 17 -encoding UTF-8 -cp "$classes;$EngineJar" -d $parity (Join-Path $portableSources 'FigureParity.java')
if ($LASTEXITCODE) { throw 'Figure parity test compilation failed' }
& (Join-Path $Runtime 'bin/java.exe') '-Djava.awt.headless=true' -cp "$parity;$classes;$EngineJar" FigureParity $Ork
if ($LASTEXITCODE) { throw 'Figure parity test failed' }
}
# PC-only: every text of the app languages; this also runs the engine self-test.
& (Join-Path $Jdk 'bin/javac.exe') --release 17 -encoding UTF-8 -cp "$classes;$EngineJar" -d $parity (Join-Path $portableSources 'TextCheck.java')
if ($LASTEXITCODE) { throw 'Text check compilation failed' }
& (Join-Path $Jdk 'bin/java.exe') '-Dfile.encoding=UTF-8' '-Djava.awt.headless=true' -cp "$parity;$classes;$EngineJar" TextCheck (Join-Path $PSScriptRoot 'mobile') (Join-Path $PSScriptRoot 'src')
if ($LASTEXITCODE) { throw 'Text check failed' }




