# Assina a versao oficial com a chave que ja existe. A senha e digitada aqui, no apksigner, e nao fica gravada.
# Sem parametros, assina o APK release-unsigned que estiver nesta pasta. Outro arquivo: -Apk caminho
param([string]$Chave = "$HOME/Downloads/elonext-release.jks", [string]$Apk, [string]$Sdk)
$ErrorActionPreference = "Stop"
$oficial = "83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5"
$aqui = $PSScriptRoot
if (-not (Test-Path $Chave)) { throw "Nao achei a chave em $Chave. Informe com -Chave o caminho do arquivo .jks." }
$Chave = (Resolve-Path $Chave).Path

function Soma([string]$arquivo) { (Get-FileHash $arquivo -Algorithm SHA256).Hash.ToLower() }
# O apksigner do Android SDK, se houver; senao, o que veio nesta pasta, com o Java deste computador.
function Assinador {
    $pastas = @($Sdk, "$HOME/android-build/sdk", $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA/Android/Sdk") | Where-Object { $_ -and (Test-Path "$_/build-tools") }
    foreach ($p in $pastas) {
        $f = Get-ChildItem "$p/build-tools" -Directory | Sort-Object { [version]($_.Name -replace "[^0-9.].*", "") } |
            ForEach-Object { Get-ChildItem $_.FullName -File | Where-Object { "apksigner", "apksigner.bat" -contains $_.Name } } | Select-Object -Last 1
        if ($f) { return , @($f.FullName) }
    }
    $jar = Join-Path $aqui "apksigner.jar"
    $java = @("$env:JAVA_HOME/bin/java.exe", "$env:JAVA_HOME/bin/java", "$env:ProgramFiles/Android/Android Studio/jbr/bin/java.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
    if (-not $java) { $c = Get-Command java -ErrorAction SilentlyContinue; if ($c) { $java = $c.Source } }
    if (-not $java -or -not (Test-Path $jar)) { throw "Falta o Java ou o Android SDK Build-Tools neste computador." }
    return , @($java, "-Xmx1024M", "-jar", $jar)
}
$assinador = Assinador
function Apksigner { $a = @($assinador | Select-Object -Skip 1) + $args; & $assinador[0] @a }

if (-not $Apk) {
    $achei = @(Get-ChildItem $aqui -File | Where-Object { $_.Name -match "release-unsigned.*\.apk$" } | Sort-Object LastWriteTime)
    if (-not $achei) { throw "Deixe o APK release-unsigned nesta pasta, ou informe com -Apk." }
    $Apk = $achei[-1].FullName
}
$entrada = (Resolve-Path $Apk).Path
if ((Split-Path $entrada -Leaf) -notmatch "release-unsigned") { throw "O arquivo de entrada precisa ser o release-unsigned." }
$soma = "$entrada.sha256"
if ((Test-Path $soma) -and ((Get-Content $soma -Raw).Trim().Split(" ")[0] -ne (Soma $entrada))) { throw "O APK chegou diferente do que foi testado. Copie de novo. Nada foi assinado." }
$saida = $entrada -replace "release-unsigned", "oficial"

"Agora digite a senha da chave. Ela nao aparece na tela."
Apksigner sign --v4-signing-enabled false --ks $Chave --out $saida $entrada
if ($LASTEXITCODE -ne 0) { throw "A assinatura falhou. Confira a senha e rode de novo." }
$certs = Apksigner verify --verbose --print-certs $saida
if ($LASTEXITCODE -ne 0 -or -not ($certs -match $oficial)) { Remove-Item $saida; throw "Esta nao e a chave oficial. O arquivo foi descartado: ele nao atualizaria o aplicativo instalado." }
$certs | Where-Object { $_ -match "^Verified using v[23] " }
"Pronto: $saida"
"Certificado oficial conferido. SHA-256: $(Soma $saida)"
