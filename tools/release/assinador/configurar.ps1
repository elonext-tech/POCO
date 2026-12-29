# Uma vez so: guarda a senha da chave protegida pelo Windows e liga a assinatura automatica das proximas versoes.
# -Retirar desfaz tudo. A chave .jks continua onde esta e nunca e copiada nem enviada.
param([string]$Chave = "$HOME/Downloads/elonext-release.jks", [string]$Alias = "elonext", [string]$Base, [string]$Servidor = "https://elonext-nexus.junhodorval649.workers.dev", [string]$Pasta, [switch]$Retirar, [switch]$Teste)
$ErrorActionPreference = "Stop"
$windows = $env:OS -eq "Windows_NT"
if (-not $windows -and -not $Teste) { throw "A senha so fica protegida no Windows. Rode no notebook." }
if (-not $Pasta) { $Pasta = "$env:LOCALAPPDATA/ELONEXT/assinador" }
$tarefa = if ($Teste) { "ELONEXT assinador (teste)" } else { "ELONEXT assinador" }
if ($Retirar) {
    if ($windows) { Unregister-ScheduledTask -TaskName $tarefa -Confirm:$false -ErrorAction SilentlyContinue }
    if (Test-Path "$Pasta/config.json") { Remove-Item $Pasta -Recurse -Force }
    "Assinatura automatica desligada. Retire tambem o computador no painel, em Versoes."; return
}
if (-not (Test-Path $Chave)) { throw "Nao achei a chave em $Chave. Informe com -Chave o caminho do arquivo .jks." }
$Chave = (Resolve-Path $Chave).Path
$java = @("$env:JAVA_HOME/bin/java.exe", "$env:JAVA_HOME/bin/java", "$env:ProgramFiles/Android/Android Studio/jbr/bin/java.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $java) { $c = Get-Command java -ErrorAction SilentlyContinue; if ($c) { $java = $c.Source } }
if (-not $java) { throw "Falta o Java 11 ou mais novo neste computador." }
New-Item -ItemType Directory -Force "$Pasta/versoes" | Out-Null
foreach ($f in "assinador.jar", "apksigner.jar", "rodar.ps1") { Copy-Item "$PSScriptRoot/$f" $Pasta -Force }
if (Test-Path "$PSScriptRoot/teste.keystore") { Copy-Item "$PSScriptRoot/teste.keystore" $Pasta -Force }
$OutputEncoding = New-Object System.Text.UTF8Encoding $false
$cp = "$Pasta/apksigner.jar$([IO.Path]::PathSeparator)$Pasta/assinador.jar"
function Assinador { $input | & $java -Xmx768m -cp $cp Assinador @args; if ($LASTEXITCODE -ne 0) { throw "Parou no passo '$($args[0])'. Nada foi publicado." } }

"1 de 4. Digite a senha da chave. Ela nao aparece na tela e fica protegida pelo seu login do Windows."
$senha = if ($Teste) { ConvertTo-SecureString $env:ELX_TESTE_SENHA -AsPlainText -Force } else { Read-Host "Senha" -AsSecureString }
$aberta = (New-Object System.Management.Automation.PSCredential "x", $senha).GetNetworkCredential().Password
@($Chave, $Alias, $aberta) | Assinador conferir
$aberta = $null
$senha | ConvertFrom-SecureString | Set-Content "$Pasta/senha.dat" -Encoding ascii

"2 de 4. Guardando os modelos do ultimo APK completo, para enviar so o que mudar."
if (-not $Base) {
    $achei = Get-ChildItem $PSScriptRoot, "$HOME/Downloads", "$HOME/Desktop" -Recurse -File -Filter "ELONEXT*.apk" -ErrorAction SilentlyContinue | Where-Object { $_.Length -gt 200MB } | Sort-Object LastWriteTime | Select-Object -Last 1
    if ($achei) { $Base = $achei.FullName }
}
if (-not $Base) {
    $adb = @("$HOME/android-build/sdk/platform-tools/adb.exe", "$env:LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
    $local = if ($adb) { & $adb shell pm path tech.elonext.ai | Select-Object -First 1 }
    if (-not $local) { throw "Nao achei o APK completo. Informe com -Base, ou conecte o celular com o ELONEXT instalado." }
    & $adb pull ($local -replace "^package:", "").Trim() "$Pasta/base.apk"; $Base = "$Pasta/base.apk"
}
Assinador preparar $Base "$Pasta/versoes"
if ($Base -eq "$Pasta/base.apk") { Remove-Item $Base }

"3 de 4. Autorize este computador: abra $Servidor/admin, entre com o Google, va em Versoes e digite o codigo:"
$credencial = Assinador parear $Servidor "Notebook"
$credencial | Assinador esperar $Servidor
ConvertTo-SecureString $credencial -AsPlainText -Force | ConvertFrom-SecureString | Set-Content "$Pasta/credencial.dat" -Encoding ascii
$credencial = $null
@{ java = $java; chave = $Chave; alias = $Alias; servidor = $Servidor } | ConvertTo-Json | Set-Content "$Pasta/config.json" -Encoding utf8

"4 de 4. Ligando a verificacao a cada 30 minutos, enquanto o Windows estiver com a sua sessao aberta."
if ($windows) {
    # conhost --headless: sem janela piscando na tela.
    $acao = New-ScheduledTaskAction -Execute "conhost.exe" -Argument "--headless powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$Pasta/rodar.ps1`""
    $quando = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 30)
    $regras = New-ScheduledTaskSettingsSet -StartWhenAvailable -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Hours 2)
    Register-ScheduledTask -TaskName $tarefa -Action $acao -Trigger $quando -Settings $regras -Description "Assina e publica as versoes do ELONEXT aprovadas nos testes." -Force | Out-Null
}
"Pronto. Conferindo agora se ha versao esperando assinatura."
& "$Pasta/rodar.ps1"
"Daqui em diante as versoes chegam pelo proprio ELONEXT. Registro: $Pasta/versoes/registro.txt"
