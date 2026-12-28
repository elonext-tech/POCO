<#
Prepara a homologacao no notebook: acha o adb, confere os arquivos, conecta o celular (cabo ou Wi-Fi) e chama app_physical.ps1.
Com -Diagnostico so verifica a conexao e grava relatorio\diagnostico.txt. O adb fica so neste computador: nenhuma porta e aberta.
Texto sem acentos de proposito: o PowerShell 5 le arquivos sem BOM na codificacao antiga.
#>
param([switch]$Diagnostico, [string]$Adb = "")
$ErrorActionPreference = "Stop"
$aqui = Split-Path -Parent $MyInvocation.MyCommand.Path
$relatorio = Join-Path $aqui "relatorio"
New-Item -ItemType Directory -Force $relatorio | Out-Null
$guardado = Join-Path $aqui "endereco.txt"

function Find-Adb {
    $pasta = $aqui
    foreach ($i in 1..4) {   # ao lado do kit ou em ate tres pastas acima
        if (-not $pasta) { break }
        foreach ($nome in "adb.exe", "adb") { $f = Join-Path (Join-Path $pasta "platform-tools") $nome; if (Test-Path $f) { return $f } }
        $pasta = Split-Path -Parent $pasta
    }
    foreach ($base in @($env:USERPROFILE, $env:LOCALAPPDATA)) {
        if (-not $base) { continue }
        foreach ($resto in "ELONEXT\platform-tools\adb.exe", "Android\Sdk\platform-tools\adb.exe") { $f = Join-Path $base $resto; if (Test-Path $f) { return $f } }
    }
    $c = Get-Command adb -ErrorAction SilentlyContinue
    if ($c) { return $c.Source }
    return ""
}
function Run-Adb {   # um aviso do adb nao pode virar erro fatal no PowerShell 5
    $ErrorActionPreference = "Continue"
    return ((& $Adb @args 2>&1 | ForEach-Object { "$_" }) -join "`n").Trim()
}
function Test-Local($e) {   # so aceita endereco da rede de casa, com porta
    if ($e -notmatch "^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})$") { return $false }
    $a = [int]$Matches[1]; $b = [int]$Matches[2]
    return ($a -eq 10 -or ($a -eq 192 -and $b -eq 168) -or ($a -eq 172 -and $b -ge 16 -and $b -le 31))
}
function Connect-Wifi($e) {
    $resposta = Run-Adb connect $e
    $estado = Run-Adb -s $e get-state
    if ($estado -match "^device$") { return $true }
    if ($estado -match "unauthorized") { Write-Host "  O celular pediu autorizacao: desbloqueie e aceite."; Start-Sleep -Seconds 8; return ((Run-Adb -s $e get-state) -match "^device$") }
    Write-Host "  Sem resposta de $e ($(($resposta -split "`n")[-1]))"
    return $false
}
function Find-Usb {   # cabo: o numero de serie nunca e mostrado nem gravado
    $l = @((Run-Adb devices) -split "`r?`n" | Where-Object { $_ -match "^\S+\tdevice$" -and $_ -notmatch "^\S+:\d+\t" -and $_ -notmatch "_adb-tls" -and $_ -notmatch "^emulator-" })
    return ($l.Count -eq 1)
}

function Find-Wifi {   # o adb ve na rede local o celular ja pareado, com a porta nova; o nome dele nao e mostrado
    $l = @([regex]::Matches((Run-Adb mdns services), "_adb-tls-connect\._tcp\.?\s+(\d+\.\d+\.\d+\.\d+:\d+)") | ForEach-Object { $_.Groups[1].Value } | Select-Object -Unique)
    if ($l.Count -eq 1 -and (Test-Local $l[0])) { return $l[0] }
    return ""
}

Write-Host "ELONEXT - homologacao no celular`n"
if (-not $Adb) { $Adb = Find-Adb }
if (-not $Adb) { Write-Host "Nao achei o adb.exe. Ele deve ficar em ELONEXT\platform-tools\adb.exe."; exit 2 }
Write-Host "ADB: $Adb"
$ErrorActionPreference = "Continue"; & $Adb start-server; $ErrorActionPreference = "Stop"

if (-not $Diagnostico) {
    $soma = Join-Path $aqui "SHA256SUMS.txt"
    foreach ($linha in Get-Content $soma) {
        if ($linha -notmatch "^([0-9a-f]{64})\s+\*?(.+)$") { continue }
        $certo = $Matches[1]; $nome = $Matches[2].Trim(); $f = Join-Path $aqui $nome
        if (-not (Test-Path $f)) { Write-Host "Falta o arquivo $nome. Extraia o ZIP inteiro de novo."; exit 2 }
        if ((Get-FileHash $f -Algorithm SHA256).Hash.ToLower() -ne $certo) { Write-Host "O arquivo $nome esta diferente do original. Extraia o ZIP de novo."; exit 2 }
    }
    Write-Host "Arquivos conferidos."
}

$endereco = ""; $cabo = $false
if (Test-Path $guardado) { $endereco = ("" + (Get-Content $guardado -TotalCount 1)).Trim() }
$ligado = $false
if ($endereco -and (Test-Local $endereco)) { Write-Host "Procurando o celular em $endereco..."; $ligado = Connect-Wifi $endereco }
if (-not $ligado -and (Find-Usb)) { $ligado = $true; $cabo = $true; Write-Host "Celular encontrado pelo cabo USB." }
if (-not $ligado) { $novo = Find-Wifi; if ($novo -and $novo -ne $endereco) { Write-Host "O celular mudou para $novo."; if (Connect-Wifi $novo) { $endereco = $novo; $ligado = $true } } }
while (-not $ligado) {
    Write-Host "`nNo celular: Configuracoes > Configuracoes adicionais > Opcoes do desenvolvedor > Depuracao sem fio."
    Write-Host "O endereco muda quando o Wi-Fi ou a depuracao sem fio religam."
    $x = (Read-Host "Digite o novo IP:PORTA, 'usb' (cabo), 'parear' (primeira vez) ou 'sair'").Trim()
    if ($x -eq "sair") { exit 3 }
    if ($x -eq "usb") { if (Find-Usb) { $ligado = $true; $cabo = $true } else { Write-Host "  Nenhum celular pelo cabo. Aceite a depuracao USB na tela do celular." }; continue }
    if ($x -eq "parear") {
        $p = (Read-Host "  Em 'Parear com codigo', digite o IP:PORTA que aparece ali").Trim()
        if (-not (Test-Local $p)) { Write-Host "  Endereco invalido."; continue }
        $codigo = (Read-Host "  Codigo de 6 numeros").Trim()
        if ($codigo -match "^\d{6}$") { if ((Run-Adb pair $p $codigo) -match "Successfully paired") { Write-Host "  Pareado. Agora digite o IP:PORTA da tela principal da depuracao sem fio." } else { Write-Host "  Nao pareou. Gere outro codigo e tente de novo." } }
        continue
    }
    if (-not (Test-Local $x)) { Write-Host "  Use um endereco da sua rede, como 192.168.0.10:40000."; continue }
    if (Connect-Wifi $x) { $endereco = $x; $ligado = $true }
}
if (-not $cabo) { Set-Content -Encoding ASCII $guardado $endereco }

if ($Diagnostico) {
    $alvo = if ($cabo) { @("-d") } else { @("-s", $endereco) }
    function Ask($texto) { return (Run-Adb @alvo shell $texto) }
    $pacote = "tech.elonext.ai.homologacao"
    $versao = if ((Ask "dumpsys package $pacote | grep -m1 versionName") -match "versionName=(\S+)") { $Matches[1] } else { "nao instalado" }
    $linhas = @("Data: $((Get-Date).ToString('yyyy-MM-dd HH:mm'))", "Conexao: $(if ($cabo) { 'cabo USB' } else { 'Wi-Fi' })", "ADB: $(((Run-Adb version) -split "`n")[0])",
        "Celular: $(Ask 'getprop ro.product.brand') $(Ask 'getprop ro.product.model')", "Android: $(Ask 'getprop ro.build.version.release') (API $(Ask 'getprop ro.build.version.sdk'))",
        "HyperOS: $(Ask 'getprop ro.mi.os.version.name')", "Processador: $(Ask 'getprop ro.product.cpu.abi')", "ELONEXT de teste: $versao",
        "PowerShell: $($PSVersionTable.PSVersion)")
    $linhas | ForEach-Object { Write-Host $_ }
    $linhas | Set-Content -Encoding UTF8 (Join-Path $relatorio "diagnostico.txt")
    Write-Host "`nConexao pronta. Agora abra INICIAR_TESTES.bat."
    exit 0
}

# O APK deste kit e o que esta na lista conferida; um APK de kit anterior na mesma pasta e ignorado.
$nomes = @(Get-Content (Join-Path $aqui "SHA256SUMS.txt") | ForEach-Object { if ($_ -match "\s\*?(ELONEXT-Teste-\S+\.apk)\s*$") { $Matches[1] } })
$apk = @($nomes | ForEach-Object { Get-Item (Join-Path $aqui $_) })
if ($apk.Count -ne 1) { Write-Host "A lista de arquivos nao tem um APK de teste. Extraia o ZIP de novo."; exit 2 }
Write-Host "APK: $($apk[0].Name)"
$pedido = @{ Apk = $apk[0].FullName; Adb = $Adb }
if (-not $cabo) { $pedido.Endereco = $endereco }

# Se a rodada anterior do mesmo APK parou no meio, oferece o que faltou.
$hash = (Get-FileHash $apk[0].FullName -Algorithm SHA256).Hash.ToLower(); $feitos = @()
foreach ($f in @(Get-ChildItem $relatorio -Filter "elonext-*.json")) {
    try { $j = Get-Content $f.FullName -Raw -Encoding UTF8 | ConvertFrom-Json } catch { continue }
    if ($j.apk_sha256 -eq $hash) { $feitos += @($j.itens | Where-Object { $_ -and $_.resultado -ne "pulado" } | ForEach-Object { [int]$_.item }) }
}
$faltam = @(1..24 | Where-Object { $feitos -notcontains $_ })
if ($feitos.Count -and $faltam.Count) { Write-Host "`nJa respondidos antes: $(24 - $faltam.Count) de 24. Faltam: $($faltam -join ', ')"; $texto = "Enter = continuar os que faltam; 'todos'; ou numeros para repetir, como 4,5,7" }
else { $texto = "Enter = os 24 testes; ou numeros para repetir, como 4,5,7" }
$quais = (Read-Host "`n$texto").Trim()
if ($quais -match "^[\d,; ]+$") { $pedido.Itens = $quais } elseif (-not $quais -and $feitos.Count -and $faltam.Count) { $pedido.Itens = $faltam -join "," }
& (Join-Path $aqui "app_physical.ps1") @pedido
exit $LASTEXITCODE
