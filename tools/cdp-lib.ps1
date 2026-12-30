# A small client for a browser's debugging door (the same one perf-lib.ps1 uses for the test app). Used by gate.ps1 with a hidden browser on this PC only.
if(-not ('MC.Cdp' -as [type])){Add-Type -TypeDefinition @'
using System;using System.Text;using System.Threading;using System.Threading.Tasks;using System.Collections.Generic;using System.Collections.Concurrent;using System.Net.WebSockets;using System.IO;
namespace MC{public class Cdp:IDisposable{
 ClientWebSocket w=new ClientWebSocket();int id=0;object gate=new object();Dictionary<int,TaskCompletionSource<string>> wait=new Dictionary<int,TaskCompletionSource<string>>();
 public ConcurrentQueue<string> Events=new ConcurrentQueue<string>();
 public Cdp(string url){w.Options.KeepAliveInterval=TimeSpan.FromSeconds(20);w.ConnectAsync(new Uri(url),CancellationToken.None).Wait(8000);Task.Run(()=>Read());}
 async Task Read(){var b=new byte[1<<18];try{while(w.State==WebSocketState.Open){var m=new MemoryStream();WebSocketReceiveResult r;do{r=await w.ReceiveAsync(new ArraySegment<byte>(b),CancellationToken.None);m.Write(b,0,r.Count);}while(!r.EndOfMessage);
   var s=Encoding.UTF8.GetString(m.ToArray());if(s.StartsWith("{\"id\":")){int e=6;while(char.IsDigit(s[e]))e++;int k=int.Parse(s.Substring(6,e-6));TaskCompletionSource<string> t;lock(gate){if(wait.TryGetValue(k,out t))wait.Remove(k);}if(t!=null)t.TrySetResult(s);}else Events.Enqueue(s);}}catch(Exception x){lock(gate){foreach(var t in wait.Values)t.TrySetException(x);wait.Clear();}}}
 public Task<string> Start(string method,string pars){var t=new TaskCompletionSource<string>();int k;lock(gate){k=++id;wait[k]=t;}var s="{\"id\":"+k+",\"method\":\""+method+"\",\"params\":"+(string.IsNullOrEmpty(pars)?"{}":pars)+"}";lock(w){w.SendAsync(new ArraySegment<byte>(Encoding.UTF8.GetBytes(s)),WebSocketMessageType.Text,true,CancellationToken.None).Wait();}return t.Task;}
 public string Cmd(string method,string pars,int ms){var t=Start(method,pars);if(!t.Wait(ms))throw new TimeoutException(method);return t.Result;}
 public void Dispose(){try{w.Dispose();}catch{}}
}}
'@}
Add-Type -AssemblyName System.Web.Extensions
$script:JZ=New-Object Web.Script.Serialization.JavaScriptSerializer;$script:JZ.MaxJsonLength=[int]::MaxValue;$script:JZ.RecursionLimit=400
function ConvertTo-Js($o){$script:JZ.Serialize($o)}
function ConvertFrom-Js([string]$s){$script:JZ.DeserializeObject($s)}
# the parameters for running one piece of JavaScript and waiting for its answer
function New-Eval([string]$js){ConvertTo-Js @{expression=$js;awaitPromise=$true;returnByValue=$true;userGesture=$true}}
# reads the answer of a finished run: the value, or throws with the script's own error
function Read-Eval([string]$answer){$x=ConvertFrom-Js $answer;if($x.result.exceptionDetails){$e=$x.result.exceptionDetails;$m=if($e.exception -and $e.exception.description){$e.exception.description}else{$e.text};throw "script error: $m"};$x.result.result.value}
