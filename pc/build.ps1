$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$srcDir = Join-Path $root "src"
$distDir = Join-Path $root "dist"
$extDir = Join-Path $root "extensions\douyin-web"

New-Item -ItemType Directory -Force -Path $distDir | Out-Null

$fw = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319"
$csc = Join-Path $fw "csc.exe"
if (-not (Test-Path $csc)) {
    throw "csc.exe not found at $csc"
}

$exeOut = Join-Path $distDir "AntiRecallOnePC.exe"

$sources = @(
    (Join-Path $srcDir "Models.cs"),
    (Join-Path $srcDir "UiTheme.cs"),
    (Join-Path $srcDir "StorageManager.cs"),
    (Join-Path $srcDir "FileWatcherService.cs"),
    (Join-Path $srcDir "UiAutomationMonitor.cs"),
    (Join-Path $srcDir "PatchEngine.cs"),
    (Join-Path $srcDir "PatcherPanel.cs"),
    (Join-Path $srcDir "VaultPanel.cs"),
    (Join-Path $srcDir "SettingsPanel.cs"),
    (Join-Path $srcDir "ToastForm.cs"),
    (Join-Path $srcDir "MainForm.cs"),
    (Join-Path $srcDir "Program.cs")
)

$patchJson = Join-Path $root "data\patch.json"
if (-not (Test-Path $patchJson)) {
    throw "patch.json not found at $patchJson"
}

$cscArgs = @(
    "/nologo",
    "/target:winexe",
    "/platform:anycpu",
    "/optimize+",
    "/utf8output",
    "/out:$exeOut",
    "/resource:$patchJson,AntiRecallOnePC.patch.json",
    "/reference:$fw\System.dll",
    "/reference:$fw\System.Core.dll",
    "/reference:$fw\System.Drawing.dll",
    "/reference:$fw\System.Windows.Forms.dll",
    "/reference:$fw\System.Web.Extensions.dll",
    "/reference:$fw\WPF\UIAutomationClient.dll",
    "/reference:$fw\WPF\UIAutomationTypes.dll",
    "/reference:$fw\WPF\WindowsBase.dll"
) + $sources

Write-Host "[1/2] Compiling AntiRecallOnePC.exe ..."
& $csc $cscArgs
if ($LASTEXITCODE -ne 0) {
    throw "csc.exe compilation failed with exit code $LASTEXITCODE"
}

$zipOut = Join-Path $distDir "douyin-web-extension.zip"
if (Test-Path $zipOut) { Remove-Item -Force $zipOut }

Write-Host "[2/2] Packaging douyin-web-extension.zip ..."
Compress-Archive -Path (Join-Path $extDir "*") -DestinationPath $zipOut -Force

$exeInfo = Get-Item $exeOut
$zipInfo = Get-Item $zipOut
Write-Host ("Done! EXE: {0} ({1} bytes)" -f $exeInfo.FullName, $exeInfo.Length)
Write-Host ("Done! EXT: {0} ({1} bytes)" -f $zipInfo.FullName, $zipInfo.Length)
