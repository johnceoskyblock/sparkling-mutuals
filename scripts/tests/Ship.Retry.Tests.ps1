#requires -Version 7.0
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
. (Join-Path (Split-Path -Parent $PSScriptRoot) 'ShipTools.ps1')
$repository='johnceoskyblock/sparkling-mutuals'; $api="repos/$repository"; $TimeoutMinutes=1
$downloadFailure="Could not resolve all files for configuration ':26.2:compileClasspath'.`nCould not GET 'https://repo.maven.apache.org/dependency.pom'. Received status code 429 from server: Too Many Requests"
function Assert($value,$message){if(!$value){throw $message}}
function New-Run($attempt,$conclusion='failure'){
    @{id=42;head_sha='abc';head_branch='v5.0.3';event='push';status='completed';conclusion=$conclusion;run_attempt=$attempt;html_url='https://example.invalid/run/42'}
}
function Set-Fixture($runs,$logs){
    $script:fixture=@{runs=@($runs);index=0;logs=$logs;reruns=0;sleeps=0}
}
function Invoke-ShipJson([string[]]$Arguments){
    $route=$Arguments[3]
    if($route -like '*workflows/*'){
        $index=[Math]::Min($script:fixture.index,$script:fixture.runs.Count-1)
        $script:fixture.index++
        return @{workflow_runs=@($script:fixture.runs[$index])}
    }
    if($route -like '*jobs?*'){
        return @(@{jobs=@($script:fixture.logs.Keys | ForEach-Object {@{id=$_;name="target $_";conclusion='failure'}})})
    }
    throw "Unexpected API $route"
}
function Invoke-ShipNative([string]$Program,[string[]]$Arguments){
    if($Program -ne 'gh'){throw 'Unexpected program'}
    if($Arguments[0] -eq 'run'){
        Assert (($Arguments -join ' ') -eq 'run rerun 42 --failed --repo johnceoskyblock/sparkling-mutuals') 'Retry must use failed jobs on the same run'
        $script:fixture.reruns++;return
    }
    if($Arguments[3] -match '/jobs/(\d+)/logs'){
        $log=$script:fixture.logs[$Matches[1]]
        if($null -eq $log){throw 'Logs unavailable'}
        return $log
    }
    throw 'Unexpected native command'
}
function Start-Sleep {param($Seconds) $script:fixture.sleeps++; if($script:fixture.sleeps -gt 20){throw 'Unexpected polling loop'}}
function Wait-Fixture {Wait-ShipWorkflow 'release.yml' 'abc' 'v5.0.3' 'push'}
function Expect-Stop {
    try{Wait-Fixture | Out-Null}catch{if($_.Exception.Message -match 'no failure bypass'){return};throw}
    throw 'Expected shipping to stop'
}
foreach($status in 429,502,503,504){
    Assert (Test-ShipDependencyDownloadFailure ($downloadFailure.Replace('429',"$status"))) "Expected HTTP $status to qualify"
}
Assert (!(Test-ShipDependencyDownloadFailure 'Received status code 429 from server')) 'Unrelated HTTP failures must stop'
Assert (!(Test-ShipDependencyDownloadFailure "$downloadFailure`nAssertionFailedError")) 'Tests must stop'
Assert (!(Test-ShipDependencyDownloadFailure "$downloadFailure`nCompilation error")) 'Compiler failures must stop'
Assert (!(Test-ShipDependencyDownloadFailure ($downloadFailure.Replace('429','404')))) 'Missing dependencies must stop'
Set-Fixture @((New-Run 1),(New-Run 1),(New-Run 2 'success')) @{'1'=$downloadFailure}
Assert ((Wait-Fixture) -eq 'https://example.invalid/run/42') 'Expected successful recovery'
Assert ($script:fixture.reruns -eq 1) 'Stale attempt must not cause repeated reruns'
Set-Fixture @((New-Run 1),(New-Run 2),(New-Run 3)) @{'1'=$downloadFailure}
Expect-Stop
Assert ($script:fixture.reruns -eq 2) 'Retries must stop after two'
Set-Fixture @((New-Run 1)) @{'1'=$downloadFailure;'2'='AssertionFailedError'}
Expect-Stop
Assert ($script:fixture.reruns -eq 0) 'Mixed failures must not retry'
Set-Fixture @((New-Run 1)) @{'1'=$null}
Expect-Stop
Assert ($script:fixture.reruns -eq 0) 'Missing logs must not retry'
Write-Host 'PASS: Dependency retry classification, stale attempts, retry limit, mixed failures and unavailable logs.'
