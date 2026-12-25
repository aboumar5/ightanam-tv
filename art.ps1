# Draws the app's banner (TV home row) and icon in the app's identity ("Matla": a sun rising
# between two pages, indigo and coral), the same mark as the phone app.
# Uses WPF so OpenType (CFF) fonts like Thmanyah render. Called by build.ps1; writes res\drawable-xhdpi\*.png
Add-Type -AssemblyName PresentationCore, WindowsBase
$ErrorActionPreference = 'Stop'
$M = 'System.Windows.Media'

# Thmanyah Sans Black from .\fonts if present (see build.ps1), else Sakkal Majalla (ships with Windows).
$thm = Get-ChildItem (Join-Path $PSScriptRoot 'fonts') -Recurse -Include '*Black.ttf', '*Black.otf' -ErrorAction SilentlyContinue |
       Where-Object Name -match '^thmanyah' | Where-Object Name -notmatch 'serif' | Select-Object -First 1
if ($thm) {
    $glyphs = New-Object "$M.GlyphTypeface" (New-Object System.Uri $thm.FullName)
    $family = New-Object "$M.FontFamily" ((New-Object System.Uri ($thm.DirectoryName + '\')), ('./#' + $glyphs.FamilyNames[[Globalization.CultureInfo]::GetCultureInfo('en-US')]))
    $face = New-Object "$M.Typeface" $family, ([System.Windows.FontStyles]::Normal), ([System.Windows.FontWeights]::Black), ([System.Windows.FontStretches]::Normal)
} else {
    $face = New-Object "$M.Typeface" (New-Object "$M.FontFamily" 'Sakkal Majalla'), ([System.Windows.FontStyles]::Normal), ([System.Windows.FontWeights]::Bold), ([System.Windows.FontStretches]::Normal)
}

function Brush($hex) { $b = New-Object "$M.SolidColorBrush" ([System.Windows.Media.ColorConverter]::ConvertFromString($hex)); $b.Freeze(); $b }
function P($x, $y) { New-Object System.Windows.Point ([double]$x), ([double]$y) }

# The mark on a 1024 grid; it spans x 134..890 and y 159..869, centred on (512, 514).
function Draw-Mark($dc, $cx, $cy, $height) {
    $k = $height / 710
    $dc.PushTransform((New-Object "$M.MatrixTransform" $k, 0, 0, $k, ($cx - 512 * $k), ($cy - 514 * $k)))
    $dc.DrawEllipse((Brush '#FF674C'), $null, (P 512 344), 185, 185)
    $dc.DrawGeometry((Brush '#3026AE'), $null, [System.Windows.Media.Geometry]::Parse('M0 350Q330 350 512 500Q694 350 1024 350V560H0Z'))
    $dc.DrawGeometry((Brush '#FFF8EB'), $null, [System.Windows.Media.Geometry]::Parse('M134 395Q380 395 512 551Q644 395 890 395L850 550Q637 550 512 696Q387 550 174 550Z'))
    $dc.DrawGeometry((Brush '#DCD9FF'), $null, [System.Windows.Media.Geometry]::Parse('M188 611Q395 618 512 755Q629 618 836 611L802 740Q618 750 512 869Q406 750 222 740Z'))
    $dc.Pop()
}

# The name, centred on (cx, cy). Built from code points because PS 5.1 reads scripts as ANSI.
function Draw-Word($dc, $cx, $cy, $size) {
    $label = -join ([char[]](0x0627, 0x063A, 0x062A, 0x0646, 0x0645))
    $ft = New-Object "$M.FormattedText" $label, ([Globalization.CultureInfo]::GetCultureInfo('ar-SA')),
        ([System.Windows.FlowDirection]::RightToLeft), $face, ([double]$size), (Brush '#FFF8EB'), 1.0
    $ink = $ft.BuildGeometry((P 0 0)).Bounds
    $dc.DrawText($ft, (P ($cx - $ink.X - $ink.Width / 2) ($cy - $ink.Y - $ink.Height / 2)))
}

function New-Art($path, $w, $h, $paint) {
    $visual = New-Object "$M.DrawingVisual"
    $dc = $visual.RenderOpen()
    $dc.DrawRectangle((Brush '#3026AE'), $null, (New-Object System.Windows.Rect 0, 0, $w, $h))
    & $paint $dc
    $dc.Close()

    $bmp = New-Object System.Windows.Media.Imaging.RenderTargetBitmap $w, $h, 96, 96, ([System.Windows.Media.PixelFormats]::Pbgra32)
    $bmp.Render($visual)
    $enc = New-Object System.Windows.Media.Imaging.PngBitmapEncoder
    $enc.Frames.Add([System.Windows.Media.Imaging.BitmapFrame]::Create($bmp))
    $out = Join-Path $PSScriptRoot $path
    New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null
    $fs = [IO.File]::Create($out)
    try { $enc.Save($fs) } finally { $fs.Dispose() }
}

# 640x360 banner (xhdpi): mark on the right (read first), name beside it. 384x384 icon: mark only.
New-Art 'res\drawable-xhdpi\banner.png' 640 360 { param($dc) Draw-Mark $dc 468 180 206; Draw-Word $dc 188 186 116 }
New-Art 'res\drawable-xhdpi\icon.png'   384 384 { param($dc) Draw-Mark $dc 192 192 266 }

# The second launcher icon (the music filter switch): the two words only.
$face2 = $face
function Draw-Text($dc, $codes, $cx, $cy, $size, $hex) {
    $ft = New-Object "$M.FormattedText" (-join ([char[]]$codes)), ([Globalization.CultureInfo]::GetCultureInfo('ar-SA')),
        ([System.Windows.FlowDirection]::RightToLeft), $face2, ([double]$size), (Brush $hex), 1.0
    $ink = $ft.BuildGeometry((P 0 0)).Bounds
    $dc.DrawText($ft, (P ($cx - $ink.X - $ink.Width / 2) ($cy - $ink.Y - $ink.Height / 2)))
}
New-Art 'res\drawable-xhdpi\naqi_banner.png' 640 360 { param($dc)
    Draw-Text $dc @(0x0625,0x0632,0x0627,0x0644,0x0629) 320 128 92 '#FFF8EB'
    Draw-Text $dc @(0x0627,0x0644,0x0645,0x0648,0x0633,0x064A,0x0642,0x0649) 320 244 92 '#FF674C' }
