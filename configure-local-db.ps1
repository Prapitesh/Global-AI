Set-Location $PSScriptRoot
$ErrorActionPreference='Stop'
$dir=Join-Path $PSScriptRoot 'config'
New-Item -ItemType Directory -Force $dir | Out-Null
$secure=Read-Host 'PostgreSQL password for postgres (hidden)' -AsSecureString
$plain=[System.Net.NetworkCredential]::new('', $secure).Password
if([string]::IsNullOrEmpty($plain)){throw 'Password is required'}
$escaped=-join ($plain.ToCharArray() | ForEach-Object { '\u'+('{0:X4}' -f [int]$_) })
$path=Join-Path $dir 'db-local.properties'
if(!(Test-Path $path)){ New-Item -ItemType File -Path $path | Out-Null }
$acl=Get-Acl $path
$acl.SetAccessRuleProtection($true,$false)
$account=[System.Security.Principal.WindowsIdentity]::GetCurrent().Name
$rule=New-Object System.Security.AccessControl.FileSystemAccessRule($account,'FullControl','Allow')
$acl.SetAccessRule($rule)
Set-Acl -Path $path -AclObject $acl
[IO.File]::WriteAllText($path,('spring.datasource.password='+$escaped+[Environment]::NewLine),[Text.Encoding]::ASCII)
$plain=$null; $escaped=$null
Write-Host 'Local password configuration saved. No password was displayed.' -ForegroundColor Green
