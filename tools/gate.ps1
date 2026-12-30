# The gate. Runs every automatic check of Mancave One and refuses "ready" when one fails.
#   & tools\gate.ps1            source checks + the page and its tests in a hidden browser on this PC (about a minute)
#   & tools\gate.ps1 -Phone     the same, plus the self test inside the TEST app on the phone (never the real app)
#   & tools\gate.ps1 -NoBrowser source checks only (a few seconds)
# A check that could not run says NOT RUN: that is never a pass. Made-up data only. Nothing is installed, downloaded or changed.
param([switch]$Phone,[switch]$NoBrowser)
$ErrorActionPreference='Stop'
$d=Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
. "$d\tools\cdp-lib.ps1"
$OUT=New-Object Collections.ArrayList
function Add-Check([string]$name,[string]$state,[string]$why=''){[void]$OUT.Add([pscustomobject]@{Check=$name;State=$state;Detail=$why})}
function Test-Step([string]$name,[scriptblock]$f){try{$r=& $f;if($r){Add-Check $name 'FAIL' ([string]$r)}else{Add-Check $name 'pass'}}catch{Add-Check $name 'FAIL' $_.Exception.Message}}
function Read-Text([string]$p){[IO.File]::ReadAllText($p)}
$ALLOW=Get-Content "$d\tools\gate-allowed.json" -Raw -Encoding UTF8|ConvertFrom-Json
$PAGES='draft.src.html','wear.src.html','people.src.html','notes.src.html','find.js','android-app\store.js','android-app\phone.html'|?{Test-Path "$d\$_"}
$JAVA=@(Get-ChildItem "$d\android-app\app\src" -Recurse -Include *.java,*.xml)

# ---------- 1. source checks
Test-Step 'built page is newer than its sources' {$b=(Get-Item "$d\draft.html").LastWriteTime;$o=@('draft.src.html','wear.src.html','people.src.html','notes.src.html','find.js')|?{(Test-Path "$d\$_") -and (Get-Item "$d\$_").LastWriteTime -gt $b};if($o){"build again: $($o -join ', ') changed after draft.html"}}
Test-Step 'Vault is never brought into search' {$x=Read-Text "$d\draft.src.html";$bad=@();$i=$x.IndexOf('brings(');$n=0
  while($i -ge 0){$j=$x.IndexOf('brings(',$i+7);$part=if($j -gt 0){$x.Substring($i,$j-$i)}else{$x.Substring($i,[math]::Min(3000,$x.Length-$i))};if($part.Length -gt 3000){$part=$part.Substring(0,3000)};$n++;if($part -cmatch '\b(VAULT|SECRETS)\b'){$bad+=$part.Substring(0,60)};$i=$j}
  if($n -lt 5){"only $n 'brings(' lines found: the check no longer understands the source"}elseif($bad){"a search line reads the Vault: $($bad -join ' | ')"}
  elseif(([regex]::Matches($x,'FIND\.add\(')).Count -ne 1){"FIND.add( is used outside brings(): every search source must go through brings()"}}
Test-Step 'dial numbers are kept nowhere' {$m=@();foreach($f in $PAGES){$x=Read-Text "$d\$f";if($x -match "setItem\(\s*'mancave-vcode'"){$m+="$f writes the dial numbers into the page's own memory"}}
  foreach($n in 'Backup','Daily','DailyJob'){if((Read-Text "$d\android-app\app\src\main\java\com\mancave\one\$n.java") -match 'vault\.(numbers|tries|key)'){$m+="$n.java names a file of the Vault's keys"}};if((Read-Text "$d\android-app\app\src\main\java\com\mancave\one\Dial.java") -match '"vault\.key"|\blog\('){$m+='Dial.java names vault.key or logs'};if($m){$m -join '; '}}
Test-Step 'no new network address' {$new=@{};foreach($f in @($PAGES|%{"$d\$_"})+@($JAVA|%{$_.FullName})){foreach($m in [regex]::Matches((Read-Text $f),'https?://([a-zA-Z0-9.-]+)')){$h=$m.Groups[1].Value.ToLower();if(-not $ALLOW.hosts.PSObject.Properties[$h]){$new[$h]=Split-Path $f -Leaf}}};if($new.Count){"not on the allowed list: "+(($new.Keys|%{"$_ ($($new[$_]))"}) -join ', ')}}
Test-Step 'no new phone permission' {$p=[regex]::Matches((Read-Text "$d\android-app\app\src\main\AndroidManifest.xml"),'uses-permission[^>]*name="([^"]+)"')|%{$_.Groups[1].Value}|?{-not $ALLOW.permissions.PSObject.Properties[$_]};if($p){"not on the allowed list: $($p -join ', ')"}}
Test-Step 'nothing personal is written to logs' {$a=0;$w=0;foreach($f in $PAGES){$t=Read-Text "$d\$f";$a+=([regex]::Matches($t,'console\.(log|debug|info)\(')).Count;$w+=([regex]::Matches($t,'console\.(warn|error)\(')).Count};$j=0;foreach($f in $JAVA|?{$_.Extension -eq '.java'}){$j+=([regex]::Matches((Read-Text $f.FullName),'\bLog\.[diwev]\(|System\.(out|err)\.|printStackTrace')).Count}
  $m=@();if($a){$m+="$a console.log lines in the page sources"};if($w -gt $ALLOW.pageWarnLines){$m+="console.warn/error lines rose from $($ALLOW.pageWarnLines) to $w : read each new one"};if($j -gt $ALLOW.javaLogLines){$m+="phone-side log lines rose from $($ALLOW.javaLogLines) to $j : read each new one"};if($m){$m -join '; '}}
Test-Step 'tools only ever name the test app' {$bad=Get-ChildItem "$d\tools" -Filter *.ps1|?{$_.Name -ne 'gate.ps1'}|?{(Read-Text $_.FullName) -match 'com\.mancave\.one(?![\w.]*(test|SelfTest|MainActivity))'}|%{$_.Name};if($bad){"names the real app: $($bad -join ', ')"}}

# ---------- 2. the page and its tests, in a hidden browser on this PC
$bp=$null;$sv=$null;$tmp=$null
if($NoBrowser){'app starts clean','search finds the right things (bench)','search walk-through','Explore walk-through','saving survives errors (saver)','saving through the built page'|%{Add-Check $_ 'NOT RUN' '-NoBrowser was given'}}
else{try{
  $exe="${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe","$env:ProgramFiles\Google\Chrome\Application\chrome.exe","${env:ProgramFiles(x86)}\Google\Chrome\Application\chrome.exe"|?{Test-Path $_}|select -First 1
  if(-not $exe){throw 'no Edge or Chrome on this PC'}
  $up=$false;try{[void](Invoke-WebRequest 'http://localhost:8765/draft' -UseBasicParsing -TimeoutSec 5 -Method Head);$up=$true}catch{}
  if(-not $up){$sv=Start-Process powershell.exe -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-File',"`"$d\serve.ps1`"" -WindowStyle Hidden -PassThru;Start-Sleep 2}
  $tmp=Join-Path $env:TEMP ("mc-gate-"+[guid]::NewGuid().ToString('N').Substring(0,8));$port=9377
  $bp=Start-Process $exe -ArgumentList "--headless=new","--remote-debugging-port=$port","--user-data-dir=`"$tmp`"",'--no-first-run','--no-default-browser-check','--disable-sync','--disable-extensions','--disable-component-update','--disable-background-networking','--disable-background-timer-throttling','--disable-renderer-backgrounding','--disable-backgrounding-occluded-windows','--window-size=460,980','about:blank' -PassThru
  $ok=$false;foreach($k in 1..40){try{[void](Invoke-WebRequest "http://127.0.0.1:$port/json/version" -UseBasicParsing -TimeoutSec 2);$ok=$true;break}catch{Start-Sleep -Milliseconds 300}};if(-not $ok){throw 'the hidden browser did not start'}
  function New-Tab([string]$url){$t=(Invoke-WebRequest "http://127.0.0.1:$port/json/new?$url" -Method Put -UseBasicParsing -TimeoutSec 8).Content|ConvertFrom-Json;$c=New-Object MC.Cdp $t.webSocketDebuggerUrl;[void]$c.Cmd('Runtime.enable','{}',5000);[void]$c.Cmd('Log.enable','{}',5000);$c}
  $app=New-Tab 'http://localhost:8765/';$t2=New-Tab 'about:blank';$t3=New-Tab 'about:blank';$t4=New-Tab 'http://localhost:8765/wants'
  $find=Read-Text "$d\find.js";$store=Read-Text "$d\android-app\store.js"
  # three tests start at once in their own tabs; the app tab loads meanwhile
  $jb=$t2.Start('Runtime.evaluate',(New-Eval ("(function(){var F="+(ConvertTo-Js $find)+",B="+(ConvertTo-Js (Read-Text "$d\tests\search-bench.js"))+";var r=(0,eval)(B)(function(){return (0,eval)(F+';FIND')});return {searches:r.searches,missed:r.missed,avgMs:r.avgMs,checkMs:r.with2000.checkMs}})()")))
  $js=$t3.Start('Runtime.evaluate',(New-Eval ("(0,eval)("+(ConvertTo-Js (Read-Text "$d\tests\store-test.js"))+")("+(ConvertTo-Js $store)+")")))
  [void]$t4.Cmd('Page.bringToFront','{}',5000);$jp=$t4.Start('Runtime.evaluate',(New-Eval ("(0,eval)("+(ConvertTo-Js (Read-Text "$d\tests\store-page-test.js"))+")({draft:"+(ConvertTo-Js (Read-Text "$d\draft.html"))+",store:"+(ConvertTo-Js $store)+"})")))
  # the app itself
  $ready=$false;foreach($k in 1..60){try{if((Read-Eval ($app.Cmd('Runtime.evaluate',(New-Eval "(function(){try{var M=document.querySelector('iframe').contentWindow;return !!(M.mancave&&M.mancave.rooms&&M.mancave.rooms.ready())}catch(e){return false}})()"),5000))) -eq $true){$ready=$true;break}}catch{};Start-Sleep -Milliseconds 500}
  Start-Sleep 2;$errs=@();$e=$null;while($app.Events.TryDequeue([ref]$e)){if($e.Contains('"Runtime.exceptionThrown"')){$x=ConvertFrom-Js $e;$errs+=[string]$x.params.exceptionDetails.exception.description}elseif($e.Contains('"Runtime.consoleAPICalled"') -and $e.Contains('"type":"error"')){$x=ConvertFrom-Js $e;$errs+=(($x.params.args|%{[string]$_.value}) -join ' ')}}
  if(-not $ready){Add-Check 'app starts clean' 'FAIL' 'the page never became ready'}elseif($errs){Add-Check 'app starts clean' 'FAIL' ("$($errs.Count) script errors, first: "+$errs[0].Substring(0,[math]::Min(200,$errs[0].Length)))}else{Add-Check 'app starts clean' 'pass'}
  function Wait-Run($task,[int]$ms){if(-not $task){throw 'not started'};if(-not $task.Wait($ms)){throw "no answer within $([int]($ms/1000)) s"};$v=Read-Eval $task.Result;if($null -eq $v){throw 'the test gave no answer'};$v}
  Test-Step 'search finds the right things (bench)' {$r=Wait-Run $jb 90000;$script:benchLine="$($r.searches) searches, $($r.avgMs) ms each, $($r.checkMs) ms with 2,000 things";if(@($r.missed).Count){"missed $(@($r.missed).Count): "+((@($r.missed)|select -First 3|%{ConvertTo-Js $_}) -join ' ')}}
  Test-Step 'saving survives errors (saver)' {$r=Wait-Run $js 90000;$script:saveLine="$($r.ok) of $($r.ran)";if(@($r.failed).Count){"$(@($r.failed).Count) of $($r.ran) failed: "+((@($r.failed)|select -First 3|%{"$($_.name): $($_.why)"}) -join ' | ')}}
  Test-Step 'saving through the built page' {$r=Wait-Run $jp 240000;$script:pageLine="$($r.ok) of $($r.ran)";if(@($r.failed).Count){"$(@($r.failed).Count) of $($r.ran) failed: "+((@($r.failed)|select -First 3|%{"$($_.name): $($_.why)"}) -join ' | ')}}
  # the walk waits on the app's own motion: it runs alone, after the others, with its tab in front (a tab behind another hardly draws)
  $jw=$null;if($ready){foreach($c in $t2,$t3,$t4){$c.Dispose()};[void]$app.Cmd('Page.bringToFront','{}',5000);Start-Sleep -Milliseconds 400;[void]$app.Cmd('Runtime.evaluate',(New-Eval ("(0,eval)("+(ConvertTo-Js (Read-Text "$d\tests\search-walk.js"))+");1")),20000);$jw=$app.Start('Runtime.evaluate',(New-Eval 'walk()'))}
  if($jw){Test-Step 'search walk-through' {$r=Wait-Run $jw 150000;$script:walkLine="$($r.ok) steps";if(@($r.bad).Count){"$(@($r.bad).Count) bad of $($r.ok+@($r.bad).Count): "+((@($r.bad)|select -First 4) -join ' | ')}}}else{Add-Check 'search walk-through' 'NOT RUN' 'the app did not start'}
  if($ready){Test-Step 'Explore walk-through' {$r=Read-Eval ($app.Cmd('Runtime.evaluate',(New-Eval ("(0,eval)("+(ConvertTo-Js (Read-Text "$d\tests\explore-walk.js"))+")(document.querySelector('iframe').contentWindow)")),120000));$script:exLine="$($r.ok) of $($r.ran), 500 finds in $($r.times.front) ms";if(@($r.failed).Count){"$(@($r.failed).Count) of $($r.ran) failed: "+((@($r.failed)|%{"$($_.name): $($_.why)"}) -join ' | ')}}}else{Add-Check 'Explore walk-through' 'NOT RUN' 'the app did not start'}
  foreach($c in $app,$t2,$t3,$t4){$c.Dispose()}
 }catch{Add-Check 'hidden browser' 'FAIL' $_.Exception.Message}
 finally{if($bp){try{Stop-Process -Id $bp.Id -Force -ErrorAction SilentlyContinue}catch{};Get-CimInstance Win32_Process -Filter "Name='msedge.exe' OR Name='chrome.exe'" -ErrorAction SilentlyContinue|?{$_.CommandLine -like "*$tmp*"}|%{try{Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue}catch{}}};if($sv){try{Stop-Process -Id $sv.Id -Force -ErrorAction SilentlyContinue}catch{}};if($tmp -and (Test-Path $tmp)){Start-Sleep -Milliseconds 600;try{Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue}catch{}}}}

# ---------- 3. the phone (test app only)
$adb="$(Split-Path -Parent (Split-Path -Parent $PSScriptRoot))\android-tools\platform-tools\platform-tools\adb.exe";$TEST='com.mancave.one.test'
if(-not $Phone){Add-Check 'phone self test (test app)' 'NOT RUN' 'run with -Phone'}
else{try{
  $apk=Get-Item "$d\android-app\MancaveOne-test.apk";$newer=@('draft.html','android-app\store.js')|?{(Get-Item "$d\$_").LastWriteTime -gt $apk.LastWriteTime};$newer+=@($JAVA|?{$_.LastWriteTime -gt $apk.LastWriteTime}|%{$_.Name})
  if($newer){Add-Check 'test app build is current' 'FAIL' "build the test app again: $($newer -join ', ') changed after it"}else{Add-Check 'test app build is current' 'pass'}
  $s=(& $adb shell "dumpsys power | grep mWakefulness=; dumpsys window | grep -E 'mCurrentFocus|isKeyguardShowing'") -join ' '
  if($s -notmatch 'mWakefulness=Awake' -or $s -match 'isKeyguardShowing=true'){Add-Check 'phone self test (test app)' 'NOT RUN' 'the phone is locked or asleep'}
  elseif($s -notmatch 'launcher' -and $s -notmatch [regex]::Escape("$TEST/")){Add-Check 'phone self test (test app)' 'NOT RUN' 'another app is in front on the phone'}
  else{$u=((& $adb shell "dumpsys package $TEST | grep lastUpdateTime") -join '').Trim() -replace '.*lastUpdateTime=',''
    try{if([datetime]$u -lt $apk.LastWriteTime.AddSeconds(-5)){Add-Check 'phone has the current test build' 'FAIL' "installed $u, built $($apk.LastWriteTime.ToString('yyyy-MM-dd HH:mm:ss')): install it"}else{Add-Check 'phone has the current test build' 'pass'}}catch{Add-Check 'phone has the current test build' 'NOT RUN' "could not read the install time ($u)"}
    $r=(& $adb shell am instrument -w "$TEST/com.mancave.one.SelfTest") -join "`n";$m=[regex]::Match($r,'(\d+) passed, 0 failed')
    if($m.Success){$script:phoneLine="$($m.Groups[1].Value) checks";Add-Check 'phone self test (test app)' 'pass'}else{Add-Check 'phone self test (test app)' 'FAIL' (($r -split "`n"|?{$_ -match 'FAIL|Error|expected|Tests run'}|select -First 4) -join ' | ')}}
 }catch{Add-Check 'phone self test (test app)' 'FAIL' $_.Exception.Message}}

# ---------- result
$fail=@($OUT|?{$_.State -eq 'FAIL'});$nr=@($OUT|?{$_.State -eq 'NOT RUN'})
$lines=@("GATE  $(Get-Date -Format 'yyyy-MM-dd HH:mm')")+@($OUT|%{('{0,-8} {1}{2}' -f $_.State,$_.Check,$(if($_.Detail){"  --  $($_.Detail)"}))})
$extra=@($script:benchLine,$(if($script:saveLine){"saver $($script:saveLine)"}),$(if($script:pageLine){"page saving $($script:pageLine)"}),$(if($script:walkLine){"walk $($script:walkLine)"}),$(if($script:phoneLine){"phone $($script:phoneLine)"}))|?{$_};if($extra){$lines+="numbers: "+($extra -join '; ')}
$lines+=$(if($fail){"NOT READY: $($fail.Count) failed"}elseif($nr){"PASSED what ran. NOT RUN: $(($nr|%{$_.Check}) -join '; ')"}else{'READY: every check passed'})
[void][IO.Directory]::CreateDirectory("$d\audits");[IO.File]::WriteAllText("$d\audits\gate-last.txt",($lines -join "`n")+"`n",(New-Object Text.UTF8Encoding($false)))
$lines
if($fail){exit 1}
