# An activity on the Echo as a grid of screenshots: activity-grid.ps1 spiderman 9 4 2  ->  tests\grid-<name>.png
param([string]$Name, [int]$Count = 9, [int]$Every = 4, [int]$First = 2)
Add-Type -AssemblyName System.Drawing
& powershell -NoProfile -File $(Split-Path $PSScriptRoot -Parent)\tools\activity-shots.ps1 $Name $Count $Every $First | Out-Null
$files = 1..$Count | ForEach-Object { "$(Split-Path $PSScriptRoot -Parent)\tests\$Name-$_.png" } | Where-Object { Test-Path $_ }
$w = 480; $h = 240; $cols = 3; $rows = [Math]::Ceiling($files.Count / $cols)
$grid = New-Object System.Drawing.Bitmap ($w * $cols), ($h * $rows); $g = [System.Drawing.Graphics]::FromImage($grid)
for ($i = 0; $i -lt $files.Count; $i++) { $img = [System.Drawing.Image]::FromFile($files[$i]); $g.DrawImage($img, ($i % $cols) * $w, [Math]::Floor($i / $cols) * $h, $w, $h); $img.Dispose() }
$grid.Save("$(Split-Path $PSScriptRoot -Parent)\tests\grid-$Name.png"); $g.Dispose(); $grid.Dispose()
foreach ($f in $files) { Remove-Item $f }
"saved tests\grid-$Name.png"
