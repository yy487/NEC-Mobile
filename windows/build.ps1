#requires -Version 7.4
param(
    [ValidateSet('Debug','Release')] [string]$Configuration='Release',
    [switch]$Check,
    [switch]$Portable,
    [switch]$SelfContained,
    [string]$NativeDirectory,
    [string]$TempRoot,
    [string]$OutputDirectory
)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$repo=Split-Path -Parent $PSScriptRoot
if (!$TempRoot) {
    $common=git -C $repo rev-parse --path-format=absolute --git-common-dir
    $owner=Split-Path -Parent $common
    if ((Split-Path -Leaf $owner) -eq 'main' -and (Test-Path -LiteralPath "$owner/../AGENTS.md")) {
        $owner=Split-Path -Parent $owner
    }
    $TempRoot=Join-Path $owner 'temp/windows-build'
}
$TempRoot=[IO.Path]::GetFullPath($TempRoot)
$native=Join-Path $TempRoot 'build'
$out=if($OutputDirectory) { [IO.Path]::GetFullPath($OutputDirectory) } else {
    Join-Path $PSScriptRoot "bin/$Configuration/net10.0-windows"
}
$env:TEMP=$env:TMP=$env:TMPDIR=[IO.Directory]::CreateDirectory("$TempRoot/tools").FullName
$env:DOTNET_CLI_HOME=[IO.Directory]::CreateDirectory("$TempRoot/dotnet").FullName
$env:DOTNET_ADD_GLOBAL_TOOLS_TO_PATH='0'
$env:MSBUILDDISABLENODEREUSE='1'
$env:NUGET_PACKAGES="$repo/.cache/windows/packages"
$env:NUGET_HTTP_CACHE_PATH="$TempRoot/nuget-cache"
$env:NUGET_SCRATCH="$TempRoot/nuget-scratch"
$env:NUGET_PLUGINS_CACHE_PATH="$TempRoot/plugin-cache"
$env:DOTNET_NOLOGO='1'
$env:DOTNET_CLI_TELEMETRY_OPTOUT='1'
$env:DOTNET_CLI_WORKLOAD_UPDATE_NOTIFY_DISABLE='true'

if (!$NativeDirectory) {
    cmake -S $PSScriptRoot -B $native -A x64
    if ($LASTEXITCODE) { throw 'CMake configuration failed' }
    cmake --build $native --config $Configuration --target nec_session --parallel 1 -- /nr:false
    if ($LASTEXITCODE) { throw 'C++ build failed' }
    $NativeDirectory=Join-Path $native $Configuration
}
$desktopArgs=@("$PSScriptRoot/NEC.Desktop.csproj",'-c',$Configuration,'--output',$out,
    '--disable-build-servers','-p:NuGetAudit=false',"-p:BaseIntermediateOutputPath=$TempRoot/desktop/obj/")
if ($SelfContained) {
    if (Test-Path -LiteralPath $out) { throw 'Self-contained publish requires a new output directory.' }
    $Portable=$true
    # Do not self-extract native libraries into the recipient's TEMP directory.
    dotnet publish @desktopArgs -r win-x64 --self-contained true -p:PublishSingleFile=true `
        -p:IncludeNativeLibrariesForSelfExtract=false -p:IncludeAllContentForSelfExtract=false `
        -p:EnableCompressionInSingleFile=true -p:PublishTrimmed=false -p:DebugType=none `
        -p:DebugSymbols=false -p:RestoreSources=https://api.nuget.org/v3/index.json `
        "-p:BaseOutputPath=$TempRoot/desktop/bin/"
} else {
    dotnet build @desktopArgs
}
if ($LASTEXITCODE) { throw 'WPF build failed' }
foreach ($module in 'nec_media','nec_session','pc88','pc98','np2kai') {
    Copy-Item -LiteralPath "$NativeDirectory/$module.dll" -Destination $out -Force
}

$assets="$repo/app/src/main/assets"
# Only ship named, versioned assets. Private firmware stays outside the build.
$waves='2608_bd.wav','2608_hh.wav','2608_rim.wav','2608_sd.wav','2608_tom.wav','2608_top.wav'
$resources=@{
    'firmware/pc88'=$waves+@('disk.rom','kanji1.rom','kanji2.rom','n80.rom','n80_2.rom','n80_3.rom','n88.rom','n88_0.rom','n88_1.rom','n88_2.rom','n88_3.rom','pc88.fnt')
    'firmware/pc98'=$waves+@('font.rom','sound.rom')
    'midi'=@('TimGM6mb.sf2')
}
foreach ($group in $resources.Keys) {
    [void][IO.Directory]::CreateDirectory("$out/$group")
    foreach ($file in $resources[$group]) { Copy-Item -LiteralPath "$assets/$group/$file" -Destination "$out/$group/$file" -Force }
}
[void][IO.Directory]::CreateDirectory("$out/licenses")
Get-ChildItem -LiteralPath "$assets/licenses" -File | Where-Object { $_.Extension -in '.txt','.md' } |
    Copy-Item -Destination "$out/licenses" -Force
Copy-Item -LiteralPath "$repo/LICENSE.md","$repo/COPYING" -Destination "$out/licenses" -Force
Copy-Item -LiteralPath "$PSScriptRoot/README.md" -Destination "$out/licenses/Windows.md" -Force
if ($SelfContained) {
    $packages=[IO.File]::ReadAllText("$TempRoot/desktop/obj/project.assets.json") | ConvertFrom-Json -AsHashtable
    foreach($pack in 'Microsoft.NETCore.App.Runtime.win-x64','Microsoft.WindowsDesktop.App.Runtime.win-x64') {
        $key=@($packages.project.frameworks.Values | ForEach-Object { $_.downloadDependencies } | Where-Object { $_.name -eq $pack })
        if($key.Count -ne 1) { throw "Missing runtime pack: $pack" }
        $version=$key[0].version.Trim('[',']').Split(',')[0].Trim()
        $dir=Join-Path $env:NUGET_PACKAGES "$pack/$version"
        $license=if(Test-Path -LiteralPath "$dir/LICENSE.txt") { "$dir/LICENSE.txt" } else { "$dir/LICENSE" }
        Copy-Item -LiteralPath $license -Destination "$out/licenses/$pack-LICENSE.txt"
        if(Test-Path -LiteralPath "$dir/THIRD-PARTY-NOTICES.txt") {
            Copy-Item -LiteralPath "$dir/THIRD-PARTY-NOTICES.txt" -Destination "$out/licenses/$pack-NOTICES.txt"
        }
    }
}
foreach ($resource in 'boot/freedos-v2.hdi','boot/freedos-v2.fdi','blank/fat12-1200-v2.fdi','tools/freedos-v2.fdi') {
    $name=if ($resource.StartsWith('tools/')) { 'freedos-tools-v2.fdi' } else { Split-Path -Leaf $resource }
    $archive=[IO.File]::OpenRead("$assets/dos/$resource.gz")
    try {
        $gzip=[IO.Compression.GZipStream]::new($archive,[IO.Compression.CompressionMode]::Decompress)
        $stream=[IO.File]::Create("$out/$name.part")
        try {
            $gzip.CopyTo($stream)
            if (!$stream.Length -or ($name -eq 'freedos-v2.hdi' -and $stream.Length -ne 32034816)) { throw "Invalid template $name" }
        } finally { $stream.Dispose(); $gzip.Dispose() }
    } finally { $archive.Dispose() }
    [IO.File]::Move("$out/$name.part","$out/$name",$true)
}
if ($Check) { & "$PSScriptRoot/tests/probe.ps1" -OutputDir $out }
Copy-Item -LiteralPath "$PSScriptRoot/使用说明.md" -Destination $out -Force
if ($Portable -or (Test-Path -LiteralPath "$repo/../Windows/portable.mode" -PathType Leaf)) {
    [IO.File]::Open("$out/portable.mode",[IO.FileMode]::OpenOrCreate,[IO.FileAccess]::Write).Dispose()
}
Write-Host (Join-Path $out 'NEC.Desktop.exe')
