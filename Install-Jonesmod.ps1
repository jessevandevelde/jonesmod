[CmdletBinding(SupportsShouldProcess)]
param([switch]$NoLaunch)

$ErrorActionPreference = 'Stop'

$project = ConvertFrom-StringData (Get-Content -LiteralPath (Join-Path $PSScriptRoot 'gradle.properties') -Raw)
$jarName = "jonesmod-mc$($project.minecraft_version)-$($project.mod_version).jar"
$source = Join-Path $PSScriptRoot "build\libs\$jarName"
if (-not (Test-Path -LiteralPath $source -PathType Leaf)) {
    throw "Build $jarName first. The current project version is required."
}

$instanceId = 'test2'
$instance = Join-Path $env:APPDATA "PrismLauncher\instances\$instanceId"
$mods = Join-Path $instance 'minecraft\mods'
if (-not (Test-Path -LiteralPath $mods -PathType Container)) {
    throw "The Prism test2 mods folder was not found at $mods."
}

$pack = Get-Content -LiteralPath (Join-Path $instance 'mmc-pack.json') -Raw | ConvertFrom-Json
$minecraft = $pack.components | Where-Object uid -eq 'net.minecraft'
$fabric = $pack.components | Where-Object uid -eq 'net.fabricmc.fabric-loader'
if ($minecraft.version -ne $project.minecraft_version -or -not $fabric) {
    throw "Prism test2 must use Minecraft $($project.minecraft_version) with Fabric."
}

if (Get-Process -Name java,javaw -ErrorAction SilentlyContinue | Where-Object MainWindowTitle -like 'Minecraft*') {
    throw 'Close Minecraft before installing Jonesmod.'
}

if (-not $NoLaunch) {
    $prism = (Get-Command prismlauncher.exe -CommandType Application -ErrorAction SilentlyContinue |
        Select-Object -First 1).Source
    if (-not $prism) {
        $prism = @(
            (Join-Path $env:LOCALAPPDATA 'Programs\PrismLauncher\prismlauncher.exe')
            (Join-Path $env:USERPROFILE 'AppData\Local\Programs\PrismLauncher\prismlauncher.exe')
            (Join-Path $env:ProgramFiles 'PrismLauncher\prismlauncher.exe')
        ) | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
    }
    if (-not $prism) {
        throw 'Prism Launcher was not found. Use -NoLaunch to install the mod only.'
    }
}

$installed = @(Get-ChildItem -LiteralPath $mods -File -Filter '*.jar' | Where-Object {
    $_.Name -match '^jonesmod(?:-(?:mc[\d.]+-)?\d+(?:\.\d+)+(?:-dungeon-map)?)?(?: \(\d+\))?\.jar$'
})
$destination = Join-Path $mods $jarName
if ($installed.Count -eq 1 -and $installed[0].Name -eq $jarName -and
    (Get-FileHash -LiteralPath $installed[0].FullName).Hash -eq (Get-FileHash -LiteralPath $source).Hash) {
    Write-Output "$jarName is already installed in Prism test2."
} elseif ($PSCmdlet.ShouldProcess($mods, "Install $jarName and remove old Jonesmod JARs")) {
    $staged = Join-Path $mods ('.jonesmod-' + [guid]::NewGuid() + '.tmp')
    try {
        Copy-Item -LiteralPath $source -Destination $staged
        if (Test-Path -LiteralPath $destination -PathType Leaf) {
            [IO.File]::Replace($staged, $destination, [NullString]::Value)
        } else {
            Move-Item -LiteralPath $staged -Destination $destination
        }
        foreach ($jar in $installed) {
            if ($jar.Name -ne $jarName) {
                Remove-Item -LiteralPath $jar.FullName
            }
        }
    } finally {
        if (Test-Path -LiteralPath $staged) {
            Remove-Item -LiteralPath $staged
        }
    }
    Write-Output "Installed $jarName in Prism test2."
} elseif (-not $WhatIfPreference) {
    return
}

if (-not $NoLaunch -and $PSCmdlet.ShouldProcess("Prism $instanceId", 'Launch Minecraft')) {
    Start-Process -FilePath $prism -ArgumentList '--launch', $instanceId
}
