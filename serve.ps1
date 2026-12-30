# Shows the app on a true copy of the phone's screen (screen.html) at http://localhost:8765, the pages alone at /draft /wear /people /notes, search-ideas.html at /search and wants-ideas.html at /wants, on this computer only, so pages can load Spotify covers. It serves those files and nothing else.
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
$pages = @{ '/' = 'screen.html'; '/draft' = 'draft.html'; '/wear' = 'wear.html'; '/people' = 'people.html'; '/notes' = 'notes.html'; '/Roboto.ttf' = 'preview-fonts\Roboto-Regular.ttf'; '/search' = 'search-ideas.html'; '/wants' = 'wants-ideas.html' }
$web = New-Object Net.HttpListener
$web.Prefixes.Add('http://localhost:8765/')
$web.Start()
'ready at http://localhost:8765'
while ($web.IsListening) {
  $c = $web.GetContext()
  try {
    $name = $pages[$c.Request.Url.AbsolutePath]
    if ($name) {
      $b = [IO.File]::ReadAllBytes((Join-Path $dir $name))
      $c.Response.ContentType = if ($name -like '*.ttf') { 'font/ttf' } else { 'text/html; charset=utf-8' }
      $c.Response.Headers.Add('Cache-Control', 'no-store')
      $c.Response.OutputStream.Write($b, 0, $b.Length)
    } else { $c.Response.StatusCode = 404 }
  } catch { } finally { try { $c.Response.Close() } catch { } }
}
