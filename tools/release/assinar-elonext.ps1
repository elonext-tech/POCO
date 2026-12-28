# Assina a versao oficial com a chave que ja existe. A senha e pedida pelo apksigner e nao fica gravada.
# Uso: .\assinar-elonext.ps1 -Chave C:\caminho\sua-chave.jks
param([Parameter(Mandatory)][string]$Chave, [string]$Apk = "ELONEXT-0.17.0-release-unsigned-arm64.apk")
$ErrorActionPreference = "Stop"
$oficial = "83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5"
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$assina = Get-ChildItem "$sdk\build-tools\*\apksigner.bat" | Sort-Object FullName | Select-Object -Last 1
if (-not $assina) { throw "Nao achei o apksigner. Instale o Android SDK Build-Tools." }
$saida = "ELONEXT-0.17.0-oficial-arm64.apk"
& $assina.FullName sign --ks $Chave --out $saida $Apk
if ($LASTEXITCODE -ne 0) { throw "A assinatura falhou." }
$certs = & $assina.FullName verify --print-certs $saida
if (-not ($certs -match $oficial)) { Remove-Item $saida; throw "Esta nao e a chave oficial. O arquivo foi descartado: ele nao atualizaria o aplicativo instalado." }
"Pronto: $saida, com o certificado oficial."
