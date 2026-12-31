param([Parameter(Mandatory)] [string]$OutputDir)
$ErrorActionPreference='Stop'
$dll=Join-Path $OutputDir 'nec_media.dll'
Add-Type -TypeDefinition @"
using System.Runtime.InteropServices;
public static class Probe {
    [DllImport(@"$dll", ExactSpelling=true, CharSet=CharSet.Unicode, CallingConvention=CallingConvention.Cdecl)]
    public static extern int nec_probe_v1(string path, out long size, out int packed, out int count);
}
"@
$dir=[IO.Directory]::CreateTempSubdirectory('磁盘 测试-').FullName
function Test-Probe([string]$Name,[byte[]]$Bytes,[int]$Status,[long]$Size,[int]$Packed,[int]$Count) {
    $path=Join-Path $dir $Name
    [IO.File]::WriteAllBytes($path,$Bytes)
    try {
        [long]$length=0
        [int]$z=0
        [int]$disks=0
        $rc=[Probe]::nec_probe_v1($path,[ref]$length,[ref]$z,[ref]$disks)
        if ($rc -ne $Status -or (!$rc -and ($length -ne $Size -or $z -ne $Packed -or $disks -ne $Count))) {
            throw "$Name failed ($rc, $length, $z, $disks)"
        }
        if (![Linq.Enumerable]::SequenceEqual[byte]($Bytes,[IO.File]::ReadAllBytes($path))) { throw 'Input changed' }
    } finally { [IO.File]::Delete($path) }
}
try {
    $raw=[byte[]]::new(1024)
    $raw[29]=2
    $raw[541]=2
    Test-Probe '双盘.d88' $raw 0 1024 0 2
    Test-Probe '坏盘.d88' ([byte[]]::new(1024)) 2 0 0 0
    $mem=[IO.MemoryStream]::new()
    $writer=[IO.BinaryWriter]::new($mem)
    $writer.Write([long]0x013838395a43454e)
    $writer.Write([long]1024)
    $writer.Write([long]24)
    $writer.Write([uint32]0)
    $writer.Write([long]1024)
    $writer.Write([int]0)
    $writer.Write([int]4096)
    $writer.Write($raw)
    $writer.Write([byte[]]::new(3072))
    $writer.Write([int]0x444e454e)
    $writer.Write([long]1024) # incomplete trailing record
    $a=$mem.ToArray()
    Test-Probe '压缩 A.d88' $a 0 1024 1 2
    $a[44+29]=4
    Test-Probe '压缩 B.d88' $a 0 1024 1 1
    $mem.SetLength(24)
    $mem.Position=24
    $writer.Write([uint32]::MaxValue)
    Test-Probe '模板.hdi' $mem.ToArray() 0 1024 1 1
    # A Zstandard frame with one RLE block producing exactly 64 KiB.
    # The committed page makes the otherwise empty block a valid D88.
    $frame=[byte[]](0x28,0xb5,0x2f,0xfd,0x60,0,0xff,3,0,8,0)
    $mem.Position=16
    $writer.Write([long](24+$frame.Length))
    $writer.Write($frame)
    $writer.Write([int]$frame.Length)
    $writer.Write($a,28,$a.Length-28)
    Test-Probe '分块.d88' $mem.ToArray() 0 1024 1 1
    $writer.Dispose()
    Write-Host 'Read-only media checks passed.'
} finally { [IO.Directory]::Delete($dir,$false) }
