# Does Google Search grounding work on the free tier through the plain text models? GEMINI_API_KEY from the environment.
$h = @{ 'x-goog-api-key' = $env:GEMINI_API_KEY }
foreach ($m in 'gemini-3.1-flash-lite', 'gemini-3.5-flash-lite', 'gemini-flash-lite-latest') {
    $body = @{ contents = @(@{ role = 'user'; parts = @(@{ text = 'What is the weather in Mumbai right now? One short sentence.' }) }); tools = @(@{ google_search = @{} }) } | ConvertTo-Json -Depth 8
    $t = Get-Date
    try {
        $r = Invoke-RestMethod -Method Post -Uri "https://generativelanguage.googleapis.com/v1beta/models/$($m):generateContent" -Headers $h -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 40
        Write-Output ('{0,-26} {1:N1}s  {2}' -f $m, ((Get-Date) - $t).TotalSeconds, $r.candidates[0].content.parts[0].text)
    } catch { $msg = ($_.ErrorDetails.Message -replace '\s+', ' '); if ($msg.Length -gt 120) { $msg = $msg.Substring(0, 120) }; Write-Output ('{0,-26} ERR {1} {2}' -f $m, $_.Exception.Response.StatusCode.value__, $msg) }
}
