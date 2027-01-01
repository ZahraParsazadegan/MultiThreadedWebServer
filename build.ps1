$ErrorActionPreference = "Stop"

Set-Location $PSScriptRoot

if (Test-Path .\out) {
    Remove-Item .\out -Recurse -Force
}

New-Item -ItemType Directory -Path .\out -Force | Out-Null

& javac -Xlint:all --release 21 -d out src\*.java

if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

& jar --create --file wserver.jar --main-class WServer -C out .

if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

Write-Host "Build completed successfully."
