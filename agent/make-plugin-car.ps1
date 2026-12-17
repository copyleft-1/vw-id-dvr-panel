Add-Type -AssemblyName System.Drawing
param([string]$srcPath = (Join-Path $PSScriptRoot 'car-photo-wide-s.jpg'))
$outPath = Join-Path $PSScriptRoot 'plugin-car.png'
$W = 1365; $H = 700
$src = [System.Drawing.Image]::FromFile($srcPath)
$scale = [Math]::Max($W / $src.Width, $H / $src.Height)
$dw = [int][Math]::Round($src.Width * $scale)
$dh = [int][Math]::Round($src.Height * $scale)
$bmp = New-Object System.Drawing.Bitmap($W, $H, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$g = [System.Drawing.Graphics]::FromImage($bmp)
$g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
$g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
$g.DrawImage($src, (New-Object System.Drawing.Rectangle(0, 0, $W, $H)), [int](($dw - $W) / 2), [int](($dh - $H) / 2), $W, $H, [System.Drawing.GraphicsUnit]::Pixel)
# 整页压暗（偏冷：深蓝黑）
$b1 = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(178, 10, 16, 24))
$g.FillRectangle($b1, 0, 0, $W, $H)
# 左侧再压一层，让左边的卡片/文字区更沉稳，右侧露出车尾
$b2 = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(120, 12, 18, 26))
$g.FillRectangle($b2, 0, 0, [int]($W * 0.52), $H)
$b1.Dispose(); $b2.Dispose()
$bmp.Save($outPath, [System.Drawing.Imaging.ImageFormat]::Png)
$g.Dispose(); $bmp.Dispose(); $src.Dispose()
"CAR_OK $((Get-Item $outPath).Length)"