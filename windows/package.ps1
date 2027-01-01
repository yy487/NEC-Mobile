#requires -Version 7.4
param(
    [Parameter(Mandatory)] [string]$TempRoot,
    [Parameter(Mandatory)] [string]$Destination,
    [string]$NativeDirectory,
    [ValidatePattern('^windows-v[0-9]+(\.[0-9]+){1,2}$')][string]$PublishedTag
)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$repo=Split-Path -Parent $PSScriptRoot
$env:TEMP=$env:TMP=$env:TMPDIR=[IO.Directory]::CreateDirectory("$TempRoot/tools").FullName
$bundle=Join-Path $TempRoot 'NEC Mobile'
if(Test-Path -LiteralPath $bundle) { throw 'Choose an unused staging directory.' }
if(Test-Path -LiteralPath $Destination) { throw 'The destination ZIP already exists. Choose a new path.' }
& "$PSScriptRoot/build.ps1" -SelfContained -Portable -TempRoot $TempRoot -OutputDirectory $bundle -NativeDirectory $NativeDirectory

# Published builds point to the exact public source tag. Offline builds
# retain the bundled source archive for redistribution.
if ($PublishedTag) {
    $sourceNote="对应版本的应用、内核与 FreeDOS 源码见 https://github.com/yy487/NEC-Mobile/tree/$PublishedTag"
} else {
    $sourceNote='配套源码见 sources。'
    # Ship the corresponding code separately inside the ZIP. Use repository paths
    # rather than walking the workspace, release, local settings or any game library.
    $tracked=git -C $repo -c core.quotePath=false ls-files -- native third_party/m88 third_party/np2kai-source third_party/fatfs third_party/tinysoundfont third_party/zstd third_party/freedos98 app/src/main/assets/dos app/src/main/assets/licenses app/src/main/assets/midi LICENSE.md COPYING scripts/prepare_np2kai.py scripts/prepare_m88.py
    $desktop=git -C $repo -c core.quotePath=false ls-files --cached --others --exclude-standard -- windows
    $sourceDir=[IO.Directory]::CreateDirectory("$bundle/sources").FullName
    $sourceFile=Join-Path $sourceDir 'NEC-Mobile-Windows-source.zip'
    $source=[IO.Compression.ZipFile]::Open($sourceFile,[IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($name in ($tracked+$desktop)) {
            if ($name -match '(^|/)(UserData|bin|obj|build|release|temp|\.cache|\.git|\.vs|\.vscode|\.idea|local\.properties|settings\.json)(/|$)|\.code-workspace$') { continue }
            if ($name -like 'windows/*' -and $name -notmatch '^windows/(?:native/(?:compat/)?|tests/)?[^/]+\.(?:cs|csproj|xaml|ico|manifest|h|cpp|cmake|inc|def|ps1|md|txt)$') { continue }
            if ($name -like 'app/src/main/assets/dos/*' -and $name -notmatch '^app/src/main/assets/dos/((boot|tools)/freedos-v2\.(hdi|fdi)|blank/fat12-1200-v2\.fdi)\.gz$') { continue }
            if ($name -like 'app/src/main/assets/midi/*' -and $name -notlike '*/TimGM6mb.sf2') { continue }
            if ($name -match '\.(rom|fnt|bin|exe|dll|obj|pdb|apk|keystore|jks|pfx|sav|necsave|d88|88d|d98|98d|hdi|fdi|nhd|nfd|hdd|thd|hdm|xdf|com|sys|bsv)$') { continue }
            if ($name.EndsWith('.zip') -and $name -notmatch '^third_party/freedos98/(freecom-source-20220117|fdkernel-source-20220120)\.zip$') { continue }
            $path=Join-Path $repo $name
            if ((Get-Item -LiteralPath $path -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Unexpected link $name" }
            [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($source,$path,"NEC-Mobile/$name")
        }
    } finally { $source.Dispose() }
}

$expected='NEC.Desktop.exe','portable.mode','pc88.dll','pc98.dll','nec_media.dll','nec_session.dll','np2kai.dll',
    'PresentationNative_cor3.dll','wpfgfx_cor3.dll','freedos-v2.hdi','freedos-v2.fdi','freedos-tools-v2.fdi','fat12-1200-v2.fdi',
    'firmware/pc88/kanji1.rom','firmware/pc98/font.rom','midi/TimGM6mb.sf2','licenses/COPYING','使用说明.md'
foreach ($part in $expected) {
    if (!(Test-Path -LiteralPath (Join-Path $bundle $part) -PathType Leaf)) { throw "Missing $part" }
}
# The win-x64 single-file host links CoreCLR directly. Check the runtime
# contract that the SDK embeds instead of requiring a separate coreclr.dll.
$config=[IO.File]::ReadAllText("$TempRoot/desktop/bin/Release/net10.0-windows/win-x64/NEC.Desktop.runtimeconfig.json") | ConvertFrom-Json
$included=$config.runtimeOptions.includedFrameworks.name
if ('Microsoft.WindowsDesktop.App' -notin $included -or 'Microsoft.NETCore.App' -notin $included) {
    throw 'The .NET desktop runtime is not included'
}
$version=[Diagnostics.FileVersionInfo]::GetVersionInfo("$bundle/NEC.Desktop.exe").ProductVersion
if ($PublishedTag -and $PublishedTag -ne "windows-v$version") { throw 'Source tag and product version differ.' }
$intro=@"
NEC Mobile  ·  Windows $version x64 便携版

请先完整解压到有写入权限的文件夹，再双击 NEC.Desktop.exe。
已内置 .NET 10 桌面运行时，不需要安装 .NET。

把自己的游戏 ZIP、镜像或文件夹拖进游戏库即可添加。
存档和游戏副本保存在 UserData，移动程序时请保留整个文件夹和 portable.mode。
转发请发送原始 ZIP，避免带上自己的游戏和进度。

详细操作见「使用说明.md」。许可见 licenses。
$sourceNote
"@
[IO.File]::WriteAllText("$bundle/00-运行说明.txt",$intro,[Text.UTF8Encoding]::new($true))
$files=Get-ChildItem -LiteralPath $bundle -Force -Recurse
if ($files | Where-Object { $_.Name -match '^(UserData|Games|states|portable\.mode\.bak|game\.json|settings\.json|\.cache)$|\.(pdb|sav|necsave|part|d88|88d|jks|keystore)$' -or ($_.Attributes -band [IO.FileAttributes]::ReparsePoint) }) {
    throw 'Unexpected private or intermediate data in release staging'
}
[void][IO.Directory]::CreateDirectory((Split-Path -Parent $Destination))
$partFile=Join-Path $TempRoot 'portable.zip.part'
[IO.Compression.ZipFile]::CreateFromDirectory($bundle,$partFile,[IO.Compression.CompressionLevel]::Optimal,$true,[Text.Encoding]::UTF8)
[IO.File]::Move($partFile,$Destination)
Write-Host "Portable ZIP  $Destination"
