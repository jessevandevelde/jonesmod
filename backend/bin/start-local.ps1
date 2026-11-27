$ErrorActionPreference = 'Stop'

$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$runtime = Join-Path $root 'run/backend'
$database = Join-Path $runtime 'mysql'
$admin = Join-Path $runtime 'mysql-admin.ini'
$mysql = 'C:/xampp/mysql/bin'

if (!(Test-Path (Join-Path $database 'mysql')) -or !(Test-Path $admin) -or
    !(Test-Path (Join-Path $root 'backend/.env'))) {
    throw 'The local database and backend/.env must be configured before starting.'
}

$databaseProcess = $null

function Invoke-DatabaseAdmin([string]$command) {
    $arguments = @("--defaults-file=`"$admin`"", '--connect-timeout=1', $command)
    $process = Start-Process -FilePath "$mysql/mysqladmin.exe" -ArgumentList $arguments `
        -WindowStyle Hidden -Wait -PassThru
    return $process.ExitCode
}

function Start-LocalDatabase {
    $databaseArgs = @('--no-defaults', "--datadir=`"$database`"", '--bind-address=127.0.0.1', '--port=3308',
        '--console')
    $process = Start-Process -FilePath "$mysql/mysqld.exe" -ArgumentList $databaseArgs `
        -WorkingDirectory $runtime -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput (Join-Path $runtime 'database.stdout.log') `
        -RedirectStandardError (Join-Path $runtime 'database.stderr.log')

    for ($attempt = 0; $attempt -lt 10; $attempt++) {
        if ((Invoke-DatabaseAdmin status) -eq 0) {
            return $process
        }
        if ($process.HasExited) {
            break
        }
        Start-Sleep -Milliseconds 300
    }

    throw "MariaDB could not start. See $(Join-Path $runtime 'database.stderr.log')."
}

$phpProcess = $null
try {
    if ((Invoke-DatabaseAdmin status) -ne 0) {
        $databaseProcess = Start-LocalDatabase
    }

    $phpArgs = @('-d', 'extension=sodium', '-S', '127.0.0.1:8080', '-t', 'backend/public',
        'backend/public/index.php')
    $phpProcess = Start-Process -FilePath 'C:/xampp/php/php.exe' -ArgumentList $phpArgs `
        -WorkingDirectory $root -NoNewWindow -PassThru

    while (!$phpProcess.WaitForExit(3000)) {
        if ((!$databaseProcess -or $databaseProcess.HasExited) -and (Invoke-DatabaseAdmin status) -ne 0) {
            Write-Host 'MariaDB disconnected. Restarting the local database.'
            $databaseProcess = Start-LocalDatabase
        }
    }
    if ($phpProcess.ExitCode -ne 0) {
        throw 'The PHP development server stopped with an error.'
    }
} finally {
    if ($phpProcess -and !$phpProcess.HasExited) {
        Stop-Process -InputObject $phpProcess -ErrorAction SilentlyContinue
    }
    if ($databaseProcess -and !$databaseProcess.HasExited) {
        Invoke-DatabaseAdmin shutdown | Out-Null
    }
}
