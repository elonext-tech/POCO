# Assina e publica o que passou nos testes. Quem chama e a tarefa agendada criada por configurar.ps1.
$ErrorActionPreference = "Stop"
$aqui = $PSScriptRoot
$c = Get-Content "$aqui/config.json" -Raw | ConvertFrom-Json
# A senha e a credencial so abrem com o login desta pessoa neste computador (DPAPI) e seguem pela entrada do programa, nunca como argumento.
function Abre([string]$f) { (New-Object System.Management.Automation.PSCredential "x", ((Get-Content "$aqui/$f" -Raw).Trim() | ConvertTo-SecureString)).GetNetworkCredential().Password }
$OutputEncoding = New-Object System.Text.UTF8Encoding $false
@((Abre "credencial.dat"), $c.chave, $c.alias, (Abre "senha.dat")) | & $c.java -Xmx768m -cp "$aqui/apksigner.jar$([IO.Path]::PathSeparator)$aqui/assinador.jar" Assinador rodar $c.servidor "$aqui/versoes"
exit $LASTEXITCODE
