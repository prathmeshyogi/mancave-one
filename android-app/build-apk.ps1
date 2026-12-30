# Builds MancaveOne.apk from draft.html and this folder.
# -Test makes a second app, "Mancave test", with its own data. It can be inspected over USB and carries the self tests.
# -Test -Trio puts Wear, People and Notes (trio.html) in that second app instead of the whole app.
# -Name is the version people see. The number Android compares is made from the time of the build.
param([switch]$Test, [switch]$Trio, [string]$Name = '1.0', [string]$Keys = '')
if ($Trio -and -not $Test) { throw '-Trio only goes with -Test: it must never replace the real app' }
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path; $app = Split-Path -Parent $here; $m = "$here\app\src\main"; $o = "$here\build"; $t = "$(Split-Path -Parent $app)\android-tools"
$jdk = (Get-ChildItem "$t\jdk" -Directory)[0].FullName; $bt = (Get-ChildItem "$t\build-tools" -Directory)[0].FullName; $jar = (Get-ChildItem "$t\platform" -Recurse -Filter android.jar)[0].FullName
$env:JAVA_HOME = $jdk; $env:Path = "$jdk\bin;$env:Path"; $utf = New-Object Text.UTF8Encoding($false)
function Test-Step($what) { if ($LASTEXITCODE -ne 0) { throw "$what failed ($LASTEXITCODE)" } }
function Read-Text($f) { [IO.File]::ReadAllText($f).Replace("`r`n", "`n") }
if (Test-Path $o) { Remove-Item $o -Recurse -Force }
New-Item -ItemType Directory -Force "$o\assets", "$o\classes", "$o\dex", "$o\gen" | Out-Null

# the page: draft.html + store.js (saving) + phone.html (phone-only look)
$page = Read-Text "$app\draft.html"; $view = '<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">'
if (-not $page.Contains($view) -or $page.IndexOf('</head>') -lt 0) { throw 'draft.html changed: viewport or head not found' }
$page = $page.Insert($page.IndexOf('</head>'), (Read-Text "$here\phone.html"))
$page = $page.Replace($view, "<!--RULES--><meta name=`"viewport`" content=`"width=390`">`n<script src=`"/saved.js`"></script>`n<script>$(Read-Text "$here\store.js")</script>")
# Only these exact scripts may run, and only Spotify may be asked anything. Text that sneaks in can never act.
if ($Trio) { & "$app\build-trio.ps1"; $page = (Read-Text "$app\trio.html").Replace('<meta name="viewport"', '<!--RULES--><meta name="viewport"') }
$sha = [Security.Cryptography.SHA256]::Create()
$ok = @([regex]::Matches($page, '(?s)<script>(.*?)</script>') | ForEach-Object { "'sha256-" + [Convert]::ToBase64String($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($_.Groups[1].Value))) + "'" })
if ($true) { foreach ($n in 'wear', 'people', 'notes') { $x = @([regex]::Matches($page, '"' + $n + '":("(?:[^"\\]|\\.)*")') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_.Length -gt 5000 })[0] | ConvertFrom-Json; if (-not [regex]::IsMatch($x, '<script>')) { throw "$n has no script to allow" }; $ok += [regex]::Matches($x, '(?s)<script>(.*?)</script>') | ForEach-Object { "'sha256-" + [Convert]::ToBase64String($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($_.Groups[1].Value))) + "'" } } }
$csp = "default-src 'none'; script-src 'self' $($ok -join ' '); style-src 'unsafe-inline'; font-src data:; img-src 'self' data: blob: https://*.scdn.co https://*.spotifycdn.com; connect-src blob: https://open.spotify.com; base-uri 'none'; form-action 'none'"
$page = $page.Replace('<!--RULES-->', "<meta http-equiv=`"Content-Security-Policy`" content=`"$csp`">`n")
[IO.File]::WriteAllText("$o\assets\index.html", $page, $utf)
Copy-Item "$here\news.txt" "$o\assets\news.txt"

$manifest = "$m\AndroidManifest.xml"; $extra = @(); $from = @("$m\java", "$o\gen")
if ($Test) {
  $manifest = "$o\AndroidManifest.xml"; $from += "$here\app\src\test\java"
  [IO.File]::WriteAllText($manifest, (Read-Text "$m\AndroidManifest.xml").Replace('android:label="Mancave One"', 'android:label="Mancave test"').Replace('android:authorities="com.mancave.one.out"', 'android:authorities="com.mancave.one.test.out"').Replace('</application>', '<provider android:name=".TestDoc" android:authorities="com.mancave.one.test.doc" android:exported="false"/></application>').Replace('</manifest>', '<instrumentation android:name="com.mancave.one.SelfTest" android:targetPackage="com.mancave.one"/></manifest>'), $utf)
  $extra = @('--debug-mode', '--rename-manifest-package', 'com.mancave.one.test', '--rename-instrumentation-target-package', 'com.mancave.one.test')
}
# Google's cut-out tool, when its parts are in android-tools\cutout. Without them the app is built without Remove background. Its sender of usage statistics is left out
$lib = "$t\cutout"; $cut = (Test-Path $lib) -and (Test-Path "$here\app\src\cutout\java"); $jars = @()
if (-not $cut) { 'note: built without the cut-out tool' }
if ($cut) {
  if ($manifest -eq "$m\AndroidManifest.xml") { $manifest = "$o\AndroidManifest.xml"; Copy-Item "$m\AndroidManifest.xml" $manifest }
  [IO.File]::WriteAllText($manifest, (Read-Text $manifest).Replace('</application>', (Read-Text "$here\app\src\cutout\manifest-part.xml") + '</application>'), $utf)
  $from += "$here\app\src\cutout\java"; $jars = @(Get-ChildItem $lib -Recurse -Filter *.jar | ForEach-Object { $_.FullName })
  foreach ($n in 'gms-play-services-basement-18.1.0', 'gms-play-services-base-18.1.0') { & "$bt\aapt2.exe" compile --dir "$lib\$n\x\res" -o "$o\$n.zip"; Test-Step 'tool resources'; $extra += @('-R', "$o\$n.zip") }
  $extra += @('--auto-add-overlay', '--extra-packages', 'com.google.android.gms.common:com.google.android.gms.base', '--proguard', "$o\rules.txt")
}
& "$bt\aapt2.exe" compile --dir "$m\res" -o "$o\res.zip"; Test-Step 'resources'
$code = [int]((Get-Date) - [datetime]'2026-01-01').TotalMinutes
$link = @('link', '-o', "$o\base.apk", '-I', $jar, '--manifest', $manifest, '--java', "$o\gen", '-A', "$o\assets", '--min-sdk-version', '31', '--target-sdk-version', '36', '--version-code', $code, '--version-name', $Name) + $extra
& "$bt\aapt2.exe" @link "$o\res.zip"; Test-Step 'link'
$src = Get-ChildItem $from -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& "$jdk\bin\javac.exe" -encoding UTF-8 -source 17 -target 17 -nowarn -Xlint:-options -classpath (@($jar) + $jars -join ';') -d "$o\classes" @src; Test-Step 'java'
# class names hold a dollar sign, so they go through a list file
$cls = Get-ChildItem "$o\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
[IO.File]::WriteAllLines("$o\classes.txt", [string[]]$cls, $utf)
if ($cut) {
  # everything of the app's own stays as it is; only what the tool never uses is thrown away
  $keep = @('-dontobfuscate', '-dontoptimize', '-ignorewarnings', '-keep class com.mancave.one.** { *; }', '-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod', '-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); *; }', '-keep class * extends com.google.android.gms.internal.mlkit_* { *; }') + @(Get-ChildItem $lib -Recurse -Filter proguard.txt | ForEach-Object { [IO.File]::ReadAllText($_.FullName) })
  [IO.File]::WriteAllLines("$o\keep.txt", [string[]]$keep, $utf); & "$jdk\bin\jar.exe" cf "$o\own.jar" -C "$o\classes" .; Test-Step 'jar'
  $ErrorActionPreference = 'Continue'; & "$jdk\bin\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.R8 --release --min-api 31 --lib $jar --pg-conf "$o\keep.txt" --pg-conf "$o\rules.txt" --output "$o\dex" "$o\own.jar" @jars *> "$o\r8.txt"; $ErrorActionPreference = 'Stop'; Test-Step 'r8'
} else { & "$jdk\bin\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 31 --lib $jar --output "$o\dex" "@$o\classes.txt"; Test-Step 'd8' }
Copy-Item "$o\base.apk" "$o\full.apk"; Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$z = [IO.Compression.ZipFile]::Open("$o\full.apk", 'Update'); [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, "$o\dex\classes.dex", 'classes.dex'); $z.Dispose()
& "$bt\zipalign.exe" -f 4 "$o\full.apk" "$o\aligned.apk"; Test-Step 'align'
# This key is what lets a newer build replace the older one without wiping it. Keep the signing folder.
if (-not $Keys) { $Keys = "$here\signing" }; $ks = "$Keys\mancave.jks"; $pw = "$Keys\key.txt"
if (-not (Test-Path $ks)) { throw 'signing key is missing: a build with a new key could not update the app on the phone' }
$apk = if ($Test) { "$here\MancaveOne-test.apk" } else { "$here\MancaveOne.apk" }
& "$jdk\bin\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $ks --ks-pass "file:$pw" --out $apk "$o\aligned.apk"; Test-Step 'sign'
& "$jdk\bin\java.exe" -jar "$bt\lib\apksigner.jar" verify $apk; Test-Step 'verify'
"built $(Split-Path -Leaf $apk), $([math]::Round((Get-Item $apk).Length/1KB)) KB"
