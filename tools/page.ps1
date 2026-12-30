# Runs JavaScript inside the test app over USB and prints the answer.
param([string]$js)
$ErrorActionPreference='Stop'

$adb="$(Split-Path -Parent (Split-Path -Parent $PSScriptRoot))\android-tools\platform-tools\platform-tools\adb.exe"
$appId=((& $adb shell pidof com.mancave.one.test) -join '').Trim();& $adb forward tcp:9333 "localabstract:webview_devtools_remote_$appId"|Out-Null
$d=(Invoke-WebRequest 'http://127.0.0.1:9333/json' -UseBasicParsing -TimeoutSec 8).Content|ConvertFrom-Json;$url=@($d|?{$_.type -eq 'page'})[0].webSocketDebuggerUrl
$w=New-Object Net.WebSockets.ClientWebSocket;$c=(New-Object Threading.CancellationTokenSource 45000).Token;[void]$w.ConnectAsync([uri]$url,$c).GetAwaiter().GetResult()
$m=@{id=1;method='Runtime.evaluate';params=@{expression="(async()=>{const W=m=>new Promise(r=>setTimeout(r,m));$js})()";awaitPromise=$true;returnByValue=$true;userGesture=$true}}|ConvertTo-Json -Depth 5 -Compress
[void]$w.SendAsync([ArraySegment[byte]][Text.Encoding]::UTF8.GetBytes($m),'Text',$true,$c).GetAwaiter().GetResult()
$b=New-Object byte[] 65536;$o=New-Object Text.StringBuilder;do{$r=$w.ReceiveAsync([ArraySegment[byte]]$b,$c).GetAwaiter().GetResult();[void]$o.Append([Text.Encoding]::UTF8.GetString($b,0,$r.Count))}until($r.EndOfMessage)
$w.Dispose();$x=$o.ToString()|ConvertFrom-Json;if($x.result.exceptionDetails){'ERROR '+$x.result.exceptionDetails.exception.description}else{$x.result.result.value|ConvertTo-Json -Depth 6 -Compress}