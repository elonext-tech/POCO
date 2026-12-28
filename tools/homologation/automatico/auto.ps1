<#
Homologacao automatica e silenciosa do ELONEXT de teste. Nao pergunta nada, nao toca som, nao baixa nada, nao envia mensagem,
nao liga, nao cria alarme nem compromisso, nao reinicia, nao mexe no Wi-Fi nem no Play Protect. So le a tela do proprio ELONEXT
e, no teste de audio, o seletor de arquivos para achar o arquivo de teste. Volume de midia: zerado no inicio e devolvido no fim.
Cada teste termina como aprovado, reprovado ou pendente. Texto sem acentos de proposito (PowerShell 5 sem BOM).
#>
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$Pkg = "tech.elonext.ai.homologacao"; $Main = "$Pkg/tech.elonext.ai.app.MainActivity"
$Versao = "@VERSAO@"; $Codigo = "@CODIGO@"; $Sha = "@SHA@"; $NomeApk = "ELONEXT-Teste-@VERSAO@-debug-arm64.apk"; $NomeZip = "ELONEXT-Homologacao-@VERSAO@.zip"
$EnderecoInicial = "@ENDERECO@"
$aqui = if ($env:ELX_PASTA) { $env:ELX_PASTA.TrimEnd("\", "/") } else { (Get-Location).Path }
$dir = Join-Path $aqui "relatorio"; New-Item -ItemType Directory -Force $dir | Out-Null
$inicio = Get-Date; $stamp = "elonext-auto-" + $inicio.ToString("yyyyMMdd-HHmmss")
$file = Join-Path $dir "$stamp.json"; $volFile = Join-Path $dir "volume-original.txt"
$r = [ordered]@{ roteiro = "automatico-1"; quando = $inicio.ToString("yyyy-MM-dd HH:mm"); versao_esperada = $Versao; testes = @(); medidas = @(); desempenho = [ordered]@{} }

$So = "$env:ELX_SO"   # repetir so alguns: expressao com os ids, como "^(M|R|V1)"
function Want($id) { return (-not $So -or $id -match $So) }
$Conhecidos = @{ @CONHECIDOS@ }   # defeitos desta versao que ja estao corrigidos no codigo
function Save-Report { $r | ConvertTo-Json -Depth 6 | Set-Content -Encoding UTF8 $file }   # a cada teste: uma queda nao perde nada
function Add-Result($id, $nome, $res, $nota) {
    if (-not (Want $id)) { return }
    if ($res -eq "reprovado" -and $Conhecidos.ContainsKey("$id")) { $nota = "$nota (ja corrigido no codigo, na versao $($Conhecidos["$id"]))" }
    $r.testes = @($r.testes) + @([ordered]@{ id = "$id"; teste = $nome; resultado = $res; nota = "$nota"; hora = (Get-Date).ToString("HH:mm:ss") })
    $cor = switch ($res) { "aprovado" { "Green" } "reprovado" { "Red" } default { "Yellow" } }
    Write-Host ("  {0,-10} {1,-4} {2}{3}" -f $res.ToUpper(), $id, $nome, $(if ($nota) { " - $nota" } else { "" })) -ForegroundColor $cor
    Save-Report
}

# ---------------------------------------------------------------- adb, sempre com tempo limite
function Run-Exe($exe, [string[]]$argv, [int]$seg) {
    $i = New-Object Diagnostics.ProcessStartInfo
    $i.FileName = $exe; $i.UseShellExecute = $false; $i.CreateNoWindow = $true
    $i.RedirectStandardOutput = $true; $i.RedirectStandardError = $true
    $i.StandardOutputEncoding = [Text.Encoding]::UTF8
    $i.Arguments = (@($argv) | ForEach-Object { '"' + ($_ -replace '"', '\"') + '"' }) -join " "
    $p = [Diagnostics.Process]::Start($i)
    $o = $p.StandardOutput.ReadToEndAsync(); $e = $p.StandardError.ReadToEndAsync()
    if (-not $p.WaitForExit($seg * 1000)) { try { $p.Kill() } catch { }; return "TEMPO-ESGOTADO" }
    if (-not $o.Wait(3000) -or -not $e.Wait(3000)) { return "TEMPO-ESGOTADO" }
    return (($o.Result + "`n" + $e.Result) -replace "`r", "").Trim()
}
$script:alvo = @(); $script:endereco = ""; $script:caiu = $false; $script:quedasDeRede = 0
function Adb([string[]]$argv, [int]$seg = 30) { return (Run-Exe $script:Adb (@($script:alvo) + $argv) $seg) }
function Test-Local($e) {
    if ($e -notmatch "^(\d{1,3})\.(\d{1,3})\.\d{1,3}\.\d{1,3}:\d{1,5}$") { return $false }
    $a = [int]$Matches[1]; $b = [int]$Matches[2]
    return ($a -eq 10 -or ($a -eq 192 -and $b -eq 168) -or ($a -eq 172 -and $b -ge 16 -and $b -le 31))
}
function Find-Wifi {
    $l = @([regex]::Matches((Run-Exe $script:Adb @("mdns", "services") 10), "_adb-tls-connect\._tcp\.?\s+(\d+\.\d+\.\d+\.\d+:\d+)") | ForEach-Object { $_.Groups[1].Value } | Select-Object -Unique)
    if ($l.Count -eq 1 -and (Test-Local $l[0])) { return $l[0] }
    return ""
}
function Connect-Phone {   # usa a conexao que ja existe; so depois tenta os enderecos conhecidos
    $script:alvo = @()
    $prontos = @((Run-Exe $script:Adb @("devices") 15) -split "`n" | Where-Object { $_ -match "^(\S+)\s+device$" } | ForEach-Object { ($_ -split "\s+")[0] })
    if ($prontos.Count -eq 1) { $script:alvo = @("-s", $prontos[0]); return $true }
    foreach ($e in (@($script:endereco) + $script:enderecos + @(Find-Wifi))) {
        if (-not $e -or -not (Test-Local $e)) { continue }
        if ($prontos -notcontains $e) { Run-Exe $script:Adb @("connect", $e) 15 | Out-Null }
        $script:alvo = @("-s", $e)
        if ((Adb @("get-state") 10) -match "^device") { $script:endereco = $e; return $true }
    }
    $script:alvo = @()
    return $false
}
function Shell([string]$cmd, [int]$seg = 30) {
    if ($script:caiu) { return "" }
    $o = Adb @("shell", $cmd) $seg
    if ($o -match "^(TEMPO-ESGOTADO|error: |adb: device|adb\.exe: device)" -and $o -match "TEMPO|offline|not found|no devices|closed|protocol") {
        if ((Adb @("get-state") 10) -match "^device") { if ($o -match "TEMPO") { return "" } else { return (Adb @("shell", $cmd) $seg) } }
        $script:quedasDeRede++
        Write-Host "  A conexao caiu. Tentando voltar por ate 10 minutos..."
        $ate = (Get-Date).AddMinutes(10)
        while ((Get-Date) -lt $ate) { if (Connect-Phone) { return (Adb @("shell", $cmd) $seg) }; Start-Sleep -Seconds 10 }
        $script:caiu = $true; return ""
    }
    return $o
}
function Num($texto, $padrao) { if ("$texto" -match $padrao) { return [double]$Matches[1] } else { return $null } }

# ---------------------------------------------------------------- tela do ELONEXT
function Plain($t) { return (-join ("$t".Normalize([Text.NormalizationForm]::FormD).ToCharArray() | Where-Object { [Globalization.CharUnicodeInfo]::GetUnicodeCategory($_) -ne "NonSpacingMark" })).ToLower() }
function Front { if ((Shell "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'") -match "u\d+ ([\w.]+)/") { return $Matches[1] } else { return "" } }
function Dump {
    $x = Shell "uiautomator dump /sdcard/elx-tela.xml >/dev/null 2>&1; cat /sdcard/elx-tela.xml; rm -f /sdcard/elx-tela.xml" 45
    $l = @()
    foreach ($m in [regex]::Matches($x, "<node [^>]*>")) {
        $n = $m.Value; $t = ""; $d = ""; $x1 = 0; $y1 = 0
        if ($n -match ' text="([^"]*)"') { $t = [Net.WebUtility]::HtmlDecode($Matches[1]) }
        if ($n -match ' content-desc="([^"]*)"') { $d = [Net.WebUtility]::HtmlDecode($Matches[1]) }
        if ($n -match 'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"') { $x1 = [int](([int]$Matches[1] + [int]$Matches[3]) / 2); $y1 = [int](([int]$Matches[2] + [int]$Matches[4]) / 2) }
        $l += [pscustomobject]@{ t = $t; d = $d; edit = ($n -match 'class="android.widget.EditText"'); x = $x1; y = $y1; pkg = $(if ($n -match ' package="([^"]*)"') { $Matches[1] } else { "" }) }
    }
    return $l
}
function Nodes { if ((Front) -ne $Pkg) { return @() } else { return @(Dump) } }   # nenhuma outra tela e lida
function Tap($no) { return (Shell "input tap $($no.x) $($no.y)") }
function Find-Node($l, $padrao) { return ($l | Where-Object { (Plain $_.t) -match $padrao -or (Plain $_.d) -match $padrao } | Select-Object -First 1) }
function Scroll {   # rola para baixo, na medida desta tela
    if (-not $script:tela) { $script:tela = if ((Shell "wm size") -match "(\d+)x(\d+)\s*$") { @([int]$Matches[1], [int]$Matches[2]) } else { @(1080, 2400) } }
    $x = [int]($script:tela[0] / 2); Shell "input swipe $x $([int]($script:tela[1] * 0.72)) $x $([int]($script:tela[1] * 0.32)) 350" | Out-Null; Start-Sleep -Seconds 1
}
function Home-Key { Shell "input keyevent 3" | Out-Null }
function Awake { Shell "input keyevent 224" | Out-Null }
$script:conhecidos = @($Pkg, "")
function Wait-Free {   # se voce pegar o celular, o roteiro espera
    foreach ($i in 1..40) {
        $lig = Shell "dumpsys telephony.registry | grep -E 'mCallState=[12]'"
        $f = Front
        if ($lig -notmatch "mCallState=[12]" -and $script:conhecidos -contains $f) { return $true }
        if ($script:caiu) { return $false }
        if ($i -eq 1) { Write-Host "  Celular em uso: esperando voce terminar (ate 10 minutos)..." }
        Start-Sleep -Seconds 15
    }
    return $false
}
function Ask($texto, [int]$limite = 25, [switch]$SemLer, [string]$Id = "") {   # digita, envia e devolve a resposta
    $o = @{ ok = $false; resposta = ""; motivo = ""; ms = 0; abriu = "" }
    if ($Id -and -not (Want $Id)) { $o.motivo = "nao pedido"; return $o }
    if (-not (Wait-Free)) { $o.motivo = "celular em uso ou desconectado"; return $o }
    Awake
    Shell "am start -n $Main --es screen conversa" | Out-Null
    $campo = $null
    foreach ($i in 1..8) { Start-Sleep -Milliseconds 700; $campo = Nodes | Where-Object { $_.edit } | Select-Object -First 1; if ($campo) { break } }
    if (-not $campo) { $o.motivo = "nao achei o campo da conversa"; return $o }
    Tap $campo | Out-Null; Start-Sleep -Milliseconds 800
    if ($campo.t -and $campo.t -ne "Mensagem") { Shell "input keycombination 113 29; input keyevent 67" | Out-Null }
    $e = Shell "input text '$($texto -replace ' ', '%s')'"
    if ($e -match "INJECT_EVENTS|SecurityException") { $o.motivo = "digitacao bloqueada"; return $o }
    $env1 = $null
    foreach ($i in 1..8) {
        Start-Sleep -Milliseconds 600; $l = Nodes
        $c = $l | Where-Object { $_.edit } | Select-Object -First 1
        if ($c -and (Plain $c.t) -eq (Plain $texto)) { $env1 = $l | Where-Object { $_.t -eq "Enviar" -or $_.d -eq "Enviar" } | Select-Object -First 1; break }
    }
    if (-not $env1) { $o.motivo = "o texto nao entrou no campo"; return $o }
    $w = [Diagnostics.Stopwatch]::StartNew()
    Tap $env1 | Out-Null
    $antes = ""; $alvoTxt = Plain $texto
    while ($w.Elapsed.TotalSeconds -lt $limite) {
        $f = Front
        if ($f -and $f -ne $Pkg) { $o.ok = $true; $o.abriu = $f; $o.ms = [int]$w.ElapsedMilliseconds; return $o }
        if ($SemLer) { Start-Sleep -Milliseconds 200; continue }
        $l = @(Nodes | Where-Object { -not $_.edit -and $_.t.Length -gt 1 })
        $k = -1; for ($j = 0; $j -lt $l.Count; $j++) { if ((Plain $l[$j].t) -eq $alvoTxt) { $k = $j } }
        $resto = @(if ($k -ge 0) { $l | Select-Object -Skip ($k + 1) } else { $l })
        $resp = @($resto | Where-Object { $_.t -notmatch "^(Enviar|Mensagem|Falar|Anexar)$" -and $_.t -notmatch "^\W+$" })
        $t = if ($resp.Count) { if ($k -ge 0) { ($resp | ForEach-Object { $_.t }) -join " " } else { $resp[-1].t } } else { "" }
        if ($t -and $t -eq $antes -and $t -notmatch "\u2026$") { $o.ok = $true; $o.resposta = $t; $o.ms = [int]$w.ElapsedMilliseconds; $o.no = $resp[0]; return $o }
        $antes = $t; Start-Sleep -Milliseconds 400
    }
    $o.resposta = $antes; $o.motivo = "sem resposta em $limite s"
    return $o
}
function Test-Reply($id, $nome, $texto, $padrao, [int]$limite = 25, [switch]$Privado) {   # uma repeticao; a nota diz quando foi preciso
    if (-not (Want $id)) { return @{ resposta = ""; motivo = "nao pedido" } }
    foreach ($vez in 1..2) {
        $a = Ask $texto $limite
        if ($a.motivo -match "bloqueada|em uso") { Add-Result $id $nome "pendente" $a.motivo; return $a }
        if ($a.ok -and -not $a.abriu -and (Plain $a.resposta) -match $padrao) {
            Add-Result $id $nome "aprovado" $(if ($vez -eq 2) { "so na segunda tentativa" } else { "" }); return $a
        }
        if ($a.abriu) { Home-Key }
    }
    $que = if ($a.abriu) { "abriu $($a.abriu)" } elseif ($a.motivo) { $a.motivo } elseif ($Privado) { "resposta diferente do esperado (texto nao gravado)" } else { "respondeu: " + $a.resposta.Substring(0, [Math]::Min(160, $a.resposta.Length)) }
    Add-Result $id $nome "reprovado" $que
    return $a
}
function Read-State($nome) {
    $m = Shell "dumpsys -t 40 meminfo -s $Pkg" 50; $b = Shell "dumpsys battery"; $t = Shell "dumpsys thermalservice"
    # consumo em 5 s do aplicativo e do motor de linguagem (processo separado); 100 = um nucleo cheio
    $c = Shell ("n() { ps -A -o PID,ARGS | grep NOME | grep -v grep; }; c() { n | while read p x; do cat /proc/`$p/stat; done; }; c; sleep 5; echo MEIO; c; echo FIM; ps -A -o RSS,ARGS | grep NOME | grep -v grep" -replace "NOME", $Pkg)
    $ticks = @{}; $delta = 0; $motor = 0; $fase = 0
    foreach ($l in ($c -split "`n")) {
        if ($l -match "^MEIO") { $fase = 1 } elseif ($l -match "^FIM") { $fase = 2 }
        elseif ($fase -lt 2 -and $l -match "^(\d+) \(.*\) (\S.*)$") {
            $id = $Matches[1]; $v = $Matches[2] -split " "; $t2 = [long]$v[11] + [long]$v[12]
            if ($fase -eq 0) { $ticks[$id] = $t2 } elseif ($ticks.ContainsKey($id)) { $delta += $t2 - $ticks[$id] }
        }
        elseif ($fase -eq 2 -and $l -match "^\s*(\d+)\s.*libelxengine") { $motor += [int]([int]$Matches[1] / 1024) }
    }
    $pss = Num $m "TOTAL(?: PSS)?:?\s+(\d+)"; $temp = Num $b "temperature: (\d+)"
    $o = [ordered]@{ momento = $nome; memoria_mb = $(if ($pss) { [int]($pss / 1024) }); motor_mb = $motor; cpu_soma_nucleos = $(if ($ticks.Count) { [math]::Round($delta / 5.0, 1) }); bateria = (Num $b "level: (\d+)"); bateria_graus = $(if ($temp) { $temp / 10 }); carregando = ($b -match "(AC|USB|Wireless) powered: true"); termico = (Num $t "Thermal Status: (\d+)") }
    $r.medidas = @($r.medidas) + @($o)
    Write-Host "  medida ($nome): $($o.memoria_mb) MB + motor $motor MB, CPU $($o.cpu_soma_nucleos)%, bateria $($o.bateria)%, $($o.bateria_graus) graus, termico $($o.termico)"
    Save-Report
    return $o
}

# ---------------------------------------------------------------- volume de midia e rede so do aplicativo de teste
function Get-Volume { return (Num (Shell "cmd media_session volume --stream 3 --get") "volume is (\d+)") }
function Set-Volume($v) { Shell "cmd media_session volume --stream 3 --set $([int]$v)" | Out-Null }
function Block-Net {   # corta a internet so do ELONEXT de teste; o Wi-Fi do celular continua ligado
    $script:cadeia = (Shell "cmd connectivity get-chain3-enabled") -match "enabled"
    if (-not $script:cadeia) { Shell "cmd connectivity set-chain3-enabled true" | Out-Null }
    Shell "cmd connectivity set-package-networking-enabled false $Pkg" | Out-Null
    $script:rede = $true
    return ((Shell "cmd connectivity get-package-networking-enabled $Pkg") -match "deny")
}
function Restore-Net {
    if (-not $script:rede) { return }
    Shell "cmd connectivity set-package-networking-enabled true $Pkg" | Out-Null
    if (-not $script:cadeia) { Shell "cmd connectivity set-chain3-enabled false" | Out-Null }
    $script:rede = $false
}

# ================================================================ inicio
Write-Host "ELONEXT $Versao - homologacao automatica e silenciosa"
Write-Host "Leva de 15 a 30 minutos. Nao precisa fazer nada. Deixe o notebook sem suspender e o celular desbloqueado, no Wi-Fi.`n"
$pais = @($aqui); $p = $aqui; foreach ($i in 1..3) { if ($p) { $p = Split-Path -Parent $p; if ($p) { $pais += $p } } }
$casa = @($env:USERPROFILE, $env:HOME | Where-Object { $_ } | Select-Object -First 1)
$lugares = @($pais) + @($casa | ForEach-Object { Join-Path $_ "ELONEXT"; Join-Path $_ "Downloads"; Join-Path $_ "Desktop" }) | Select-Object -Unique | Where-Object { Test-Path $_ }
$script:Adb = $env:ELX_ADB
if (-not $script:Adb) { foreach ($l in $lugares) { $f = Join-Path (Join-Path $l "platform-tools") "adb.exe"; if (Test-Path $f) { $script:Adb = $f; break } } }
if (-not $script:Adb -and $env:LOCALAPPDATA) { $f = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"; if (Test-Path $f) { $script:Adb = $f } }
if (-not $script:Adb) { $c = Get-Command adb -ErrorAction SilentlyContinue; if ($c) { $script:Adb = $c.Source } }
if (-not $script:Adb) { Write-Host "Nao achei o adb.exe. Coloque este arquivo na pasta ELONEXT, ao lado de platform-tools."; exit 2 }
$ErrorActionPreference = "Continue"; & $script:Adb start-server; $ErrorActionPreference = "Stop"   # o servidor nasce aqui, fora das chamadas com tempo limite
$script:enderecos = @($EnderecoInicial)
foreach ($l in $lugares) { Get-ChildItem $l -Recurse -Depth 2 -Filter "endereco.txt" -ErrorAction SilentlyContinue | ForEach-Object { $script:enderecos = @(("" + (Get-Content $_.FullName -TotalCount 1)).Trim()) + $script:enderecos } }
$script:enderecos = @($script:enderecos | Where-Object { $_ } | Select-Object -Unique)
if (-not (Connect-Phone)) {
    Write-Host "Nao encontrei o celular. Espero ate 10 minutos: confira se a Depuracao sem fio esta ligada."
    $ate = (Get-Date).AddMinutes(10); $ok = $false
    while (-not $ok -and (Get-Date) -lt $ate) { Start-Sleep -Seconds 10; $ok = Connect-Phone }
    if (-not $ok) { Add-Result "0" "Conexao com o celular" "pendente" "o celular nao respondeu; nada foi testado"; exit 3 }
}

try {
    # ------------------------------------------------------------ 1. aparelho e instalacao
    Write-Host "Instalacao"
    $r.aparelho = [ordered]@{ marca = Shell "getprop ro.product.brand"; modelo = Shell "getprop ro.product.model"; nome = Shell "getprop ro.product.marketname"; android = Shell "getprop ro.build.version.release"; api = Shell "getprop ro.build.version.sdk"
        hyperos = Shell "getprop ro.mi.os.version.name"; abi = Shell "getprop ro.product.cpu.abi"; chip = Shell "getprop ro.soc.model"; memoria = (Shell "grep -m1 MemTotal /proc/meminfo"); espaco = (Shell "df -h /data | tail -1"); emulador = ((Shell "getprop ro.kernel.qemu") -eq "1") }
    function Installed { return (Num (Shell "dumpsys package $Pkg | grep -m1 versionCode") "versionCode=(\d+)") }
    function Same-Apk { $q = ((Shell "pm path $Pkg") -split "`n")[0] -replace "^package:", ""; return ($q -and (Shell "sha256sum $q" 60) -match $Sha) }
    $antes = Installed; $naoRefez = ($antes -eq [double]$Codigo -and (Same-Apk))
    if ($naoRefez) { $r.instalacao = "ja estava instalado; nao foi refeita" }
    else {
        $apk = $null
        foreach ($l in $lugares) { $apk = Get-ChildItem $l -Recurse -Depth 3 -Filter $NomeApk -ErrorAction SilentlyContinue | Where-Object { (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower() -eq $Sha } | Select-Object -First 1; if ($apk) { break } }
        if (-not $apk) {
            foreach ($l in $lugares) {
                $z = Get-ChildItem $l -Recurse -Depth 2 -Filter ($NomeZip -replace "\.zip$", "*.zip") -ErrorAction SilentlyContinue | Select-Object -First 1
                if (-not $z) { continue }
                $tmp = Join-Path $dir "apk"; New-Item -ItemType Directory -Force $tmp | Out-Null
                Expand-Archive -Path $z.FullName -DestinationPath $tmp -Force
                $apk = Get-Item (Join-Path $tmp $NomeApk) -ErrorAction SilentlyContinue
                if ($apk -and (Get-FileHash $apk.FullName -Algorithm SHA256).Hash.ToLower() -eq $Sha) { break } else { $apk = $null }
            }
        }
        if (-not $apk) { $r.instalacao = "APK $NomeApk nao encontrado no notebook" }
        else {
            Write-Host "  Instalando por cima, sem apagar dados. O HyperOS pode pedir confirmacao na tela do celular..."
            Awake
            $inst = Adb @("install", "-r", $apk.FullName) 300
            $r.instalacao = if ($inst -match "Success") { "instalado agora" } elseif ($inst -match "(INSTALL_[A-Z_]+)") { "recusado pelo celular: " + $Matches[1] } else { "nao concluiu" }
        }
    }
    $code = Installed; $igual = if ($code) { Same-Apk } else { $false }
    $r.versao_instalada = Shell "dumpsys package $Pkg | grep -m1 versionName"
    if ($code -eq [double]$Codigo -and $igual) { Add-Result "I1" "Instalacao da versao $Versao, arquivo identico ao do kit" "aprovado" $r.instalacao }
    else { Add-Result "I1" "Instalacao da versao $Versao" "pendente" "$($r.instalacao); no celular: $(if ($code) { $code } else { 'nenhuma versao de teste' }). Aceite na tela do celular; nao desative o Play Protect" }
    if (-not $code) { throw "FIM: sem o aplicativo de teste nao ha o que testar" }

    $q = Shell "dumpsys package $Pkg"
    $serv = (Shell "cmd package query-services --components -a android.accessibilityservice.AccessibilityService") + (Shell "cmd package query-services --components -a android.service.notification.NotificationListenerService")
    Add-Result "19" "O ELONEXT Teste nao aparece em Acessibilidade nem em Acesso a notificacoes" $(if ($serv -match [regex]::Escape("$Pkg/")) { "reprovado" } else { "aprovado" }) ""
    $proib = @([regex]::Matches($q, "android\.permission\.(READ_SMS|RECEIVE_SMS|SEND_SMS|READ_CONTACTS|READ_CALL_LOG|CALL_PHONE|SYSTEM_ALERT_WINDOW|REQUEST_INSTALL_PACKAGES|ACCESS_BACKGROUND_LOCATION|QUERY_ALL_PACKAGES)") | ForEach-Object { $_.Value } | Select-Object -Unique)
    Add-Result "P1" "Nenhuma permissao de SMS, contatos, chamadas ou sobreposicao" $(if ($proib.Count) { "reprovado" } else { "aprovado" }) ($proib -join ", ")
    $r.permissoes = @([regex]::Matches($q, "android\.permission\.(\w+): granted=(true|false)") | ForEach-Object { "$($_.Groups[1].Value)=$($_.Groups[2].Value)" } | Select-Object -Unique)
    $calendario = $r.permissoes -contains "READ_CALENDAR=true"; $mic = $r.permissoes -contains "RECORD_AUDIO=true"

    # ------------------------------------------------------------ 2. silencio e tela
    if (Test-Path $volFile) { $script:vol = [int](Get-Content $volFile -TotalCount 1) } else { $script:vol = Get-Volume; if ($null -ne $script:vol) { Set-Content -Encoding ASCII $volFile ([int]$script:vol) } }
    Set-Volume 0; $mudo = (Get-Volume) -eq 0
    Add-Result "S1" "Volume de midia em zero durante os testes" $(if ($mudo) { "aprovado" } else { "pendente" }) $(if ($mudo) { "sera devolvido no fim" } else { "nao confirmei o silencio: pulei o que abre outros aplicativos" })

    Awake; Shell "wm dismiss-keyguard" | Out-Null; Start-Sleep -Seconds 2
    $marca = Shell "date '+%Y-%m-%d %H:%M:%S'"
    function Locked { return ((Shell "dumpsys window | grep -E 'isKeyguardShowing|mDreamingLockscreen|KeyguardShowing'") -match "(isKeyguardShowing|mDreamingLockscreen|mKeyguardShowing)=true") }
    if (Locked) {
        Write-Host "  O celular esta bloqueado. Espero o desbloqueio por ate 45 minutos (sem pressa)..."
        $ate = (Get-Date).AddMinutes(45); while ((Locked) -and -not $script:caiu -and (Get-Date) -lt $ate) { Start-Sleep -Seconds 15 }
        if (Locked) { throw "FIM: o celular ficou bloqueado; so os testes sem tela foram feitos" }
    }
    $casaPkg = if ((Shell "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1") -match "^([\w.]+)/") { $Matches[1] } else { "" }
    $script:conhecidos += @($casaPkg, "com.miui.home", "com.mi.android.globallauncher")
    if (-not (Wait-Free)) { throw "FIM: o celular estava em uso" }

    # ------------------------------------------------------------ 3. abertura e configuracao inicial
    Write-Host "Abertura e telas"
    $frio = @()
    foreach ($n in 1..5) { Shell "am force-stop $Pkg" | Out-Null; Start-Sleep -Seconds 1; $v = Num (Shell "am start -W -n $Main" 60) "TotalTime: (\d+)"; if ($v) { $frio += [int]$v }; Start-Sleep -Seconds 3 }
    $r.desempenho.abertura_fria_ms = $frio
    Add-Result "A1" "Abrir 5 vezes do zero sem cair" $(if ($frio.Count -eq 5 -and (Front) -eq $Pkg) { "aprovado" } else { "reprovado" }) ("ms: " + ($frio -join ", "))
    Read-State "depois de abrir" | Out-Null

    $l = Nodes; $passo = Find-Node $l "^passo \d de 5"
    $toque = Shell "input keyevent 0"; $script:digita = $toque -notmatch "INJECT_EVENTS|SecurityException"
    if (-not $script:digita) { Add-Result "D1" "Controle da tela pelo notebook" "pendente" "ligue 'Depuracao USB (configuracoes de seguranca)' nas Opcoes do desenvolvedor; sem isso os testes de conversa nao rodam" }
    $nomes = @($r.aparelho.nome, $r.aparelho.modelo | Where-Object { $_ } | ForEach-Object { Plain $_ })
    if ($passo -and $script:digita) {
        $tela = Plain (($l | ForEach-Object { $_.t }) -join " "); $certo = @($nomes | Where-Object { $tela.Contains($_) }).Count -gt 0
        foreach ($i in 1..5) { $l = Nodes; $b = Find-Node $l "^(continuar|concluir)$"; if (-not $b) { Scroll; $l = Nodes; $b = Find-Node $l "^(continuar|concluir)$" }; if (-not $b) { break }; Tap $b | Out-Null; Start-Sleep -Seconds 2 }
        $fim = -not (Find-Node (Nodes) "^passo \d de 5")
        Add-Result "1" "Configuracao inicial em 5 passos, com o modelo certo do celular" $(if ($certo -and $fim) { "aprovado" } else { "reprovado" }) $(if (-not $certo) { "o nome do aparelho nao apareceu" } elseif (-not $fim) { "nao chegou ao fim dos passos" } else { "sem baixar nada; valores padrao" })
    }
    elseif (-not $passo) { Add-Result "1" "Configuracao inicial" "pendente" "ja tinha sido concluida antes; o modelo do celular e conferido no item 9" }

    $telas = @("Voz", "Assistente do Android", "Personalidade", "Ferramentas", "Modelos", "Agentes", "Execu\u00e7\u00f5es", "Desempenho", "Diagn\u00f3stico", "Pacotes", "Biblioteca", "Pesquisa online", "Imagens", "Lembretes", "Rotinas", "Habilidades", "Permiss\u00f5es", "Privacidade", "Apar\u00eancia") | ForEach-Object { [regex]::Unescape($_) }
    $ruins = @(); $permTela = ""; $modelosTela = ""
    if (-not (Want "T1")) { $telas = $telas | Where-Object { (Plain $_) -eq "permissoes" } }
    foreach ($t in $telas) {
        if (-not (Wait-Free)) { break }
        Shell "am start -n $Main --es open '$t'" | Out-Null; Start-Sleep -Milliseconds 1200
        $l = Nodes; if (@($l | Where-Object { $_.t.Length -gt 2 }).Count -lt 3) { Start-Sleep -Seconds 2; $l = Nodes }
        if (@($l | Where-Object { $_.t.Length -gt 2 }).Count -lt 3) { $ruins += (Plain $t) }
        if ((Plain $t) -eq "permissoes") { $permTela = Plain (($l | ForEach-Object { $_.t }) -join " ") }
        if ((Plain $t) -eq "modelos") { $modelosTela = Plain (($l | ForEach-Object { $_.t }) -join " ") }
    }
    Add-Result "T1" "As $($telas.Count) telas da Central abrem com conteudo" $(if ($ruins.Count) { "reprovado" } else { "aprovado" }) ($ruins -join ", ")
    Add-Result "2" "Tela Permissoes explica os acessos" $(if ($permTela -match "microfone") { "aprovado" } else { "reprovado" }) "conceder e retirar pela tela do Android depende de voce; microfone $(if ($mic) { 'ja liberado' } else { 'ainda nao liberado' })"

    if ($script:digita) {
        # -------------------------------------------------------- 4. comandos da conversa
        Write-Host "Conversa"
        $x = Test-Reply "V4" "Que horas sao" "que horas sao" "\d{1,2}[:h]\s?\d{2}|\d{1,2} horas"
        $bat = [int](Num (Shell "dumpsys battery") "level: (\d+)")
        $x = Test-Reply "9a" "Quanto de bateria (confere com o Android)" "quanto de bateria" "\b($($bat - 1)|$bat|$($bat + 1))\b"
        $alvoNome = (@($nomes | ForEach-Object { [regex]::Escape($_) }) -join "|")
        $x = Test-Reply "9b" "Qual e o meu celular (confere com o Android)" "qual e o meu celular" $alvoNome

        Set-Volume 0; $a = Ask "aumenta o volume" -Id "8"; $v = Get-Volume; Set-Volume 0
        if ($a.motivo) { Add-Result "8" "Aumentar o volume" "pendente" $a.motivo } else { Add-Result "8" "Aumentar o volume (conferido no Android)" $(if ($v -gt 0) { "aprovado" } else { "reprovado" }) "tocar e pausar musica fica pendente, para nao fazer som" }

        $x = Test-Reply "13a" "Anotar" "anota ai: teste automatico do elonext" "anot"
        $x = Test-Reply "13b" "Ler anotacoes" "minhas anotacoes" "teste automatico do elonext" -Privado
        $x = Test-Reply "13c" "Apagar so a anotacao do teste" "apaga a anotacao teste automatico do elonext" "apaguei"
        $x = Test-Reply "13d" "Lista" "adiciona item de teste elonext na lista de homologacao" "coloquei"
        $x = Test-Reply "13e" "Limpar a lista do teste" "limpa a lista de homologacao" "limpei"
        $x = Test-Reply "13f" "Criar tarefa" "cria uma tarefa: conferir teste elonext" "tarefa|lembrete|anot"
        $x = Test-Reply "13g" "Listar tarefas" "minhas tarefas" "conferir teste elonext" -Privado
        $x = Test-Reply "13h" "Concluir a tarefa do teste" "conclui a tarefa conferir teste elonext" "conclu|feita|pronto"
        $x = Test-Reply "13i" "Resumo do dia" "resumo do dia" "\w{3}" -Privado
        $x = Test-Reply "M1" "Guardar uma memoria" "lembra que a cor do teste elonext e turquesa" "vou lembrar|guard"
        $x = Test-Reply "M2" "Usar a memoria" "qual e a cor do teste elonext" "turquesa"

        $x = Test-Reply "12a" "Criar lembrete para amanha" "me lembra de conferir o teste elonext amanha as 10 horas" "lembrete criado|vou te lembrar|combinado"
        if ((Front) -ne $Pkg) { Shell "input keyevent 4" | Out-Null }
        $noAndroid = { (Shell "dumpsys alarm | grep -E '$Pkg/tech.elonext.ai.app.Reminders'") -match "Reminders" }
        Add-Result "12b" "Lembrete agendado no Android" $(if (& $noAndroid) { "aprovado" } else { "reprovado" }) "o aviso com som nao foi disparado"

        # persistencia: fecha o processo de verdade, sem reiniciar o celular
        Shell "am force-stop $Pkg" | Out-Null; Start-Sleep -Seconds 2
        Shell "am start -W -n $Main" 60 | Out-Null; Start-Sleep -Seconds 5
        $x = Test-Reply "24a" "Memoria continua depois de encerrar o aplicativo" "qual e a cor do teste elonext" "turquesa"
        Add-Result "24b" "Lembrete volta a ser agendado depois de encerrar o aplicativo" $(if (& $noAndroid) { "aprovado" } else { "reprovado" }) ""
        $x = Test-Reply "12c" "Cancelar o lembrete do teste" "cancela o lembrete de conferir o teste elonext" "cancelei"
        $x = Test-Reply "M3" "Esquecer a memoria do teste" "esquece a cor do teste elonext" "esqueci|confirm"
        if ((Plain $x.resposta) -match "confirm") { $x = Ask "confirmo" }
        elseif ((Want "M3") -and (Plain $x.resposta) -notmatch "esqueci") { $x = Ask "esquece que a cor do teste elonext e turquesa" }   # o que o teste criou nao fica

        $x = Test-Reply "R1" "Criar rotina" "cria uma rotina: todo dia as 4h abaixa o volume" "criei a rotina"
        $num = if ((Plain $x.resposta) -match "criei a rotina (\d+)") { $Matches[1] } else { "" }
        $x = Test-Reply "R2" "Listar rotinas" "quais sao minhas rotinas" "suas rotinas[\s\S]*volume" -Privado
        if ($num) { $x = Test-Reply "R3" "Apagar a rotina do teste" "apaga a rotina $num" "apagada" }
        else { Add-Result "R3" "Apagar a rotina do teste" "pendente" "a rotina nao foi criada" }

        $a = Ask "o que eu tenho na agenda hoje" -Id "10"
        if ($a.motivo) { Add-Result "10" "Agenda de hoje" "pendente" $a.motivo }
        elseif ($a.abriu) { Shell "input keyevent 4" | Out-Null; Add-Result "10" "Agenda de hoje" "pendente" "o Android pediu a permissao, como esperado; conceder depende de voce" }
        else { Add-Result "10" "Agenda de hoje" $(if ($calendario) { "aprovado" } else { "pendente" }) $(if ($calendario) { "respondeu; o conteudo da agenda nao foi gravado" } else { "sem a permissao de agenda; conceder depende de voce" }) }
        $x = Test-Reply "11" "Compromisso: pede confirmacao antes de abrir a agenda" "marca um compromisso amanha as nove" "confirm"
        $x = Test-Reply "11b" "Cancelar descarta o compromisso" "cancela" "cancel|descart|deixei|certo|ok"
        $x = Test-Reply "14" "Quem me mandou mensagem: diz que nao le notificacoes" "quem me mandou mensagem" "nao le notifica"
        $x = Test-Reply "15" "Responder: sugere a mensagem pronta, sem enviar" "responde a Ana dizendo teste" "whatsapp|nao le notifica|nao responde"
        $x = Test-Reply "18" "Clicar em outro aplicativo: diz que nao faz" "clica em enviar" "nao toca"
        $x = Test-Reply "20" "Continua de onde paramos" "continua de onde paramos" "\w{4}" -Privado

        # -------------------------------------------------------- 5. aplicativos, com o volume em zero
        if ($mudo) {
            Write-Host "Aplicativos"
            $tem = @((Shell "pm list packages") -split "`n" | ForEach-Object { $_.Trim() -replace "^package:", "" })
            $lista = @(@("abre o zap", "com.whatsapp"), @("abre o telegram", "org.telegram.messenger"), @("abre o insta", "com.instagram.android"), @("abre o youtube", "com.google.android.youtube"), @("abre o spotify", "com.spotify.music"),
                @("abre o navegador", ""), @("abre a agenda", ""), @("abre a camera", ""), @("abre a calculadora", ""), @("abre o discador", ""), @("abre as mensagens", ""),
                @("procura receita de bolo no YouTube", "com.google.android.youtube", "17"), @("manda no whatsapp dizendo teste", "com.whatsapp|com.whatsapp.w4b", "16"), @("abre o FF", "com.dts.freefireth|com.dts.freefiremax"))
            $tempos = @(); $n = 0; $Guarda = "^com\.(miui\.securitycenter|lbe\.security\.miui|miui\.securitycore)$"
            foreach ($t in $lista) {
                $n++; $id = if ($t.Count -gt 2) { $t[2] } else { "5.$n" }
                if (-not (Want $id)) { continue }
                $quais = @($t[1] -split "\|" | Where-Object { $_ })
                if ($quais.Count -and -not @($quais | Where-Object { $tem -contains $_ }).Count) { Add-Result $id $t[0] "pendente" "aplicativo nao instalado"; continue }
                foreach ($vez in 1..2) {
                    $a = Ask $t[0] 15 -SemLer
                    $certo = $a.abriu -and ($(if ($quais.Count) { $quais -contains $a.abriu -or ($a.abriu -match "^(android|com\.android\.intentresolver)$") } else { $a.abriu -ne $casaPkg -and $a.abriu -notmatch $Guarda }))
                    Home-Key; Start-Sleep -Seconds 1
                    if ($certo -or $a.motivo -match "em uso|bloqueada" -or $a.abriu -match $Guarda) { break }
                }
                $nota = if ($a.abriu -match "^(android|com\.android\.intentresolver)$") { "o Android mostrou a escolha de aplicativo" } elseif ($a.abriu) { "$($a.abriu), $($a.ms) ms" } else { $a.motivo }
                if ($a.abriu -match $Guarda) { $nota = "o HyperOS perguntou se o ELONEXT pode abrir outro aplicativo; permitir depende de voce" }
                if ($vez -eq 2 -and $certo) { $nota += "; so na segunda tentativa" }
                if ($t[0] -match "^manda") { $nota += "; nada foi enviado" }
                if ($certo) { $tempos += $a.ms }
                Add-Result $id $t[0] $(if ($certo) { "aprovado" } elseif ($a.motivo -match "em uso|bloqueada" -or $a.abriu -match $Guarda) { "pendente" } else { "reprovado" }) $nota
                Set-Volume 0
            }
            $r.desempenho.pedido_ate_abrir_ms = $tempos
        }
        else { foreach ($i in "5", "16", "17") { Add-Result $i "Abrir outros aplicativos" "pendente" "volume nao confirmado em zero" } }

        # -------------------------------------------------------- 6. sem internet, so para o aplicativo de teste
        Write-Host "Sem internet e modelos locais"
        $corte = Block-Net
        if (-not ((Want "21a") -or (Want "21b"))) { Restore-Net }
        elseif (-not $corte) { Restore-Net; Add-Result "21a" "Funcionar sem internet" "pendente" "este Android nao deixou cortar a rede so do aplicativo; o modo aviao derrubaria a conexao" }
        else {
            $x = Test-Reply "21a" "Sem internet: responde e calcula" "quanto e 17 vezes 23" "391"
            $a = Ask "escreve uma frase curta sobre o mar e o vento" 120 -Id "21b"
            if ((Plain $a.resposta) -match "instale|central . modelos") { Add-Result "21b" "Conversa com o modelo local, sem internet" "pendente" "modelo de conversa nao instalado; o download e grande e depende da sua autorizacao em Central > Modelos" }
            elseif (-not $a.ok -or -not $a.resposta) { Add-Result "21b" "Conversa com o modelo local, sem internet" "reprovado" $a.motivo }
            else {
                $ger = @($a.ms); $est = ""
                if ($a.no) {   # segurar a resposta > Detalhes mostra o motor e a velocidade
                    Shell "input swipe $($a.no.x) $($a.no.y) $($a.no.x) $($a.no.y) 900" | Out-Null; Start-Sleep -Seconds 1
                    $d = Find-Node (Nodes) "^detalhes$"; if ($d) { Tap $d | Out-Null; Start-Sleep -Seconds 1; $est = (@(Nodes | Where-Object { $_.t -match "Respondido por" }) | Select-Object -First 1).t }
                    Shell "input keyevent 4" | Out-Null
                }
                $r.desempenho.modelo_local_detalhes = "$est"
                $viaModelo = (Plain $est) -match "modelo local"
                foreach ($p in "explica em duas frases por que as folhas ficam amarelas", "inventa um nome para um gato preto e diz o motivo") { $a = Ask $p 120; if ($a.ok) { $ger += $a.ms } }
                $r.desempenho.resposta_modelo_ms = $ger
                Read-State "depois do modelo local" | Out-Null
                Add-Result "21b" "Conversa com o modelo local, sem internet" $(if ($viaModelo -and $ger.Count -eq 3) { "aprovado" } else { "pendente" }) "$($ger.Count) de 3 respostas; ms: $($ger -join ', ')$(if (-not $viaModelo) { '; nao confirmei que veio do modelo local' })"
            }
        }

        # -------------------------------------------------------- 7. reconhecimento de voz por arquivo, sem microfone e sem som
        Write-Host "Reconhecimento de voz por arquivo"
        $ogg = Join-Path $dir "elx-teste-voz.ogg"; [IO.File]::WriteAllBytes($ogg, [Convert]::FromBase64String($AudioTeste))
        Shell "am start -n $Main --es open Imagens" | Out-Null; Start-Sleep -Seconds 2
        $b = Find-Node (Nodes) "^transcrever audio$"
        foreach ($i in 1..3) { if ($b) { break }; Scroll; $b = Find-Node (Nodes) "^transcrever audio$" }
        if (-not $b) { Add-Result "V1" "Reconhecer fala gravada" "reprovado" "nao achei o botao Transcrever audio" }
        else {
            Adb @("push", $ogg, "/sdcard/Download/elx-teste-voz.ogg") 60 | Out-Null; Start-Sleep -Seconds 2
            Tap $b | Out-Null; Start-Sleep -Seconds 3
            if ((Front) -eq $Pkg) {
                $falta = Plain ((Nodes | ForEach-Object { $_.t }) -join " "); Shell "input keyevent 4" | Out-Null
                Add-Result "V1" "Reconhecer fala gravada" "pendente" $(if ($falta -match "instale o detector") { "reconhecimento de voz nao instalado; baixe em Central > Modelos (depende da sua autorizacao)" } else { "o seletor de arquivos nao abriu" })
            }
            else {
                $achou = $null; $l = @(Dump); $achou = Find-Node $l "elx-teste-voz"
                if (-not $achou) { foreach ($i in 1..2) { Scroll; $achou = Find-Node (Dump) "elx-teste-voz"; if ($achou) { break } } }
                $l = $null
                if (-not $achou) { Shell "input keyevent 4" | Out-Null; if ((Front) -ne $Pkg) { Home-Key }; Add-Result "V1" "Reconhecer fala gravada" "pendente" "nao achei o arquivo de teste no seletor deste aparelho" }
                else {
                    Tap $achou | Out-Null; $w = [Diagnostics.Stopwatch]::StartNew(); $ouviu = ""
                    while ($w.Elapsed.TotalSeconds -lt 150) { Start-Sleep -Seconds 2; $ouviu = (@(Nodes | Where-Object { $_.t -match "trechos \u00b7|transcrevi|encontrei fala" }) | Select-Object -First 1).t; if ($ouviu) { break } }
                    $pl = Plain $ouviu
                    $partes = [ordered]@{ "comando: abre o WhatsApp" = "abre o what?s?app|abre o zap"; "comando: que horas sao" = "que horas sao"; "comando: lembrete de beber agua" = "beber agua amanha"; "comando: receita de bolo" = "receita de bolo"; "pessoa real 1" = "tomou a frente"; "pessoa real 2" = "cristianismo ortodoxo" }
                    $sim = @($partes.Keys | Where-Object { $pl -match $partes[$_] }); $nao = @($partes.Keys | Where-Object { $sim -notcontains $_ })
                    $r.desempenho.voz_transcricao = "$ouviu"; $r.desempenho.voz_ms = [int]$w.ElapsedMilliseconds; $r.desempenho.voz_audio_ms = 34800
                    Shell "input keyevent 4" | Out-Null
                    Read-State "depois de reconhecer a voz" | Out-Null
                    Add-Result "V1" "Reconhecer fala gravada (4 comandos sinteticos, 2 frases de pessoas)" $(if ($sim.Count -ge 5) { "aprovado" } else { "reprovado" }) "$($sim.Count) de 6 em $($r.desempenho.voz_ms) ms$(if ($nao.Count) { '; errou: ' + ($nao -join ', ') })"
                }
            }
            Shell "rm -f /sdcard/Download/elx-teste-voz.ogg" | Out-Null
        }
        Restore-Net
    }
    else {
        foreach ($i in "5", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "20", "21") { Add-Result $i "Teste de conversa" "pendente" "o celular nao deixou o notebook digitar" }
    }

    # ------------------------------------------------------------ 8. estabilidade e segundo plano
    Write-Host "Estabilidade"
    Shell "am start -n $Main" | Out-Null; Start-Sleep -Seconds 3
    $pid1 = ((Shell "pidof $Pkg") -split "\s+")[0]; $morno = @()
    foreach ($n in 1..15) { Home-Key; Start-Sleep -Milliseconds 700; $s = Shell "am start -W -n $Main" 60; $v = Num $s "TotalTime: (\d+)"; if ($null -ne $v) { $morno += [int]$v }; Start-Sleep -Milliseconds 500 }
    $r.desempenho.volta_ms = $morno
    $pid2 = ((Shell "pidof $Pkg") -split "\s+")[0]
    Add-Result "E1" "15 idas e voltas sem o processo cair" $(if ($pid1 -and $pid1 -eq $pid2) { "aprovado" } else { "reprovado" }) ""
    Home-Key; Start-Sleep -Seconds 60
    $fundo = Read-State "60 s em segundo plano"
    $trava = Shell "dumpsys power | grep -A30 'Wake Locks:' | grep '$Pkg'"
    $r.desempenho.trava_de_energia = [bool]$trava
    $ok = $null -ne $fundo.cpu_soma_nucleos -and $fundo.cpu_soma_nucleos -le 5 -and -not $trava
    Add-Result "E2" "Segundo plano: quase sem CPU e sem segurar o celular acordado" $(if ($null -eq $fundo.cpu_soma_nucleos) { "pendente" } elseif ($ok) { "aprovado" } else { "reprovado" }) "CPU $($fundo.cpu_soma_nucleos)% de um nucleo"
    $g = Shell "dumpsys gfxinfo $Pkg"
    $r.desempenho.quadros = [ordered]@{ total = (Num $g "Total frames rendered: (\d+)"); lentos_pct = (Num $g "Janky frames: \d+ \(([\d.]+)%\)"); p50_ms = (Num $g "50th percentile: (\d+)ms"); p90_ms = (Num $g "90th percentile: (\d+)ms"); p99_ms = (Num $g "99th percentile: (\d+)ms") }

    # como o Android registrou cada fim de processo deste aplicativo desde o inicio do roteiro
    Start-Sleep -Seconds 5
    $fins = Shell "dumpsys activity exit-info $Pkg"; $cr = 0; $anr = 0; $mem = 0
    foreach ($m in [regex]::Matches($fins, "timestamp=(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)[\s\S]*?reason=(\d+)")) {
        if ([string]::CompareOrdinal($m.Groups[1].Value, $marca) -lt 0) { continue }
        switch ($m.Groups[2].Value) { "3" { $mem++ } "4" { $cr++ } "5" { $cr++ } "6" { $anr++ } }   # falta de memoria, queda, queda nativa, ANR
    }
    $r.desempenho.encerrado_por_memoria = $mem
    if ($fins -notmatch "timestamp=") { Add-Result "E0" "Historico de encerramentos do Android" "pendente" "o Android nao mostrou o historico; E3 e E4 nao valem" }
    Add-Result "E3" "Nenhuma queda durante os testes" $(if ($cr) { "reprovado" } else { "aprovado" }) $(if ($cr) { "$cr" } else { "" })
    Add-Result "E4" "Nenhum travamento (ANR) durante os testes" $(if ($anr) { "reprovado" } else { "aprovado" }) $(if ($anr) { "$anr" } else { "" })
    if ($cr -or $anr) { $r.trecho = @((Shell "logcat -b crash -d -t 300") -split "`n" | Where-Object { $_ -match "AndroidRuntime|tech\.elonext" } | Select-Object -Last 60) }
}
catch {
    if ("$_" -match "^FIM: (.*)$") { $r.parou = $Matches[1]; Write-Host "  $($Matches[1])" } else { $r.erro_do_roteiro = "$_ (linha $($_.InvocationInfo.ScriptLineNumber))"; Write-Host "  Erro do roteiro: $($r.erro_do_roteiro)" }
}
finally {
    Write-Host "Devolvendo o celular ao estado inicial"
    Restore-Net
    if ($null -ne $script:vol) { Set-Volume $script:vol; if ((Get-Volume) -eq $script:vol) { Remove-Item $volFile -ErrorAction SilentlyContinue; $r.volume = "devolvido" } else { $r.volume = "nao confirmei a volta para $($script:vol)" } }
    $pids = ((Shell "pidof $Pkg") -split "\s+") | Where-Object { $_ -match "^\d+$" } | Select-Object -First 1
    if ($pids) { (Shell "logcat -d --pid=$pids -t 2000" 60) | Set-Content -Encoding UTF8 (Join-Path $dir "$stamp.log") }   # so do ELONEXT de teste
}
foreach ($t in @(@("3", "Baixar os modelos recomendados, pausar e continuar", "download grande: depende da sua autorizacao"), @("4", "Resposta falada", "voce pediu sem audio"), @("6", "Chamar pelo nome com outro aplicativo aberto", "precisa de voz no microfone"), @("7", "Interromper a fala dizendo 'para'", "precisa de voz e audio"),
        @("12d", "Som do lembrete na hora marcada", "voce pediu sem audio"), @("22", "Pedido com a tela bloqueada", "precisa da sua senha"), @("23", "Free Fire por 5 minutos com a escuta ligada", "precisa de voz e de jogar"), @("24c", "Lembretes depois de reiniciar o celular", "voce pediu para nao reiniciar"), @("AL", "Alarme no relogio", "criaria um alarme com som no seu relogio"))) { Add-Result $t[0] $t[1] "pendente" $t[2] }
$tot = @{}; foreach ($k in "aprovado", "reprovado", "pendente") { $tot[$k] = @($r.testes | Where-Object { $_.resultado -eq $k }).Count }
$r.resumo = [ordered]@{ aprovados = $tot.aprovado; reprovados = $tot.reprovado; pendentes = $tot.pendente; quedas_de_rede = $script:quedasDeRede; minutos = [math]::Round(((Get-Date) - $inicio).TotalMinutes, 1) }
Save-Report
$txt = @("ELONEXT $Versao - homologacao automatica em $($r.quando)", "Aparelho: $($r.aparelho.marca) $($r.aparelho.nome) $($r.aparelho.modelo), Android $($r.aparelho.android)", "Aprovados: $($tot.aprovado)  Reprovados: $($tot.reprovado)  Pendentes: $($tot.pendente)", "")
$txt += $r.testes | ForEach-Object { "{0,-10} {1,-4} {2}{3}" -f $_.resultado.ToUpper(), $_.id, $_.teste, $(if ($_.nota) { " - " + $_.nota } else { "" }) }
$txt | Set-Content -Encoding UTF8 (Join-Path $dir "$stamp.txt")
$envio = Join-Path $aqui "ENVIAR-$stamp.zip"
Compress-Archive -Path (Join-Path $dir "$stamp.*") -DestinationPath $envio -Force
Write-Host "`nAprovados: $($tot.aprovado)  Reprovados: $($tot.reprovado)  Pendentes: $($tot.pendente)  em $($r.resumo.minutos) min"
Write-Host "Envie na conversa este arquivo: $envio"
exit 0
