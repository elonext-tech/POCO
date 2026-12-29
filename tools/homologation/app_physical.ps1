<#
Homologacao do ELONEXT em aparelho real, pelo notebook com Windows.
Uso:  powershell -ExecutionPolicy Bypass -File app_physical.ps1 -Apk ELONEXT-Teste.apk
Por Wi-Fi:       acrescente  -Endereco IP:PORTA  (o que aparece em Depuracao sem fio)
Repetir alguns:  acrescente  -Itens 4,5,7
Instala a versao de TESTE ao lado da principal, digita comandos no proprio ELONEXT e confere o que abriu, mede CPU, RAM,
calor, bateria e tempo de resposta, e pergunta o resultado do que so uma pessoa pode julgar (voz, som, tela). Nao apaga
dados, nao desinstala nada, nao liga, nao envia mensagens e nao anota numero de serie. O relatorio e o registro ficam na
pasta "relatorio" ao lado do APK. Para digitar sozinho, o HyperOS exige "Depuracao USB (configuracoes de seguranca)".
Texto sem acentos de proposito: o PowerShell 5 le arquivos sem BOM na codificacao antiga.
#>
param([Parameter(Mandatory = $true)][string]$Apk, [string]$Adb = "", [string]$Endereco = "", [string]$Itens = "", [switch]$SomenteMedir)
$ErrorActionPreference = "Stop"
$Pkg = "tech.elonext.ai.homologacao"
$Main = "$Pkg/tech.elonext.ai.app.MainActivity"

if (-not $Adb) {
    $found = Get-Command adb -ErrorAction SilentlyContinue
    if ($found) { $Adb = $found.Source }
    elseif ($env:LOCALAPPDATA -and (Test-Path "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe")) { $Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" }
    else { Write-Host "adb nao encontrado. Baixe o 'SDK Platform-Tools' em developer.android.com e use -Adb caminho\adb.exe"; exit 2 }
}
$script:alvo = @()
function Phone {   # no PowerShell 5 um aviso do adb viraria erro fatal com "Stop"
    $ErrorActionPreference = "Continue"
    $a = @($script:alvo) + @($args)
    $out = (& $Adb @a 2>&1 | ForEach-Object { "$_" }) -join "`n"
    return $out.Trim()
}
function Connect-Phone($where) {   # por Wi-Fi a porta muda quando a depuracao sem fio e religada
    $script:alvo = @()
    if ($where) { Phone connect $where | Out-Null; $script:alvo = @("-s", $where) }
    return ((Phone get-state) -match "^device$")
}
function Confirm-Phone {
    if ((Phone get-state) -match "^device$") { return $true }
    while ($true) {
        Write-Host "  O celular desconectou. Religue o Wi-Fi e a Depuracao sem fio (ou ligue o cabo USB)."
        $w = (Read-Host "  Novo IP:PORTA, 'usb' para cabo, ou Enter para seguir sem medir").Trim()
        if (-not $w) { return $false }
        if ($w -eq "usb") { $w = "" }
        if (Connect-Phone $w) { return $true }
    }
}
function Prop($n) { return (Phone shell getprop $n) }

if (-not (Test-Path $Apk)) { Write-Host "APK nao encontrado: $Apk"; exit 2 }
$Apk = (Resolve-Path $Apk).Path
if ($Endereco) { if (-not (Connect-Phone $Endereco)) { Write-Host "Nao consegui conectar em $Endereco. Confira o IP e a porta em Depuracao sem fio e aceite o pedido no celular."; exit 3 } }
else {
    $lines = @((Phone devices) -split "`r?`n" | Where-Object { $_ -match "\t" })
    if (@($lines | Where-Object { $_ -match "unauthorized" }).Count) { Write-Host "Desbloqueie o celular e aceite 'Permitir depuracao USB'. Depois rode de novo."; exit 3 }
    $ready = @($lines | Where-Object { $_ -match "\tdevice$" })
    if ($ready.Count -ne 1) { Write-Host "Preciso de um celular so. Encontrei $($ready.Count). Por Wi-Fi, use -Endereco IP:PORTA."; exit 3 }
}

$r = [ordered]@{
    quando = (Get-Date).ToString("yyyy-MM-dd HH:mm"); apk_sha256 = (Get-FileHash $Apk -Algorithm SHA256).Hash.ToLower()
    marca = Prop "ro.product.brand"; modelo = Prop "ro.product.model"; android = Prop "ro.build.version.release"; api = Prop "ro.build.version.sdk"
    abi = Prop "ro.product.cpu.abi"; chip = Prop "ro.soc.model"; hyperos = Prop "ro.mi.os.version.name"; emulador = (Prop "ro.kernel.qemu") -eq "1"
    memoria = ((Phone shell cat /proc/meminfo) -split "`n" | Select-Object -First 3 | ForEach-Object { $_.Trim() })
    espaco = ((Phone shell df -h /data) -split "`n" | Select-Object -Last 1).Trim()
}
$dir = Join-Path (Split-Path $Apk) "relatorio"
New-Item -ItemType Directory -Force $dir | Out-Null
$stamp = "elonext-" + (Get-Date).ToString("yyyyMMdd-HHmmss")
$file = Join-Path $dir "$stamp.json"
function Save-Report { $r | ConvertTo-Json -Depth 5 | Set-Content -Encoding UTF8 $file }   # gravado a cada item: uma queda nao perde nada
Write-Host "Celular: $($r.marca) $($r.modelo), Android $($r.android) (API $($r.api)), $($r.abi)"
if ($r.abi -ne "arm64-v8a") { Write-Host "Este APK so funciona em celulares arm64-v8a."; exit 4 }

Write-Host "Instalando a versao de teste (a principal continua como esta)..."
$inst = Phone install -r $Apk
$code = if ($inst -match "(INSTALL_[A-Z_]+)") { $Matches[1] } else { "" }
$r.instalacao = if ($inst -match "Success") { "passou" } else { "falhou: " + $(if ($code) { $code } else { ($inst -split "`r?`n" | Select-Object -Last 1) }) }
Write-Host "Instalacao: $($r.instalacao)"
if ($r.instalacao -ne "passou") {
    $r.aviso_na_tela = ""
    if ($code -match "USER_RESTRICTED|VERIFICATION|ABORTED") {
        Write-Host "`
O celular recusou a instalacao. O que apareceu na tela dele?"
        Write-Host "  1 = pedido 'Instalar via USB' que expirou ou foi negado"
        Write-Host "  2 = aviso do Google Play Protect sobre dados sensiveis"
        Write-Host "  3 = Play Protect pedindo para verificar um aplicativo desconhecido"
        Write-Host "  4 = nada"
        $w = (Read-Host "Numero").Trim()
        $r.aviso_na_tela = switch ($w) { "1" { "instalar via USB" } "2" { "Play Protect: dados sensiveis" } "3" { "Play Protect: aplicativo nao verificado" } "4" { "nada" } default { "nao informado" } }
        if ($w -eq "1") { Write-Host "Ligue 'Instalar via USB' nas Opcoes do desenvolvedor, rode de novo e aceite na tela em ate 10 segundos." }
        elseif ($w -eq "3") { Write-Host "Toque em 'Verificar app' e espere o resultado do Google. Se ele aprovar, rode de novo." }
        elseif ($w -eq "2") { Write-Host "NAO desative o Play Protect e nao force a instalacao. Envie o relatorio: o bloqueio ainda precisa ser corrigido." }
        else { Write-Host "Envie o relatorio na conversa." }
    }
    else { Write-Host "Nao desinstale nada e nao desative protecoes. Envie o relatorio na conversa." }
}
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
        $m = Phone shell dumpsys -t 40 meminfo -s $Pkg
        $pss = if ($m -match "TOTAL(?: PSS)?:?\s+(\d+)") { [int]([int]$Matches[1] / 1024) } else { $null }
        $b = Phone shell dumpsys battery
        $t = Phone shell dumpsys thermalservice
        # Consumo por 5 s: aplicativo e motor de linguagem, que e um processo separado. 100% = um nucleo cheio.
        $c = Phone shell ('n() { ps -A -o PID,ARGS | grep NOME | grep -v grep; }; c() { n | while read p x; do cat /proc/$p/stat; done; }; c; sleep 5; echo MEIO; c; echo FIM; ps -A -o RSS,ARGS | grep NOME | grep -v grep' -replace "NOME", $Pkg)
        $ticks = @{}; $delta = 0; $motor = 0; $fase = 0
        foreach ($l in ($c -split "`r?`n")) {
            if ($l -match "^MEIO") { $fase = 1 } elseif ($l -match "^FIM") { $fase = 2 }
            elseif ($fase -lt 2 -and $l -match "^(\d+) \(.*\) (\S.*)$") {
                $id = $Matches[1]; $v = $Matches[2] -split " "; $t2 = [long]$v[11] + [long]$v[12]
                if ($fase -eq 0) { $ticks[$id] = $t2 } elseif ($ticks.ContainsKey($id)) { $delta += $t2 - $ticks[$id] }
            }
            elseif ($fase -eq 2 -and $l -match "^\s*(\d+)\s.*libelxengine") { $motor += [int]([int]$Matches[1] / 1024) }
        }
        $cpu = if ($ticks.Count) { [math]::Round($delta / 5.0, 1) } else { $null }
        $o = [ordered]@{ momento = $name; memoria_mb = $pss; motor_mb = $motor; cpu_soma_nucleos = $cpu; bateria = if ($b -match "level: (\d+)") { [int]$Matches[1] }; bateria_graus = if ($b -match "temperature: (\d+)") { [int]$Matches[1] / 10 }; termico = if ($t -match "Thermal Status: (\d+)") { [int]$Matches[1] } }
        Write-Host "  $name`: $pss MB (motor de linguagem $motor MB), CPU $cpu%, bateria $($o.bateria)%, $($o.bateria_graus) graus, estado termico $($o.termico)"
        return $o
    }
    $r.medidas = @(Read-State "depois de abrir")

    # Tela do ELONEXT lida so quando ele esta na frente; nenhuma outra tela e lida.
    function Front { $a = Phone shell "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'"; if ($a -match "u0 ([\w.]+)/") { return $Matches[1] } else { return "" } }
    function Nodes {
        if ((Front) -ne $Pkg) { return @() }
        Phone shell "uiautomator dump /sdcard/elonext-teste.xml" | Out-Null
        $x = Phone shell "cat /sdcard/elonext-teste.xml; rm -f /sdcard/elonext-teste.xml"
        return @([regex]::Matches($x, "<node [^>]*>") | ForEach-Object { $_.Value })
    }
    function Center($node) { if ($node -match 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"') { return "$([int](([int]$Matches[1] + [int]$Matches[3]) / 2)) $([int](([int]$Matches[2] + [int]$Matches[4]) / 2))" } }
    function Ask-Typed($text) {   # devolve $false quando nao conseguiu digitar
        Phone shell am start -n $Main --es screen conversa | Out-Null
        Start-Sleep -Seconds 2
        $field = Nodes | Where-Object { $_ -match 'class="android.widget.EditText"' } | Select-Object -First 1
        if (-not $field) { return $false }
        $e = Phone shell "input tap $(Center $field); sleep 1; input text '$($text -replace ' ', '%s')'"
        if ($e -match "INJECT_EVENTS|SecurityException") { return $false }
        Start-Sleep -Seconds 1
        $send = Nodes | Where-Object { $_ -match 'text="Enviar"' } | Select-Object -First 1
        if (-not $send) { return $false }
        Phone shell "input tap $(Center $send)" | Out-Null
        return $true
    }
    $r.automatico = @()
    $abrir = @(@("abre o zap", "com.whatsapp"), @("abre o telegram", "org.telegram.messenger"), @("abre o insta", "com.instagram.android"), @("abre o youtube", "com.google.android.youtube"),
        @("abre o spotify", "com.spotify.music"), @("abre o FF", "com.dts.freefireth|com.dts.freefiremax"), @("abre o navegador", ""), @("abre a agenda", ""), @("abre a camera", ""), @("abre a calculadora", ""), @("abre o discador", ""), @("abre as mensagens", ""))
    $installed = (Phone shell pm list packages) -split "`r?`n" | ForEach-Object { $_.Trim() -replace "^package:", "" }
    if (-not $SomenteMedir) {
        Phone shell am start -n $Main | Out-Null
        Read-Host "`nDeixe o celular desbloqueado. Se aparecer a configuracao inicial do ELONEXT, conclua agora. Depois aperte Enter" | Out-Null
    }
    Write-Host "`nComandos digitados pelo proprio roteiro (nao toque no celular):"
    foreach ($t in $abrir) {
        $o = [ordered]@{ comando = $t[0]; resultado = "pulado"; motivo = ""; abriu = ""; ate_abrir_ms = $null }
        $quais = @($t[1] -split "\|" | Where-Object { $_ })
        if ($quais.Count -and -not @($quais | Where-Object { $installed -contains $_ }).Count) { $o.motivo = "aplicativo nao instalado" }
        elseif (-not (Ask-Typed $t[0])) { $o.motivo = "o celular nao deixou o roteiro digitar" }
        else {
            $clock = [Diagnostics.Stopwatch]::StartNew(); $now = $Pkg
            while ($clock.ElapsedMilliseconds -lt 12000 -and ($now -eq $Pkg -or -not $now)) { Start-Sleep -Milliseconds 200; $now = Front }
            $o.abriu = $now; $o.ate_abrir_ms = [int]$clock.ElapsedMilliseconds
            $o.resultado = if ($now -eq "android") { "o Android pediu para escolher" } elseif ($now -and $now -ne $Pkg -and (-not $quais.Count -or $quais -contains $now)) { "passou" } else { "falhou" }
        }
        $r.automatico += $o
        Write-Host "  $($o.resultado): $($t[0]) -> $($o.abriu) $($o.motivo)"
        if ($o.motivo -match "digitar") { Write-Host "  Ligue 'Depuracao USB (configuracoes de seguranca)' nas Opcoes do desenvolvedor e rode de novo para esta parte."; break }
    }
    Phone shell am start -n $Main | Out-Null
    $r.medidas += Read-State "depois dos comandos"
    Save-Report

    $steps = @(
        "Configuracao inicial: concluir os passos; o modelo do celular aparece certo", "Ajustes > Permissoes: abrir, liberar o microfone e ver o estado mudar", "Modulos > Modelos: baixar o conjunto recomendado, pausar e continuar",
        "Voz: falar 'que horas sao' e ouvir a resposta", "Voz: 'IT, abre o zap' e 'IT, abre o FF' com a tela no ELONEXT", "Escuta ligada: chamar pelo nome com outro aplicativo aberto", "Interromper a resposta falando 'para'",
        "'aumenta o volume', 'pausa a musica', 'coloca musica'", "'quanto de bateria' e 'qual e o meu celular'", "'o que eu tenho na agenda hoje' (o Android pede a permissao na primeira vez)",
        "'marca um compromisso amanha as nove' e 'confirmo': a agenda abre preenchida; NAO precisa salvar", "'me lembra de beber agua em 2 minutos': o aviso chega", "'anota ai: comprar pao', 'minhas anotacoes', 'resumo do dia'",
        "'quem me mandou mensagem': tem que dizer que esta versao nao le notificacoes, sem pedir acesso nenhum", "'responde a Ana dizendo teste': tem que sugerir a mensagem pronta no WhatsApp; nada e enviado", "'manda no whatsapp dizendo teste': abre com o texto; NAO envie",
        "'procura receita de bolo no YouTube': abre o YouTube ja com a busca", "'clica em enviar': tem que dizer que esta versao nao toca na tela de outros aplicativos", "Configuracoes do Android > Acessibilidade e > Acesso a notificacoes: o ELONEXT TESTE NAO pode aparecer nas listas",
        "'o que eu te falei ontem' e 'continua de onde paramos'", "Modo aviao: fazer 3 perguntas de conversa; anotar em Ajustes > Avancado > Diagnostico o tempo ate a primeira palavra", "Tela bloqueada: pedir para abrir um aplicativo; tem que pedir o desbloqueio", "Free Fire aberto por 5 minutos com a escuta ligada: sem travar nem esquentar demais",
        "Reiniciar o celular: lembretes e memorias continuam",
        "Distancia e ruido: 'Elonext, que horas sao' 5 vezes a 1 m, 5 a 3 m e 5 com a TV ligada; anote quantas acertou em cada", "Logo depois de abrir o app: dizer dois pedidos seguidos, sem esperar o primeiro; os dois sao atendidos",
        "Escuta ligada e tela apagada por 30 minutos: chamar pelo nome e ouvir a resposta", "Escuta ligada: fechar pelos recentes e esperar 5 minutos; a escuta volta ou o aviso diz por que parou",
        "Escolher o ELONEXT como assistente do celular; o gesto ou o botao de ligar abre o ELONEXT ja ouvindo", "Dez minutos de conversa ou TV por perto, sem chamar; anote quantas vezes ele respondeu sozinho")
    $r.itens = @()
    if (-not $SomenteMedir) {
        Write-Host "`nFaca cada item no celular e responda: p = passou, f = falhou, Enter = pulei"
        $medir = @{ 4 = "voz"; 6 = "escuta ligada"; 21 = "depois das perguntas sem internet"; 23 = "depois do jogo"; 27 = "depois de 30 min com a tela apagada" }
        # 21 (modo aviao) e 24 (reiniciar) derrubam a conexao: ficam por ultimo.
        $ordem = @(1..20) + @(22, 23) + @(25..30) + @(21, 24)
        if ($Itens) { $so = @($Itens -split "[,; ]+" | Where-Object { $_ } | ForEach-Object { [int]$_ }); $ordem = @($ordem | Where-Object { $so -contains $_ }) }
        foreach ($n in $ordem) {
            $s = $steps[$n - 1]
            $a = Read-Host "$n/$($steps.Count) $s [p/f/Enter]"
            $res = if ($a -match "^[pP]") { "passou" } elseif ($a -match "^[fF]") { "falhou" } else { "pulado" }
            $note = if ($res -eq "falhou") { Read-Host "   O que apareceu? (sem dados pessoais)" } elseif ($res -eq "passou" -and $s -match "anote") { Read-Host "   Quantas?" } else { "" }
            $r.itens += [ordered]@{ item = $n; passo = $s; resultado = $res; nota = $note }
            Save-Report
            if (($n -eq 21 -or $n -eq 24 -or $medir.ContainsKey($n)) -and $res -ne "pulado") {
                if ((Confirm-Phone) -and $medir.ContainsKey($n)) { $r.medidas += Read-State $medir[$n] }
                Save-Report
            }
        }
        $r.medidas += Read-State "depois dos testes"
    }
    # Por que o Android encerrou o aplicativo (11+): motivo, hora e memoria, sem conteudo.
    $r.encerramentos = @((Phone shell dumpsys activity exit-info $Pkg) -split "`r?`n" | Where-Object { $_ -match "reason=|timestamp=|importance=" } | Select-Object -First 24 | ForEach-Object { $_.Trim() })
    # So quedas deste aplicativo, sem o resto do registro do celular.
    $crash = (Phone logcat -b crash -d) -split "`r?`n"
    $r.quedas = @($crash | Where-Object { $_ -match [regex]::Escape($Pkg) }).Count
    $r.trecho_quedas = if ($r.quedas) { @($crash | Where-Object { $_ -match "AndroidRuntime|tech\.elonext|com\.elonext|libc|DEBUG" } | Select-Object -Last 60) } else { @() }
    Write-Host "Registros de queda do ELONEXT: $($r.quedas)"
}
if ($r.instalacao -eq "passou") {   # registro so do processo do ELONEXT de teste
    $procs = (Phone shell pidof $Pkg) -split "\s+" | Where-Object { $_ -match "^\d+$" } | Select-Object -First 1
    if ($procs) { (Phone logcat -d "--pid=$procs" -t 2000) | Set-Content -Encoding UTF8 (Join-Path $dir "$stamp.log") }
}
Save-Report
Write-Host "`nRelatorio: $file`nEnvie este arquivo e o .log na conversa. Leia antes: apague o que for pessoal."
