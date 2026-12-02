#Requires -Version 5.1
[CmdletBinding()]
param(
    [string]$Certificate = 'F:\EDU\2026\LEHOANGROBOTICS\nginx\ssl\server.crt',
    [string]$OutputDirectory
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

# Both the LAN and public WSS listeners present this SHA-256 fingerprint.
$expected = 'F3CDC697783BF96BD0A838D1D53F98B70E3EDBF5D9C425EE1E870D0F9E093C45'
$source = [IO.File]::ReadAllText($Certificate)
$pem = [regex]::Match($source, '\A\s*-----BEGIN CERTIFICATE-----\s+([A-Za-z0-9+/=\s]+?)\s+-----END CERTIFICATE-----\s*\z')
if (!$pem.Success) {
    throw 'The server file must contain exactly one public PEM certificate.'
}

$der = [Convert]::FromBase64String($pem.Groups[1].Value)
$sha = [Security.Cryptography.SHA256]::Create()
try {
    $fingerprint = [BitConverter]::ToString($sha.ComputeHash($der)).Replace('-', '')
} finally {
    $sha.Dispose()
}
if ($fingerprint -ne $expected) {
    throw "The nginx certificate differs from the current WSS certificate. Server certificate SHA-256: $fingerprint"
}

if ([string]::IsNullOrWhiteSpace($OutputDirectory)) {
    $OutputDirectory = [IO.Path]::GetDirectoryName($PSCommandPath)
}
$destination = Join-Path (Get-Item -LiteralPath $OutputDirectory).FullName 'B24M_MQTT_CA.pem'
$content = "-----BEGIN CERTIFICATE-----`r`n" +
    [Convert]::ToBase64String($der, [Base64FormattingOptions]::InsertLineBreaks) +
    "`r`n-----END CERTIFICATE-----`r`n"
if (Test-Path -LiteralPath $destination) {
    if ([IO.File]::ReadAllText($destination) -cne $content) {
        throw "A different certificate already exists: $destination"
    }
} else {
    [IO.File]::WriteAllText($destination, $content, [Text.Encoding]::ASCII)
}
Write-Output "Exported public MQTT certificate: $destination"
Write-Output "SHA-256: $fingerprint"
