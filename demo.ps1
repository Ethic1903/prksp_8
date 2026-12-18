$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$evidence = Join-Path $PSScriptRoot 'evidence'
New-Item -ItemType Directory -Force $evidence | Out-Null
function Save-Step($Name, $Lines) {
    $Lines | Out-File -FilePath "$evidence/$Name.txt" -Width 230 -Encoding utf8
    $Lines | Out-Host
}
function Check-Docker {
    if ($LASTEXITCODE -ne 0) { throw "Docker command failed (exit $LASTEXITCODE)" }
}
function Check-Http($url) {
    for ($i=0; $i -lt 60; $i++) {
        try { return (Invoke-RestMethod $url -TimeoutSec 5 -Headers $headers) }
        catch { Start-Sleep -Seconds 2 }
    }
    throw "Timeout: $url"
}
function Post-Json($url,$obj) {
    $raw = [Text.Encoding]::UTF8.GetBytes(($obj | ConvertTo-Json -Compress))
    Invoke-RestMethod -Uri $url -Method Post -Body $raw -ContentType 'application/json; charset=utf-8' -TimeoutSec 15 -Headers $headers
}
docker compose up -d --build --wait --wait-timeout 330
Check-Docker
$state = docker compose ps
Check-Docker
Save-Step '01-containers' $state
$port = if ($env:GATEWAY_PORT) { $env:GATEWAY_PORT } else { 8508 }
$base = "http://127.0.0.1:$port/api"
$rid = 'lab8-' + [guid]::NewGuid().ToString('N').Substring(0,10)
$headers = @{'X-Request-ID'=$rid}
$inputOrder = @{productId=1;quantity=2;address="Moscow, Lesnaya 7"}
$product = Check-Http "$base/suppliers/products/1"
$order = Post-Json "$base/orders" $inputOrder
if (!$order.id -or $order.total -ne 251) { throw 'Unexpected order' }
$endpoint = "$base/deliveries/$($order.id)"
$delivery = Check-Http $endpoint
if ($delivery.orderId -ne $order.id) {throw 'Wrong delivery'}
Save-Step '02-order' @("X-Request-ID: $rid","GET $base/suppliers/products/1",($product|ConvertTo-Json -Compress),"POST $base/orders",($order|ConvertTo-Json -Compress),"GET $endpoint",($delivery|ConvertTo-Json -Compress))
$logs = docker compose logs --no-color --tail 200 gateway orders supplier delivery | Where-Object {$_ -match $rid}
Check-Docker
Save-Step '03-trace' $logs
foreach ($fragment in 'created order=','check product=','RabbitMQ published','RabbitMQ consumed','POST /api/orders') {
    if (-not ($logs -match $fragment)) {throw "Missing in trace: $fragment"}
}
$mq = docker compose exec -T broker rabbitmqctl list_queues name messages consumers
Check-Docker
Save-Step '04-broker' (@($logs|Where-Object {$_ -match 'RabbitMQ'}) + @($mq))
$sub = Start-Job -ArgumentList $endpoint,$rid -ScriptBlock {
    param($url,$request)
    $client=(Get-Command curl.exe,curl -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
    & $client -fsSN --max-time 30 -H "X-Request-ID: $request" "$url/events"
}
try {
    Start-Sleep 3
    foreach ($s in 'IN_TRANSIT','DELIVERED') {
        $res=Invoke-RestMethod "$endpoint/status/$s" -Headers $headers -Method Put -TimeoutSec 10
        if ($res.status -ne $s){throw 'Unexpected state'}
        Start-Sleep 2
    }
    $stream=Receive-Job $sub -Wait
    Save-Step '05-events' (@("GET $endpoint/events") + @($stream))
    if (($stream -join ' ') -notmatch 'DELIVERY_CREATED.*IN_TRANSIT.*DELIVERED') {throw 'Failed SSE check'}
} finally { Remove-Job -Job $sub -Force }
try {
    docker compose stop supplier
    Check-Docker
    $rows = @('docker compose stop supplier',"POST $base/orders")
    1..4 | ForEach-Object {
        $timer = [Diagnostics.Stopwatch]::StartNew()
        $client=(Get-Command curl.exe,curl -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
        $result = & $client -sS --max-time 12 -w ' HTTP %{http_code}' -H 'Content-Type: application/json' -H "X-Request-ID: failure-$_" --data-binary '@demo-order.json' "$base/orders"
        if ($result -notmatch '503') {throw "Expected 503: $result"}
        $rows += "Attempt $_ ($($timer.ElapsedMilliseconds) ms): $result"
    }
    Save-Step '06-outage' $rows
} finally {
    docker compose start supplier
    Check-Docker
}
Start-Sleep 10
$null=Check-Http "$base/suppliers/products/1"
$headers = @{'X-Request-ID'="recover-$rid"}
$recovered = Post-Json "$base/orders" $inputOrder
if (!$recovered.id) {throw 'Recovery failed'}
Save-Step '07-recovery' @("docker compose start supplier","POST $base/orders",($recovered|ConvertTo-Json -Compress))
Write-Host "Lab 08 completed. Supplier restored."
