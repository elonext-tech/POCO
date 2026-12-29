# Monta e assina a versao oficial com a chave que ja existe. A senha e pedida pelo apksigner e nao fica gravada.
# Uso:            .\assinar-elonext.ps1 -Chave C:\caminho\sua-chave.jks -Apk ELONEXT-0.18.0-release-unsigned-arm64.apk
# Com tudo dentro: acrescente -Completo. Baixa os modelos uma vez (uns 900 MB), confere cada um e poe dentro do APK.
param([Parameter(Mandatory)][string]$Chave, [Parameter(Mandatory)][string]$Apk, [switch]$Completo, [string]$Sdk)
$ErrorActionPreference = "Stop"
$oficial = "83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5"
if (-not $Sdk) { $Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" } }
function Ferramenta([string]$nome) {
    $nomes = $nome, "$nome.exe", "$nome.bat"
    $f = Get-ChildItem "$Sdk/build-tools" -Directory | Sort-Object { [version]($_.Name -replace "[^0-9.].*", "") } |
        ForEach-Object { Get-ChildItem $_.FullName -File | Where-Object { $nomes -contains $_.Name } } | Select-Object -Last 1
    if (-not $f) { throw "Nao achei o $nome. Instale o Android SDK Build-Tools." }
    $f.FullName
}
$entrada = (Resolve-Path $Apk).Path
$nome = Split-Path $entrada -Leaf
if ($nome -notmatch "release-unsigned") { throw "O arquivo de entrada precisa ser o release-unsigned." }
$pasta = Split-Path $entrada
$saida = Join-Path $pasta ($nome -replace "release-unsigned", $(if ($Completo) { "oficial-completo" } else { "oficial" }))
$assinar = $entrada
if ($Completo) {
    # O proprio APK diz de onde vem cada modelo e a soma que ele precisa ter.
    Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($entrada)
    try {
        $leitor = New-Object IO.StreamReader($zip.GetEntry("assets/models.json").Open(), [Text.Encoding]::UTF8)
        $catalogo = ($leitor.ReadToEnd() | ConvertFrom-Json).models
        $leitor.Dispose()
    } finally { $zip.Dispose() }
    $fabrica = "silero-vad-v5", "supertonic-3-int8", "parakeet-tdt-0.6b-v3-int8", "ocr-ppocr-latin", "face-owner-yunet-sface-int8",
               "sounds-ced-tiny-int8", "vision-objects-yolox-tiny", "vision-hands-mediapipe", "vision-body-mediapipe"
    $base = Join-Path $pasta "modelos-do-apk"
    $lista = @()
    foreach ($id in $fabrica) {
        $m = $catalogo | Where-Object { $_.id -eq $id }
        if (-not $m) { throw "O catalogo deste APK nao tem $id." }
        $partes = if ($m.files) { $m.files | ForEach-Object { @{ nome = "$id.d/$($_.path)"; url = $_.url; sha = $_.sha256 } } } else { , @{ nome = "$id.bin"; url = $m.url; sha = $m.sha256 } }
        foreach ($p in $partes) {
            $relativo = "assets/modelos/$($p.nome)"
            $destino = Join-Path $base $relativo
            if (-not (Test-Path $destino) -or (Get-FileHash $destino -Algorithm SHA256).Hash -ne $p.sha) {
                New-Item -ItemType Directory -Force (Split-Path $destino) | Out-Null
                "Baixando $($p.nome)"
                & $(if (Get-Command curl.exe -ErrorAction SilentlyContinue) { "curl.exe" } else { "curl" }) -L --fail --silent --show-error --retry 3 -o $destino $p.url
                if ($LASTEXITCODE -ne 0) { throw "O download falhou: $($p.nome). Rode de novo: o que ja veio fica guardado." }
                if ((Get-FileHash $destino -Algorithm SHA256).Hash -ne $p.sha) { Remove-Item $destino; throw "Arquivo diferente do catalogo: $($p.nome). Foi descartado." }
            }
            $lista += $relativo
        }
    }
    "Montando o APK completo"
    $montado = Join-Path $pasta "montado.tmp.apk"
    $assinar = Join-Path $pasta "alinhado.tmp.apk"
    Remove-Item $montado, $assinar -ErrorAction SilentlyContinue
    Copy-Item $entrada $montado
    Push-Location $base
    try { & (Ferramenta "aapt") add $montado $lista | Out-Null; if ($LASTEXITCODE -ne 0) { throw "Nao consegui por os modelos no APK." } } finally { Pop-Location }
    & (Ferramenta "zipalign") -p 4 $montado $assinar
    if ($LASTEXITCODE -ne 0) { throw "O alinhamento falhou." }
    Remove-Item $montado
}
$assina = Ferramenta "apksigner"
& $assina sign --v4-signing-enabled false --ks $Chave --out $saida $assinar
$falhou = $LASTEXITCODE -ne 0
if ($Completo) { Remove-Item $assinar }
if ($falhou) { throw "A assinatura falhou." }
$certs = & $assina verify --print-certs $saida
if (-not ($certs -match $oficial)) { Remove-Item $saida; throw "Esta nao e a chave oficial. O arquivo foi descartado: ele nao atualizaria o aplicativo instalado." }
"Pronto: $saida, com o certificado oficial. SHA-256: $((Get-FileHash $saida -Algorithm SHA256).Hash.ToLower())"
