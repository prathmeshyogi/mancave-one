# Puts the three motion files and the header font inside the page, so mancave.html works on its own without internet.
# Run with a name to build another page the same way: .\build.ps1 draft turns draft.src.html into draft.html.
param([string]$name = 'mancave')
$d = Split-Path -Parent $MyInvocation.MyCommand.Path
$libs = foreach ($f in 'gsap.min.js', 'ScrollTrigger.min.js', 'lenis.min.js') { '<script>' + [IO.File]::ReadAllText("$d\lib\$f") + '</script>' }
$page = [IO.File]::ReadAllText("$d\$name.src.html").Replace('<!--LIBS-->', ($libs -join "`n")).Replace('<!--FONT-->', '<style>@font-face{font-family:Michroma;font-display:block;src:url(data:font/ttf;base64,' + [Convert]::ToBase64String([IO.File]::ReadAllBytes("$d\lib\Michroma.ttf")) + ')}</style>')
if ($page.Contains('<!--OUTFIT-->')) { $page = $page.Replace('<!--OUTFIT-->', '<style>@font-face{font-family:Outfit;font-weight:100 900;font-display:block;src:url(data:font/ttf;base64,' + [Convert]::ToBase64String([IO.File]::ReadAllBytes("$d\lib\Outfit.ttf")) + ')}</style>') }
if ($page.Contains('<!--ANYBODY-->')) { $page = $page.Replace('<!--ANYBODY-->', '<style>@font-face{font-family:Anybody;font-weight:100 900;font-stretch:50% 150%;font-display:block;src:url(data:font/ttf;base64,' + [Convert]::ToBase64String([IO.File]::ReadAllBytes("$d\lib\Anybody.ttf")) + ')}</style>') }
# in a window as wide as the phone the app fills it, as it does on the phone (see screen.html)
$i = $page.IndexOf('</head>'); if ($i -gt 0) { $page = $page.Insert($i, '<style>@media (max-width:391px){html,body{height:100%;overflow:hidden}body{display:block!important}#app{width:100vw!important;height:100vh!important;border-radius:0!important}}</style>') }
if ($page.Contains('/*FIND*/')) { $page = $page.Replace('/*FIND*/', [IO.File]::ReadAllText("$d\find.js").Replace("`r`n", "`n")) }
[IO.File]::WriteAllText("$d\$name.html", $page, (New-Object Text.UTF8Encoding($false)))
"built $name.html, $([math]::Round((Get-Item "$d\$name.html").Length/1KB)) KB"
if ($name -eq 'draft') { & "$d\join-rooms.ps1" }
