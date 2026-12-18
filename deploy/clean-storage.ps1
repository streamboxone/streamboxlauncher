# Frees space on a box in the ways the StreamBox Storage app can't: removes an old profile, and clears the data of three
# parts of Android. With only an address it changes nothing: it shows the free space, the profiles and their apps.
#
#   clean-storage.bat <box ip[:port]>                     look only
#   clean-storage.bat <box ip[:port]> -RemoveProfile 10   remove that old profile, its apps and their data
#   clean-storage.bat <box ip[:port]> -ClearSpeech        erase Text-to-Speech's downloaded voices
#   clean-storage.bat <box ip[:port]> -ClearGuide         erase the TV guide and the channels apps added to Home
#   clean-storage.bat <box ip[:port]> -ClearPlayServices  erase Google Play Services' data: can affect sign-ins and casting
#
# Each one asks first, and only goes ahead when the words it shows are typed. None of them can be undone.
param(
    [Parameter(Mandatory = $true, Position = 0)][string]$Address,
    [int]$RemoveProfile = -1,
    [switch]$ClearSpeech,
    [switch]$ClearGuide,
    [switch]$ClearPlayServices
)
$ErrorActionPreference = 'Continue'

# Kept the same as Protect.java in addons/streambox-storage.
$protected = @('com.gathin.tvhome', 'ca.techshop.streamboxupdates', 'com.orbit.tv', 'com.streambox.support',
    'com.streambox.support.dev', 'ca.techshop.streamboxstorage', 'com.carriez.flutter_hbb')
# The only kind of profile this removes: the extra ones Google TV makes. Not a work profile or a full second user.
$profileType = 'com.android.tv.profile'
$here = $PSScriptRoot

function Stop-Here([string]$why) {
    Write-Host ''
    Write-Host "STOPPED: $why" -ForegroundColor Yellow
    exit 1
}
function Step([string]$what) { Write-Host "== $what" -ForegroundColor Cyan }

$adb = @(
    (Join-Path $here 'platform-tools\adb.exe'),
    (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe')
) | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $adb) { $found = Get-Command adb -ErrorAction SilentlyContinue; if ($found) { $adb = $found.Source } }
if (-not $adb) {
    Stop-Here 'adb was not found. Get Android platform-tools from https://developer.android.com/tools/releases/platform-tools and unzip it into this folder.'
}

$dev = if ($Address -match ':') { $Address } else { "${Address}:5555" }
function Adb { (& $adb -s $dev @args 2>&1 | ForEach-Object { "$_" }) -join "`n" }
# -n: without it adb shell reads the keyboard, and swallows the answer typed to a question below.
function Box { (Adb shell -n @args).Trim() }

function Free-MB {
    $last = @((Box df -k /data) -split "`n")[-1].Trim() -split '\s+'
    $kb = 0L
    if ($last.Count -ge 4 -and [long]::TryParse($last[3], [ref]$kb)) { return [math]::Round($kb / 1024) }
    return $null
}

# Every profile on the box. An answer that isn't a list of them stops the script: nothing is decided on a guess.
function Profiles {
    $users = @()
    foreach ($line in ((Box pm list users) -split "`n")) {
        if ($line -match 'UserInfo\{(\d+):(.*):([0-9a-fA-F]+)\}(.*)$') {
            $users += [pscustomobject]@{ Id = [int]$Matches[1]; Name = $Matches[2]; Running = ($Matches[4] -match 'running') }
        }
    }
    if (@($users | Where-Object { $_.Id -eq 0 }).Count -ne 1) { Stop-Here 'could not read the list of profiles.' }
    return $users
}

# The apps someone installed in a profile.
function Apps-Of([int]$id) {
    $apps = @()
    foreach ($line in ((Box pm list packages -3 --user $id) -split "`n")) {
        $line = $line.Trim()
        if (-not $line) { continue }
        if ($line -notmatch '^package:([A-Za-z0-9_.]+)$') { Stop-Here "could not read the apps in profile ${id}: $line" }
        $apps += $Matches[1]
    }
    return @($apps | Sort-Object)
}

function Type-Of([int]$id) {
    $inside = $false
    foreach ($line in ((Box dumpsys user) -split "`n")) {
        if ($line -match 'UserInfo\{(\d+):') { $inside = ([int]$Matches[1] -eq $id); continue }
        if ($inside -and $line -match '^\s*Type:\s*(\S+)') { return $Matches[1] }
    }
    return ''
}

# How many accounts are signed in there; null when Android doesn't say. Only the number: never the names.
function Accounts-Of([int]$id) {
    $inside = $false
    foreach ($line in ((Box dumpsys account) -split "`n")) {
        if ($line -match 'UserInfo\{(\d+):') { $inside = ([int]$Matches[1] -eq $id); continue }
        if ($inside -and $line -match '^\s*Accounts:\s*(\d+)') { return [int]$Matches[1] }
    }
    return $null
}

# Why this profile may not be removed, or nothing. Asked again right before the removal.
function Refusal([int]$id) {
    if ($id -le 0) { return 'profile 0 is the main one, and is never removed.' }
    $user = @(Profiles | Where-Object { $_.Id -eq $id })
    if ($user.Count -ne 1) { return "there is no profile $id on this box." }
    $current = -1
    if (-not [int]::TryParse((Box am get-current-user), [ref]$current) -or $current -lt 0) { return 'could not read which profile is in use.' }
    if ($current -eq $id) { return "profile $id is in use now." }
    # A Google TV profile can be in use while Android still calls profile 0 the current one, so running counts as in use.
    if ($user[0].Running) { return "profile $id is running, so someone may be using it. Switch to the main profile, restart the box and try again." }
    $type = Type-Of $id
    if ($type -ne $profileType) { return "profile $id is of type '$type'. Only $profileType profiles are removed." }
    $main = Apps-Of 0
    $only = @(Apps-Of $id | Where-Object { $main -notcontains $_ -and $protected -contains $_ })
    if ($only.Count) { return "a protected app is only in profile ${id}: $($only -join ', '). Install it in the main profile first." }
    return $null
}

function Confirmed([string]$words) {
    $typed = Read-Host "This can't be undone. Type  $words  to go ahead, or press Enter to skip"
    return ("$typed".Trim() -ceq $words)
}

function Show-Freed($before) {
    $after = Free-MB
    if ($null -ne $before -and $null -ne $after) { Write-Host "Free space: $before MB before, $after MB now" }
}

Step "Connecting to $dev"
Write-Host (& $adb connect $dev 2>&1 | ForEach-Object { "$_" })
$state = (Adb get-state).Trim()
if ($state -ne 'device') {
    Stop-Here "the box answered '$state'. Check the address and port, and approve this PC on the TV. Wireless debugging needs pairing first: see README.txt."
}
$free = Free-MB
Write-Host "$(Box getprop ro.product.model), Android $(Box getprop ro.build.version.release): $(if ($null -eq $free) { 'free space unknown' } else { "$free MB free" })"

Step 'Profiles'
$users = @(Profiles)
$main = @(Apps-Of 0)
Write-Host "0: the main profile, $($main.Count) installed apps"
foreach ($user in ($users | Where-Object { $_.Id -ne 0 })) {
    $apps = @(Apps-Of $user.Id)
    $only = @($apps | Where-Object { $main -notcontains $_ })
    $accounts = Accounts-Of $user.Id
    Write-Host "$($user.Id): $($user.Name)$(if ($user.Running) { ', RUNNING' }), $($apps.Count) installed apps, $(if ($null -eq $accounts) { 'accounts unknown' } else { "$accounts accounts signed in" })"
    Write-Host "   Only in this profile: $(if ($only.Count) { $only -join ', ' } else { 'none' })"
    Write-Host "   Also in the main profile: $($apps.Count - $only.Count)"
    $why = Refusal $user.Id
    if ($why) { Write-Host "   Can't be removed: $why" -ForegroundColor Yellow }
    else { Write-Host "   To remove it: -RemoveProfile $($user.Id)" }
}
if ($users.Count -eq 1) { Write-Host 'No old profiles.' }

$failed = $false

if ($PSBoundParameters.ContainsKey('RemoveProfile')) {
    Step "Removing profile $RemoveProfile"
    $why = Refusal $RemoveProfile
    if ($why) { Stop-Here "$why Nothing was removed." }
    $user = @(Profiles | Where-Object { $_.Id -eq $RemoveProfile })[0]
    $only = @(Apps-Of $RemoveProfile | Where-Object { $main -notcontains $_ })
    $accounts = Accounts-Of $RemoveProfile
    Write-Host "This erases profile $RemoveProfile ($($user.Name)): its settings, sign-ins and app data."
    if ($only.Count) { Write-Host "These apps are only there, so they leave the box: $($only -join ', ')" }
    Write-Host 'Apps and data in the main profile stay.'
    if ($user.Name -ne 'new_user') { Write-Host "WARNING: it has a name of its own, so it may be someone's, such as a child's profile. Ask first." -ForegroundColor Yellow }
    if ($null -eq $accounts) { Write-Host 'WARNING: could not read whether an account is signed in there.' -ForegroundColor Yellow }
    elseif ($accounts -gt 0) { Write-Host "WARNING: $accounts accounts are signed in there, so someone may use it. Ask first." -ForegroundColor Yellow }
    if (-not (Confirmed "remove $RemoveProfile")) { Write-Host 'Skipped. Nothing was removed.' }
    else {
        # The box may have changed while the question was open.
        $why = Refusal $RemoveProfile
        if ($why) { Stop-Here "$why Nothing was removed." }
        $before = Free-MB
        $answer = Box pm remove-user $RemoveProfile
        # Android can finish this a little after it answers.
        $gone = $false
        foreach ($try in 1..15) {
            if (-not @(Profiles | Where-Object { $_.Id -eq $RemoveProfile }).Count) { $gone = $true; break }
            Start-Sleep -Seconds 2
        }
        if ($gone) {
            Write-Host "Profile ${RemoveProfile}: removed" -ForegroundColor Green
            $now = @(Apps-Of 0)
            $missing = @($main | Where-Object { $now -notcontains $_ })
            if ($missing.Count) { Write-Host "WARNING: no longer in the main profile: $($missing -join ', ')" -ForegroundColor Yellow; $failed = $true }
            else { Write-Host "Main profile: all $($main.Count) apps still there" }
        } else { Write-Host "Profile ${RemoveProfile}: STILL THERE ($answer)" -ForegroundColor Yellow; $failed = $true }
        Show-Freed $before
        if ($gone) { Write-Host 'Android goes on deleting for a while after this. Run the script again in a minute, with only the address, to see the space it freed.' }
    }
}

# The only packages this ever clears.
$clears = @()
if ($ClearSpeech) { $clears += , @('Text-to-Speech', 'com.google.android.tts', 'clear speech',
        'Erases downloaded voices. Spoken answers and the screen reader may be silent or sound different until Android downloads a voice again.') }
if ($ClearGuide) { $clears += , @('TV guide', 'com.android.providers.tv', 'clear guide',
        'Erases the TV guide, and the channels and Watch next items that apps added to Home. Apps add theirs back as they are opened. Channels from a tuner may need a new scan.') }
if ($ClearPlayServices) { $clears += , @('Google Play Services', 'com.google.android.gms', 'clear play services',
        "WARNING: apps may ask to sign in again, and casting, the Play Store and other Google features may stop working until the box restarts and sets itself up again. Have the Google account password ready. Some of the space fills up again. Only for a box that is badly short of space.") }
foreach ($clear in $clears) {
    $name, $pkg, $words, $effect = $clear
    Step "Clearing $name"
    Write-Host $effect -ForegroundColor $(if ($effect.StartsWith('WARNING')) { 'Yellow' } else { 'Gray' })
    if (-not (Confirmed $words)) { Write-Host 'Skipped. Nothing was cleared.'; continue }
    $before = Free-MB
    $answer = Box pm clear --user 0 $pkg
    if ($answer -eq 'Success') { Write-Host "${name}: cleared" -ForegroundColor Green }
    else { Write-Host "${name}: NOT CLEARED ($answer)" -ForegroundColor Yellow; $failed = $true }
    Show-Freed $before
    if ($ClearPlayServices -and $pkg -eq 'com.google.android.gms') { Write-Host 'Now restart the box, then check the Play Store, casting and the Google account on it.' }
}

Write-Host ''
Write-Host 'Done. Turn off Wireless debugging and USB debugging on the box when you are finished with it.'
if ($failed) { exit 1 }
exit 0
