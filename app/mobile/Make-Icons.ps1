# Writes the vector icons in mobile/res/drawable. Run again only after changing the shapes below;
# the generated XML files are what the build uses.
# Component icons (50x40) follow the silhouettes of the desktop's pix/componenticons/*-large.png,
# which are only 50x40 pixels and blur on a phone. All icons are black and tinted at run time;
# a path that starts with '#' is filled at low alpha, '=' is faint (surrounding tube), '!' is solid.
$ErrorActionPreference = 'Stop'
$target = Join-Path $PSScriptRoot 'res/drawable'
New-Item -ItemType Directory -Force $target | Out-Null

$tube = '=M4,7H46 M4,33H46'
$components = [ordered]@{
    nosecone      = @('#M6,20C14,12 25,10 34,10H44V30H34C25,30 14,28 6,20Z', 'M34,10V30')
    bodytube      = @('#M9,11H41C45,11 45,29 41,29H9C5,29 5,11 9,11Z', 'M41,11C37,11 37,29 41,29')
    transition    = @('#M10,14L39,7C43,7 43,33 39,33L10,26C7,26 7,14 10,14Z', 'M39,7C35,7 35,33 39,33')
    trapezoidfin  = @('#M12,31L23,9H40L36,31Z', '=M4,31H46')
    ellipticalfin = @('#M12,31C12,2 38,2 38,31Z', '=M4,31H46')
    freeformfin   = @('#M8,31C20,29 27,22 31,8H40L37,31Z', '=M4,31H46')
    tubefin       = @('#M13,4H37C39,4 39,13 37,13H13C11,13 11,4 13,4Z', '#M13,15.5H37C39,15.5 39,24.5 37,24.5H13C11,24.5 11,15.5 13,15.5Z', '#M13,27H37C39,27 39,36 37,36H13C11,36 11,27 13,27Z')
    launchlug     = @('#M15,16H35C39,16 39,28 35,28H15C11,28 11,16 15,16Z', 'M35,16C32,16 32,28 35,28', '=M4,31H46')
    railbutton    = @('#M14,7H36V13H14Z', '#M20,13H30V21H20Z', '#M14,21H36V28H14Z', '=M4,31H46')
    innertube     = @($tube, '#M12,13H38C41,13 41,27 38,27H12C9,27 9,13 12,13Z', 'M38,13C35,13 35,27 38,27')
    tubecoupler   = @($tube, '#M11,10H39V30H11Z', 'M25,10V30')
    centeringring = @($tube, '=M4,15H46 M4,25H46', '#M20,7H30V15H20Z', '#M20,25H30V33H20Z')
    bulkhead      = @($tube, '#M20,7H30V33H20Z')
    engineblock   = @($tube, '#M9,11H18V29H9Z', 'M18,14H45V26H18')
    parachute     = @('#M7,19C7,1 43,1 43,19C39,15 34,15 31,19C28,15 22,15 19,19C16,15 11,15 7,19Z', 'M7,19L25,37L43,19 M19,19L25,37L31,19')
    streamer      = @('#M13,12C21,6 29,18 44,11V25C29,32 21,20 13,26Z', 'M13,12L5,19L13,26')
    shockcord     = @('M5,15C14,7 13,33 22,28C30,24 24,9 32,12C40,15 34,27 45,24')
    mass          = @('#M17,14H33L39,35H11Z', 'M21,14C18,3 32,3 29,14')
    stage         = @('#M4,20C10,14 16,13 21,13H42V27H21C16,27 10,26 4,20Z', 'M28,13L36,4H45L42,13 M28,27L36,36H45L42,27', 'M21,13V27')
}
$symbols = [ordered]@{
    new = @('M14,3H6V21H18V7Z', 'M14,3V7H18 M12,11V17 M9,14H15')
    open = @('M3,6H9L11,8H21V19H3Z')
    save = @('M12,4V15 M7,11L12,16L17,11 M4,20H20')
    play = @('!M8,5V19L19,12Z')
    design = @('M12,2.5C15.5,5.5 16.5,9.5 15.5,15H8.5C7.5,9.5 8.5,5.5 12,2.5Z', 'M8.2,11L5,15V19L9,17 M15.8,11L19,15V19L15,17 M12,18.5V21.5')
    parts = @('M4,4H10V8H4Z', 'M14,10H20V14H14Z', 'M14,17H20V21H14Z', 'M7,8V19H14 M7,12H14')
    launch = @('M3,9H14C17,9 17,4 14,4 M3,13H18C22,13 22,19 18,19 M3,17H10C12.5,17 12.5,21 10,21')
    results = @('M4,4V20H20', 'M7,16L11,10L14,13L19,5')
    add = @('M12,5V19 M5,12H19')
    remove = @('M5,12H19')
    more = @('!M12,4.6A0.6,0.6 0 1 1 12,5.8A0.6,0.6 0 1 1 12,4.6Z', '!M12,11.4A0.6,0.6 0 1 1 12,12.6A0.6,0.6 0 1 1 12,11.4Z', '!M12,18.2A0.6,0.6 0 1 1 12,19.4A0.6,0.6 0 1 1 12,18.2Z')
    delete = @('M4,7H20 M9,7V4H15V7 M6,7L7,20H17L18,7')
    up = @('M12,19V5 M6,11L12,5L18,11')
    down = @('M12,5V19 M6,13L12,19L18,13')
    undo = @('M9,6L4,11L9,16 M4,11H14C21,11 21,20 14,20H11')
    redo = @('M15,6L20,11L15,16 M20,11H10C3,11 3,20 10,20H13')
    chevron = @('M7,10L12,15L17,10')
    motor = @('M12,3C13,7 18,9 18,14C18,23 6,23 6,14C6,11 8,10 8.5,7.5C10,8.5 10.5,9.5 10.5,11C12,9 12.5,6 12,3Z')
    language = @('M12,3C17,3 21,7 21,12C21,17 17,21 12,21C7,21 3,17 3,12C3,7 7,3 12,3Z', 'M3.5,9H20.5 M3.5,15H20.5 M12,3C8,7 8,17 12,21C16,17 16,7 12,3')
    phone = @('M5,4H9L11,9L8.5,10.5C9.5,12.5 11.5,14.5 13.5,15.5L15,13L20,15V19C20,20 19,21 18,21C10,20.5 3.5,14 3,6C3,5 4,4 5,4Z')
    mail = @('M3,5H21V19H3Z', 'M3,6L12,13L21,6')
    chat = @('M4,4H20V16H11L6,20V16H4Z', 'M8,9H16 M8,12H13')
    kit = @('M4,8L12,4L20,8V17L12,21L4,17Z', 'M4,8L12,12L20,8 M12,12V21')
    school = @('M2,9L12,4L22,9L12,14Z', 'M6,11V17C9,20 15,20 18,17V11 M22,9V15')
    external = @('M8,6H18V16 M18,6L6,18')
    back = @('M20,12H5 M11,6L5,12L11,18')
    next = @('M9,6L15,12L9,18')
    previous = @('M15,6L9,12L15,18')
    check = @('M5,12.5L10,17.5L19,7')
    expand = @('M4,9V4H9 M15,4H20V9 M20,15V20H15 M9,20H4V15')
    launchpad = @('M12,2.5C15,5 15.8,8.5 15,13H9C8.2,8.5 9,5 12,2.5Z', 'M12,13V17 M9.5,13L7.5,16 M14.5,13L16.5,16 M4,21H20 M7,21L9,18 M17,21L15,18')
    warning = @('M12,4L2.5,20H21.5Z', 'M12,10V14.5 M12,17.2V17.4')
}
function Write-Icon([string]$name, [int]$w, [int]$h, [string[]]$paths) {
    $xml = "<vector xmlns:android=""http://schemas.android.com/apk/res/android"" android:width=""${w}dp"" android:height=""${h}dp"" android:viewportWidth=""$w"" android:viewportHeight=""$h"">`n"
    foreach ($path in $paths) {
        $stroke = ' android:strokeColor="#FF000000" android:strokeWidth="1.9" android:strokeLineCap="round" android:strokeLineJoin="round"'
        $data = $path
        switch ($path[0]) {
            '#' { $data = $path.Substring(1); $stroke += ' android:fillColor="#2E000000"' }
            '=' { $data = $path.Substring(1); $stroke += ' android:strokeAlpha="0.38"' }
            '!' { $data = $path.Substring(1); $stroke += ' android:fillColor="#FF000000"' }
        }
        $xml += "    <path android:pathData=""$data""$stroke />`n"
    }
    Set-Content -LiteralPath (Join-Path $target "$name.xml") -Value ($xml + '</vector>') -Encoding utf8NoBOM
}
foreach ($entry in $components.GetEnumerator()) { Write-Icon "part_$($entry.Key)" 50 40 $entry.Value }
foreach ($entry in $symbols.GetEnumerator()) { Write-Icon "ic_$($entry.Key)" 24 24 $entry.Value }
Write-Output "$($components.Count) component icons, $($symbols.Count) symbols"
