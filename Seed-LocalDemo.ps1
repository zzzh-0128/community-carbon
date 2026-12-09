$ErrorActionPreference = 'Stop'
$settingsPath = Join-Path $PSScriptRoot '.local/settings.json'
$settings = Get-Content -Raw -Encoding UTF8 -LiteralPath $settingsPath | ConvertFrom-Json
if (!$settings.demoPassword) {
    $settings | Add-Member -NotePropertyName demoPassword -NotePropertyValue ('Demo!'+[guid]::NewGuid().ToString('N').Substring(0,12)) -Force
    $settings | ConvertTo-Json | Set-Content -LiteralPath $settingsPath -Encoding UTF8
}
$api = 'http://127.0.0.1:8080/api'
function Call-Api($Method, $Path, $Token, $Body) {
    $parameters = @{ Method=$Method; Uri=($api+$Path); TimeoutSec=15; Headers=@{} }
    if ($Token) { $parameters.Headers.Authorization = 'Bearer '+$Token }
    if ($null -ne $Body) {
        $parameters.ContentType = 'application/json; charset=utf-8'
        $parameters.Body = [Text.Encoding]::UTF8.GetBytes(($Body | ConvertTo-Json -Depth 8))
    }
    $result = Invoke-RestMethod @parameters
    return $result
}
function Demo-Session($Username) {
    try {
        Call-Api 'POST' '/accounts' '' @{ username=$Username; password=$settings.demoPassword } | Out-Null
    } catch {
        if ([int]$_.Exception.Response.StatusCode -ne 409) { throw }
    }
    (Call-Api 'POST' '/sessions' '' @{ username=$Username; password=$settings.demoPassword }).token
}
$operator = (Call-Api 'POST' '/sessions' '' @{ username=$settings.adminUsername; password=$settings.adminPassword }).token
$owner = Demo-Session 'demo_owner'
$resident = Demo-Session 'demo_resident'
$community = @(Call-Api 'GET' '/communities' $owner $null) | Where-Object name -eq '青禾演示社区' | Select-Object -First 1
if (!$community) {
    $application = @(Call-Api 'GET' '/community-applications' $owner $null) | Where-Object { $_.name -eq '青禾演示社区' -and $_.status -eq 'PENDING' } | Select-Object -First 1
    if (!$application) {
        $application = Call-Api 'POST' '/community-applications' $owner @{ name='青禾演示社区'; description='用于本地体验活动、积分及实物兑换的演示社区'; contact='演示服务中心' }
    }
    $approved = Call-Api 'POST' ("/platform/community-applications/"+$application.id+"/decision") $operator @{ approved=$true }
    $community = @{ id=$approved.communityId }
}
$id = $community.id
$membership = Call-Api 'GET' '/me/membership' $resident $null
if (!$membership.communityId) {
    $application = $membership.pending
    if (!$application) { $application = Call-Api 'POST' ("/communities/$id/member-applications") $resident $null }
    Call-Api 'POST' ("/admin/communities/$id/member-applications/"+$application.id+"/decision") $owner @{ approved=$true } | Out-Null
    $membership = Call-Api 'GET' '/me/membership' $resident $null
}
if ($membership.communityId -ne $id) { throw '演示居民已有其他归属，请使用现有演示账号数据。' }
$base = "/admin/communities/$id"
$rule = @(Call-Api 'GET' ($base+'/rules') $owner $null) | Where-Object category -eq '旧物回收' | Select-Object -First 1
if (!$rule) {
    $rule = Call-Api 'POST' ($base+'/rules') $owner @{ category='旧物回收'; unit='千克'; coefficient=0.56; basis='本地演示系数，用于验证计算流程'; basePoints=2; pointsPerKg=10; dailyLimit=20; monthlyLimit=500 }
}
if (!(@(Call-Api 'GET' ($base+'/activities') $owner $null) | Where-Object title -eq '周末旧物回收')) {
    $now = [TimeZoneInfo]::ConvertTimeBySystemTimeZoneId([DateTime]::UtcNow,'China Standard Time')
    Call-Api 'POST' ($base+'/activities') $owner @{ title='周末旧物回收'; description='把可回收旧物送到社区服务中心，报名后提交数量和现场照片。'; startsAt=$now.AddDays(-1).ToString('s'); endsAt=$now.AddDays(30).ToString('s'); signupDeadline=$now.AddDays(7).ToString('s'); proofRequirement='上传回收现场的 PNG 或 JPEG 照片'; ruleVersionId=$rule.id } | Out-Null
}
if (!(@(Call-Api 'GET' ($base+'/rewards') $owner $null) | Where-Object name -eq '环保购物袋')) {
    Call-Api 'POST' ($base+'/rewards') $owner @{ name='环保购物袋'; description='可重复使用的社区环保购物袋'; points=10; stock=20; onShelf=$true; instructions='请到社区服务中心，出示 App 内兑换订单领取。' } | Out-Null
}
Call-Api 'POST' '/admin/point-adjustments' $owner @{ communityId=$id; membershipId=$membership.membershipId; delta=100; reason='本地演示初始积分'; requestId='local-demo-initial-points' } | Out-Null
Write-Output '演示数据已就绪。负责人账号 demo_owner，居民账号 demo_resident。密码见 .local/settings.json 中的 demoPassword。'
