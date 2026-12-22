# Every expression (or gesture) in turn on the Echo, a screenshot of each, one grid image: tests\grid-<name>.png
#   face-grid.ps1 -Name faces -Items "happy,sad,angry"            (expressions)
#   face-grid.ps1 -Name hands -Items "wave,thumbs_up" -Gestures   (gestures, with a neutral face)
param([string]$Name = "faces", [string]$Items, [switch]$Gestures, [int]$Cols = 4, [double]$Scale = 0.5, [int]$WaitMs = 2200)
Add-Type -AssemblyName System.Drawing
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
$list = $Items.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_ }
$shots = @()
foreach ($it in $list) {
    if ($Gestures) { adb @a shell "am start -n dev.at.robot/.MainActivity --es expr content --el hold 5000 --es gesture $it" 2>$null | Out-Null }
    else { adb @a shell "am start -n dev.at.robot/.MainActivity --es expr $it --el hold 5000" 2>$null | Out-Null }
    Start-Sleep -Milliseconds $WaitMs
    adb @a shell "screencap -p /sdcard/g.png"
    $f = "$(Split-Path $PSScriptRoot -Parent)\tests\g-$it.png"
    adb @a pull /sdcard/g.png $f 2>$null | Out-Null
    $shots += , @($it, $f)
}
$w = [int](960 * $Scale); $h = [int](480 * $Scale); $rows = [Math]::Ceiling($shots.Count / $Cols)
$grid = New-Object System.Drawing.Bitmap ($w * $Cols), ($h * $rows)
$g = [System.Drawing.Graphics]::FromImage($grid)
$font = New-Object System.Drawing.Font "Segoe UI", 14, ([System.Drawing.FontStyle]::Bold)
for ($i = 0; $i -lt $shots.Count; $i++) {
    $img = [System.Drawing.Image]::FromFile($shots[$i][1])
    $x = ($i % $Cols) * $w; $y = [Math]::Floor($i / $Cols) * $h
    $g.DrawImage($img, $x, $y, $w, $h); $img.Dispose()
    $g.FillRectangle([System.Drawing.Brushes]::Black, $x, $y, 150, 26)
    $g.DrawString($shots[$i][0], $font, [System.Drawing.Brushes]::White, $x + 4, $y + 1)
}
$grid.Save("$(Split-Path $PSScriptRoot -Parent)\tests\grid-$Name.png"); $g.Dispose(); $grid.Dispose()
foreach ($s in $shots) { Remove-Item $s[1] -ErrorAction SilentlyContinue }
"saved tests\grid-$Name.png"
