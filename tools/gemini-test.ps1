# Which Gemini models answer for this key, and how fast: 3 short requests each. The key comes from the environment
# (GEMINI_API_KEY), never from this file.
$h = @{ 'x-goog-api-key' = $env:GEMINI_API_KEY }
$sys = 'You are AT, a cute robot girl. Reply as JSON with keys say (a short spoken reply) and emotion (one word).'
$models = if ($args.Count) { $args } else { @('gemini-flash-lite-latest', 'gemini-3.1-flash-lite', 'gemini-3.5-flash-lite', 'gemini-flash-latest', 'gemini-2.5-flash', 'gemini-3.6-flash') }
foreach ($m in $models) {
    $res = @()
    foreach ($k in 1..3) {
        $body = @{
            contents = @(@{ role = 'user'; parts = @(@{ text = 'Hi AT, how are you today?' }) })
            systemInstruction = @{ parts = @(@{ text = $sys }) }
            generationConfig = @{ responseMimeType = 'application/json'; maxOutputTokens = 300 }
        } | ConvertTo-Json -Depth 8
        $t = Get-Date
        try {
            $null = Invoke-RestMethod -Method Post -Uri "https://generativelanguage.googleapis.com/v1beta/models/$($m):generateContent" -Headers $h -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 40
            $res += ('{0:N1}s' -f ((Get-Date) - $t).TotalSeconds)
        } catch {
            $res += ('ERR ' + $_.Exception.Response.StatusCode.value__)
        }
    }
    Write-Output ('{0,-26} {1}' -f $m, ($res -join '  '))
}
