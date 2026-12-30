# Sets wear.html, people.html and notes.html into draft.html as sections. Run by build.ps1 draft.
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path; $utf = New-Object Text.UTF8Encoding($false)
function Edit-Once([string]$t, [string]$a, [string]$b) { $n = ($t.Length - $t.Replace($a, '').Length) / $a.Length; if ($n -ne 1) { throw "found $n times: $a" }; $t.Replace($a, $b) }
$fit = '<style>html,body{height:100%;overflow:hidden}body{display:block!important}#app{width:100%!important;height:100%!important;border-radius:0!important}#bar,#mode,#nav{display:none!important}h1{text-transform:uppercase}*{-webkit-tap-highlight-color:transparent}</style>'
$own = @{ wear = ''; people = '<style>#app{--foot:98px!important}</style>'; notes = '' }
$list = @()
foreach ($n in 'wear', 'people', 'notes') {
  $h = [IO.File]::ReadAllText("$here\$n.html").Replace("`r`n", "`n")
  $h = Edit-Once $h '</head>' ($fit + $own[$n] + '</head>')
  if ($n -eq 'wear') { $h = Edit-Once $h 'var LOOKS=[];' "var LOOKS=[];W=parent.keep('wear',W,function(){return W},['k','s','c','o','w','l','img']);"; $h = Edit-Once $h 'window.demo={W:W,' "window.demo={pair:function(a,b){PAIRS[PAIR]=['','',a,b];wake()},W:W," }
  if ($n -eq 'people') {
    $h = Edit-Once $h "var deck=`$('deck'),say=`$('say'),n=W.length" "W=parent.keep('people',W,function(){return W},['t','n','h','c','g','b','d','img','f','rb']);var deck=`$('deck'),say=`$('say'),n=W.length"
    $h = $h.Replace('sessionStorage', 'localStorage').Replace('color:#b4ff00', 'color:var(--acc)').Replace('2px #b4ff00', '2px var(--acc)')
  }
  if ($n -eq 'notes') { $h = Edit-Once $h '/* ---------- the wall of cards ---------- */' "N=parent.keep('notes',N,function(){return N},['t','l','g','pin','img']);" }
  $list += '"' + $n + '":' + (ConvertTo-Json $h -Compress).Replace('</', '<\/').Replace('<!--', '\u003c!--')
}
$f = "$here\draft.html"; $t = Edit-Once ([IO.File]::ReadAllText($f)) '/*ROOMS*/null' ('{' + ($list -join ',') + '}')
[IO.File]::WriteAllText($f, $t, $utf)
"joined wear, people and notes into draft.html, $([math]::Round((Get-Item $f).Length/1KB)) KB"