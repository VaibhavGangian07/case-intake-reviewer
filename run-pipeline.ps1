<#
.SYNOPSIS
    Runs the extraction pipeline with GEMINI_API_KEY loaded from the root .env file.

.DESCRIPTION
    Reads GEMINI_API_KEY from .env next to this script (copy .env.example to .env and put your key in it),
    sets it in this process's environment only, and starts the pipeline JAR, which inherits it. The key is
    never printed and never passed on the command line. Every argument is passed to the pipeline unchanged;
    the script exits with the pipeline's exit code (0 success, 1 a document failed, 2 usage or setup error).
    The previous value of GEMINI_API_KEY in this PowerShell session is restored afterwards.

    Quote an argument that contains a comma, so PowerShell does not split it:
        .\run-pipeline.ps1 --mode=record-missing '--only=D01,D02'

.EXAMPLE
    .\run-pipeline.ps1 --mode=record-missing
.EXAMPLE
    .\run-pipeline.ps1 --help
#>

$ErrorActionPreference = 'Stop'
$KeyName = 'GEMINI_API_KEY'
$Placeholder = 'your_gemini_api_key_here'
$Root = $PSScriptRoot
$EnvFile = Join-Path $Root '.env'
$Jar = Join-Path $Root 'backend\target\case-intake.jar'

function Write-Failure([string] $Message) {
    [Console]::Error.WriteLine("run-pipeline: $Message")
}

if (-not (Test-Path -LiteralPath $EnvFile -PathType Leaf)) {
    Write-Failure ".env not found at $EnvFile. Copy .env.example to .env and set $KeyName."
    exit 2
}

# Read only GEMINI_API_KEY. Accepts 'KEY=value', 'export KEY=value', surrounding quotes, and # comment lines.
$Value = $null
foreach ($Line in Get-Content -LiteralPath $EnvFile -Encoding UTF8) {
    $Text = $Line.TrimStart([char]0xFEFF).Trim()
    if ($Text -eq '' -or $Text.StartsWith('#')) { continue }
    if ($Text.StartsWith('export ')) { $Text = $Text.Substring(7).TrimStart() }
    $Equals = $Text.IndexOf('=')
    if ($Equals -lt 1) { continue }
    if ($Text.Substring(0, $Equals).Trim() -ne $KeyName) { continue }
    $Value = $Text.Substring($Equals + 1).Trim()
    if ($Value.Length -ge 2 -and (($Value.StartsWith('"') -and $Value.EndsWith('"')) -or
                                  ($Value.StartsWith("'") -and $Value.EndsWith("'")))) {
        $Value = $Value.Substring(1, $Value.Length - 2)
    }
}

if ([string]::IsNullOrWhiteSpace($Value) -or $Value -eq $Placeholder) {
    Write-Failure "$KeyName is missing or empty in .env (or still the example placeholder)."
    exit 2
}

if (-not (Test-Path -LiteralPath $Jar -PathType Leaf)) {
    Write-Failure "pipeline JAR not found at $Jar. Build it first: .\mvnw.cmd -pl backend package -DskipTests"
    exit 2
}

$Previous = [Environment]::GetEnvironmentVariable($KeyName, 'Process')
try {
    [Environment]::SetEnvironmentVariable($KeyName, $Value, 'Process')
    $Value = $null
    Write-Host "run-pipeline: $KeyName loaded from .env (value not shown)"
    Push-Location -LiteralPath $Root
    try {
        & java -jar $Jar pipeline @args
        $Code = $LASTEXITCODE
    } finally {
        Pop-Location
    }
} finally {
    [Environment]::SetEnvironmentVariable($KeyName, $Previous, 'Process')
}
exit $Code
