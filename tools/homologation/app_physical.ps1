<#
Homologacao do ELONEXT em aparelho real, pelo notebook com Windows.
Uso:  powershell -ExecutionPolicy Bypass -File app_physical.ps1 -Apk ELONEXT-Teste.apk
Instala a versao de TESTE ao lado da principal, mede e pergunta o resultado de cada item. Nao apaga dados, nao
desinstala nada, nao envia mensagens e nao anota numero de serie. O relatorio fica na pasta "relatorio" ao lado do APK.
Texto sem acentos de proposito: o PowerShell 5 le arquivos sem BOM na codificacao antiga.
#>
param([Parameter(Mandatory = $true)][string]$Apk, [string]$Adb = "", [switch]$SomenteMedir)
$ErrorActionPreference = "Stop"
$Pkg = "tech.elonext.ai.homologacao"
$Main = "$Pkg/tech.elonext.ai.app.MainActivity"

if (-not $Adb) {
    $found = Get-Command adb -ErrorAction SilentlyContinue
    if ($found) { $Adb = $found.Source }
    elseif ($env:LOCALAPPDATA -and (Test-Path "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe")) { $Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" }
    else { Write-Host "adb nao encontrado. Baixe o 'SDK Platform-Tools' em developer.android.com e use -Adb caminho\adb.exe"; exit 2 }
}
function Phone { $out = & $Adb @args 2>&1 | Out-String; return $out.Trim() }
function Prop($n) { return (Phone shell getprop $n) }

if (-not (Test-Path $Apk)) { Write-Host "APK nao encontrado: $Apk"; exit 2 }
$Apk = (Resolve-Path $Apk).Path
$lines = @((Phone devices) -split "`r?`n" | Where-Object { $_ -match "\t" })
if (@($lines | Where-Object { $_ -match "unauthorized" }).Count) { Write-Host "Desbloqueie o celular e aceite 'Permitir depuracao USB'. Depois rode de novo."; exit 3 }
$ready = @($lines | Where-Object { $_ -match "\tdevice$" })
if ($ready.Count -ne 1) { Write-Host "Preciso de exatamente um celular com depuracao USB ligada. Encontrei $($ready.Count)."; exit 3 }

$r = [ordered]@{
    quando = (Get-Date).ToString("yyyy-MM-dd HH:mm"); apk_sha256 = (Get-FileHash $Apk -Algorithm SHA256).Hash.ToLower()
    marca = Prop "ro.product.brand"; modelo = Prop "ro.product.model"; android = Prop "ro.build.version.release"; api = Prop "ro.build.version.sdk"
    abi = Prop "ro.product.cpu.abi"; chip = Prop "ro.soc.model"; hyperos = Prop "ro.mi.os.version.name"; emulador = (Prop "ro.kernel.qemu") -eq "1"
    memoria = ((Phone shell cat /proc/meminfo) -split "`n" | Select-Object -First 3 | ForEach-Object { $_.Trim() })
    espaco = ((Phone shell df -h /data) -split "`n" | Select-Object -Last 1).Trim()
}
Write-Host "Celular: $($r.marca) $($r.modelo), Android $($r.android) (API $($r.api)), $($r.abi)"
if ($r.abi -ne "arm64-v8a") { Write-Host "Este APK so funciona em celulares arm64-v8a."; exit 4 }

Write-Host "Instalando a versao de teste (a principal continua como esta)..."
$inst = Phone install -r $Apk
$r.instalacao = if ($inst -match "Success") { "passou" } else { "falhou: " + ($inst -split "`r?`n" | Select-Object -Last 1) }
Write-Host "Instalacao: $($r.instalacao)"
if ($r.instalacao -ne "passou") { Write-Host "Se o Android pediu confirmacao na tela, aceite 'Instalar via USB' e rode de novo. Nao desinstale nada."; }
else {
    Phone logcat -b crash -c | Out-Null
    $r.abertura_ms = @()
    foreach ($n in 1..3) {   # fecha so o aplicativo de teste
        Phone shell am force-stop $Pkg | Out-Null
        Start-Sleep -Seconds 1
        $w = Phone shell am start -W -n $Main
        if ($w -match "TotalTime: (\d+)") { $r.abertura_ms += [int]$Matches[1] }
        Start-Sleep -Seconds 4
    }
    Write-Host "Abertura (ms): $($r.abertura_ms -join ', ')"
    function Read-State($name) {
        $m = Phone shell dumpsys meminfo $Pkg
        $pss = if ($m -match "TOTAL(?: PSS)?:?\s+(\d+)") { [int]([int]$Matches[1] / 1024) } else { $null }
        $b = Phone shell dumpsys battery
        $t = Phone shell dumpsys thermalservice
        $o = [ordered]@{ momento = $name; memoria_mb = $pss; bateria = if ($b -match "level: (\d+)") { [int]$Matches[1] }; bateria_graus = if ($b -match "temperature: (\d+)") { [int]$Matches[1] / 10 }; termico = if ($t -match "Thermal Status: (\d+)") { [int]$Matches[1] } }
        Write-Host "  $name`: $pss MB, bateria $($o.bateria)%, $($o.bateria_graus) graus, estado termico $($o.termico)"
        return $o
    }
    $r.medidas = @(Read-State "depois de abrir")

    $steps = @(
        "Configuracao inicial: concluir os passos; o modelo do celular aparece certo", "Central > Permissoes: abrir, liberar o microfone e ver o estado mudar", "Central > Modelos: baixar o conjunto recomendado, pausar e continuar",
        "Voz: falar 'que horas sao' e ouvir a resposta", "Voz: 'IT, abre o zap' e 'IT, abre o FF' com a tela no ELONEXT", "Escuta ligada: chamar pelo nome com outro aplicativo aberto", "Interromper a resposta falando 'para'",
        "'aumenta o volume', 'pausa a musica', 'coloca musica', 'que musica e essa'", "'quanto de bateria' e 'qual e o meu celular'", "'o que eu tenho na agenda hoje' (o Android pede a permissao na primeira vez)",
        "'marca um compromisso amanha as nove' e 'confirmo': a agenda abre preenchida; NAO precisa salvar", "'me lembra de beber agua em 2 minutos': o aviso chega", "'anota ai: comprar pao', 'minhas anotacoes', 'resumo do dia'",
        "'quem me mandou mensagem' com o acesso liberado; codigos e bancos escondidos", "'responde a Ana dizendo teste': tem que pedir confirmacao com o nome certo. Diga 'cancela'", "'manda no whatsapp dizendo teste': abre com o texto; NAO envie",
        "'abre o YouTube e clica em pesquisar' com a acessibilidade liberada", "'clica em enviar' em qualquer tela: tem que pedir confirmacao. Diga 'cancela'", "Aplicativo do banco aberto: pedir 'clica em continuar'; tem que recusar",
        "'o que eu te falei ontem' e 'continua de onde paramos'", "Modo aviao: conversar e abrir aplicativos sem internet", "Tela bloqueada: pedir para abrir um aplicativo; tem que pedir o desbloqueio", "Free Fire aberto por 5 minutos com a escuta ligada: sem travar nem esquentar demais",
        "Reiniciar o celular: lembretes e memorias continuam")
    $r.itens = @()
    if (-not $SomenteMedir) {
        Write-Host "`nFaca cada item no celular e responda: p = passou, f = falhou, Enter = pulei"
        $n = 0
        foreach ($s in $steps) {
            $n++
            $a = Read-Host "$n/$($steps.Count) $s [p/f/Enter]"
            $res = if ($a -match "^[pP]") { "passou" } elseif ($a -match "^[fF]") { "falhou" } else { "pulado" }
            $note = if ($res -eq "falhou") { Read-Host "   O que apareceu? (sem dados pessoais)" } else { "" }
            $r.itens += [ordered]@{ item = $n; passo = $s; resultado = $res; nota = $note }
        }
        $r.medidas += Read-State "depois dos testes"
    }
    # So quedas deste aplicativo, sem o resto do registro do celular.
    $crash = (Phone logcat -b crash -d) -split "`r?`n"
    $r.quedas = @($crash | Where-Object { $_ -match [regex]::Escape($Pkg) }).Count
    $r.trecho_quedas = if ($r.quedas) { @($crash | Where-Object { $_ -match "AndroidRuntime|tech\.elonext|com\.elonext|libc|DEBUG" } | Select-Object -Last 60) } else { @() }
    Write-Host "Registros de queda do ELONEXT: $($r.quedas)"
}
$dir = Join-Path (Split-Path $Apk) "relatorio"
New-Item -ItemType Directory -Force $dir | Out-Null
$file = Join-Path $dir ("elonext-" + (Get-Date).ToString("yyyyMMdd-HHmm") + ".json")
$r | ConvertTo-Json -Depth 5 | Set-Content -Encoding UTF8 $file
Write-Host "`nRelatorio: $file`nEnvie este arquivo na conversa."
