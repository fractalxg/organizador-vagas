$ErrorActionPreference='Stop'
$destino = Join-Path ([Environment]::GetFolderPath('Startup')) 'Trilha.lnk'
$atalho = (New-Object -ComObject WScript.Shell).CreateShortcut($destino)
$atalho.TargetPath = Join-Path $PSScriptRoot 'Iniciar-Trilha.cmd'
$atalho.Arguments = 'auto'
$atalho.WorkingDirectory = $PSScriptRoot
$atalho.WindowStyle = 7
$atalho.Description = 'Trilha local em segundo plano'
$atalho.Save()
