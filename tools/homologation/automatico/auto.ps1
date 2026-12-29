<#
Homologacao automatica e silenciosa do ELONEXT de teste. Nao pergunta nada, nao toca som, nao baixa nada, nao envia mensagem,
nao liga, nao cria alarme nem compromisso, nao aumenta o volume, nao faz vibrar, nao reinicia, nao mexe no Wi-Fi nem no Play Protect. So le a tela do proprio ELONEXT
e, no teste de audio, o seletor de arquivos para achar o arquivo de teste. Volume de midia: zerado no inicio e devolvido no fim.
Cada teste termina como aprovado, reprovado ou pendente. Texto sem acentos de proposito (PowerShell 5 sem BOM).
#>
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$Pkg = "tech.elonext.ai.homologacao"; $Main = "$Pkg/tech.elonext.ai.app.MainActivity"; $Porta = "$Pkg/tech.elonext.ai.app.TestEntry"
$Versao = "@VERSAO@"; $Codigo = "@CODIGO@"; $Sha = "@SHA@"; $NomeApk = "ELONEXT-Teste-@VERSAO@-debug-arm64.apk"; $NomeZip = "ELONEXT-Homologacao-@VERSAO@.zip"
$EnderecoInicial = "@ENDERECO@"
$aqui = if ($env:ELX_PASTA) { $env:ELX_PASTA.TrimEnd("\", "/") } else { (Get-Location).Path }
$dir = Join-Path $aqui "relatorio"; New-Item -ItemType Directory -Force $dir | Out-Null
$repete = @(Get-ChildItem $dir -Filter "elonext-auto-*.json" -ErrorAction SilentlyContinue).Count -gt 0   # uma execucao anterior pode ter parado no meio
$inicio = Get-Date; $stamp = "elonext-auto-" + $inicio.ToString("yyyyMMdd-HHmmss")
$file = Join-Path $dir "$stamp.json"; $volFile = Join-Path $dir "volume-original.txt"
$r = [ordered]@{ roteiro = "automatico-4"; quando = $inicio.ToString("yyyy-MM-dd HH:mm"); versao_esperada = $Versao; testes = @(); medidas = @(); desempenho = [ordered]@{} }

$So = "$env:ELX_SO"   # repetir so alguns: expressao com os ids, como "^(M|R|V1)"
function Want($id) { return (-not $So -or $id -match $So) }
$Conhecidos = @{ @CONHECIDOS@ }   # defeitos desta versao que ja estao corrigidos no codigo
function Save-Report { $r | ConvertTo-Json -Depth 6 | Set-Content -Encoding UTF8 $file }   # a cada teste: uma queda nao perde nada
function Add-Result($id, $nome, $res, $nota) {
    if (-not (Want $id)) { return }
    if ($res -eq "reprovado" -and $Conhecidos.ContainsKey("$id") -and "$nota" -match "^respo") { $nota = "$nota (ja corrigido no codigo, na versao $($Conhecidos["$id"]))" }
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
$script:leitura = 0.0   # segundos da leitura de tela mais demorada: num aparelho lento os prazos crescem junto
function Dump {
    $rel = [Diagnostics.Stopwatch]::StartNew()
    $x = Shell "uiautomator dump /sdcard/elx-tela.xml 2>&1 | grep -iE 'error|exception'; cat /sdcard/elx-tela.xml; rm -f /sdcard/elx-tela.xml" 45
    $script:leitura = [math]::Max($script:leitura, $rel.Elapsed.TotalSeconds)
    $l = @(); $script:falhaLeitura = if ($x -match "<node ") { "" } elseif ($x -match "(?i)([^\n]*(error|exception)[^\n]*)") { $Matches[1].Trim() } else { "o Android nao devolveu a tela" }
    foreach ($m in [regex]::Matches($x, "<node [^>]*>")) {
        $n = $m.Value; $t = ""; $d = ""; $x1 = 0; $y1 = 0
        if ($n -match ' text=(["''])(.*?)\1') { $t = [Net.WebUtility]::HtmlDecode($Matches[2]) }   # com aspas no texto, o Android usa apostrofo como delimitador
        if ($n -match ' content-desc=(["''])(.*?)\1') { $d = [Net.WebUtility]::HtmlDecode($Matches[2]) }
        if ($n -match 'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"') { $x1 = [int](([int]$Matches[1] + [int]$Matches[3]) / 2); $y1 = [int](([int]$Matches[2] + [int]$Matches[4]) / 2) }
        $l += [pscustomobject]@{ t = $t; d = $d; edit = ($n -match 'class="android.widget.EditText"'); x = $x1; y = $y1; pkg = $(if ($n -match ' package="([^"]*)"') { $Matches[1] } else { "" }) }
    }
    return $l
}
function Nodes {   # so o ELONEXT: o que outra tela mostrar e descartado
    $f = Front; $script:frente = $f; $script:falhaLeitura = ""
    if ($f -ne $Pkg) { return @() }
    return @(Dump | Where-Object { $_.pkg -eq $Pkg })
}
function Tap($no) { return (Shell "input tap $($no.x) $($no.y)") }
function Find-Node($l, $padrao) { return ($l | Where-Object { (Plain $_.t) -match $padrao -or (Plain $_.d) -match $padrao } | Select-Object -First 1) }
function Scroll {   # rola para baixo, na medida desta tela
    if (-not $script:tela) { $script:tela = if ((Shell "wm size") -match "(\d+)x(\d+)\s*$") { @([int]$Matches[1], [int]$Matches[2]) } else { @(1080, 2400) } }
    if ($script:modo -eq "porta") { Shell "am start -n $Porta --ez rolar true" | Out-Null; Start-Sleep -Seconds 1; return }
    $x = [int]($script:tela[0] / 2); Shell "input swipe $x $([int]($script:tela[1] * 0.72)) $x $([int]($script:tela[1] * 0.32)) 350" | Out-Null; Start-Sleep -Seconds 1
}
# "toque": o Android aceita toques e teclas do ADB. "porta": o HyperOS recusa e o pedido entra pela entrada do APK de teste. "": nenhum dos dois.
$script:modo = ""
function Find-Mode {
    if ((Shell "input keyevent 0") -notmatch "INJECT_EVENTS|SecurityException") { return "toque" }
    if ((Shell "cmd package resolve-activity --brief -n $Porta") -match "TestEntry") { return "porta" }
    return ""
}
function Home-Key { Shell "am start -a android.intent.action.MAIN -c android.intent.category.HOME" | Out-Null }   # sem tecla: funciona tambem quando o HyperOS recusa toques
function Back { if ($script:modo -eq "toque") { Shell "input keyevent 4" | Out-Null } else { Shell "am start -n $Main --es screen conversa" | Out-Null } }
function Lit { return ((Shell "dumpsys power | grep mWakefulness=") -match "mWakefulness=Awake") }
function Locked { return ((Shell "dumpsys window | grep -E 'KeyguardShowing|mDreamingLockscreen'; dumpsys activity activities | grep -E 'KeyguardShowing='") -match "(KeyguardShowing|mDreamingLockscreen)=true") }
function Awake { if ($script:modo -eq "porta") { if (-not (Lit)) { Shell "am start -n $Porta" | Out-Null } } else { Shell "input keyevent 224" | Out-Null } }
$script:telasSeguras = @($Pkg, "")
function Wait-Free {   # se voce pegar o celular, o roteiro espera
    foreach ($i in 1..40) {
        $lig = Shell "dumpsys telephony.registry | grep -E 'mCallState=[12]'"
        if (-not (Lit)) { Awake; Start-Sleep -Milliseconds 800 }
        $f = Front; $tela = (Lit) -and -not (Locked)
        if ($tela -and $lig -notmatch "mCallState=[12]" -and $script:telasSeguras -contains $f) { return $true }
        if ($script:caiu) { return $false }
        if ($i -eq 1) { Write-Host $(if ($tela) { "  Celular em uso: esperando voce terminar (ate 10 minutos)..." } else { "  A tela apagou ou bloqueou: esperando voce desbloquear (ate 10 minutos)..." }) }
        Start-Sleep -Seconds 15
    }
    return $false
}
function Ask($texto, [int]$limite = 25, [switch]$SemLer, [string]$Id = "", [switch]$SoLer) {   # digita, envia e devolve a resposta
    $o = @{ ok = $false; resposta = ""; motivo = ""; ms = 0; abriu = "" }
    if ($Id -and -not (Want $Id)) { $o.motivo = "nao pedido"; return $o }
    if (-not (Wait-Free)) { $o.motivo = "celular em uso, com a tela apagada ou desconectado"; return $o }
    Awake
    if ($script:modo -ne "porta" -and -not $SoLer) {
    Shell "am start -n $Main --es screen conversa" | Out-Null
    $campo = $null
    foreach ($i in 1..8) { Start-Sleep -Milliseconds 700; $campo = Nodes | Where-Object { $_.edit } | Select-Object -First 1; if ($campo) { break } }
    if (-not $campo) { $o.motivo = "nao achei o campo da conversa"; return $o }
    Tap $campo | Out-Null; Start-Sleep -Milliseconds 800
    if ($campo.t -and $campo.t -notmatch "^(Mensagem|Digite uma mensagem)$") { Shell "input keycombination 113 29; input keyevent 67" | Out-Null }
    $e = Shell "input text '$($texto -replace ' ', '%s')'"
    if ($e -match "INJECT_EVENTS|SecurityException") { $o.motivo = "digitacao bloqueada"; return $o }
    $env1 = $null
    foreach ($i in 1..8) {
        Start-Sleep -Milliseconds 600; $l = Nodes
        $c = $l | Where-Object { $_.edit } | Select-Object -First 1
        if ($c -and (Plain $c.t) -eq (Plain $texto)) { $env1 = $l | Where-Object { $_.t -eq "Enviar" -or $_.d -eq "Enviar" } | Select-Object -First 1; break }
    }
    if (-not $env1) { $o.motivo = "o texto nao entrou no campo"; return $o }
    }
    $limite = [math]::Max($limite, 5 * $script:leitura + 5)
    $w = [Diagnostics.Stopwatch]::StartNew()
    if ($SoLer) { }   # o pedido ja foi: repetir faria a acao duas vezes
    elseif ($script:modo -eq "porta") { $e = Shell "am start -n $Porta --es pedido '$texto'"; if ($e -match "SecurityException|Error") { $o.motivo = "digitacao bloqueada: a entrada de teste recusou"; return $o }; Start-Sleep -Milliseconds 1200 }
    else { Tap $env1 | Out-Null }
    $antes = ""; $alvoTxt = Plain $texto
    while ($w.Elapsed.TotalSeconds -lt $limite) {
        $f = Front
        if ($f -and $f -ne $Pkg) { $o.ok = $true; $o.abriu = $f; $o.ms = [int]$w.ElapsedMilliseconds; return $o }
        if ($SemLer) { Start-Sleep -Milliseconds 200; continue }
        $l = @(Nodes | Where-Object { -not $_.edit -and $_.t.Length -gt 1 })
        if (@($l | Where-Object { $_.t -eq "Parar" -or $_.d -eq "Parar" }).Count) { $antes = ""; Start-Sleep -Milliseconds 400; continue }   # ainda respondendo
        $k = -1; for ($j = 0; $j -lt $l.Count; $j++) { if ((Plain $l[$j].t) -eq $alvoTxt) { $k = $j } }
        $resto = @(if ($k -ge 0) { $l | Select-Object -Skip ($k + 1) } else { $l })
        $resp = @($resto | Where-Object { $_.t -notmatch "^(Enviar|Mensagem|Digite uma mensagem|Falar|Anexar|In.cio|Conversa|M.dulos|Ajustes|Confirmar|Cancelar|Copiar . A..es)$" -and $_.t -notmatch "^\W+$" })
        $t = if ($resp.Count) { if ($k -ge 0) { ($resp | ForEach-Object { $_.t }) -join " " } else { $resp[-1].t } } else { "" }
        if ($t -and $t -eq $antes -and $t -notmatch "\u2026$") { $o.ok = $true; $o.resposta = $t; $o.ms = [int]$w.ElapsedMilliseconds; $o.no = $resp[0]; return $o }
        $antes = $t; Start-Sleep -Milliseconds 400
    }
    $o.resposta = $antes; $o.motivo = "sem resposta em $([int]$limite) s"
    return $o
}
function Test-Reply($id, $nome, $texto, $padrao, [int]$limite = 25, [switch]$Privado) {   # uma repeticao; a nota diz quando foi preciso
    if (-not (Want $id)) { return @{ resposta = ""; motivo = "nao pedido" } }
    $a = @{ motivo = "" }
    foreach ($vez in 1..2) {
        $a = Ask $texto $limite -SoLer:($a.motivo -match "^sem resposta")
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

$LatComandos = @("regra", "ferramenta")
function Read-Latency {   # so os numeros por tipo de resposta; o resto da tela Execucoes nao e guardado
    $o = [ordered]@{}
    Shell "am start -n $Main --es open '$([regex]::Unescape("Execu\u00e7\u00f5es"))'" | Out-Null; Start-Sleep -Milliseconds 1500
    foreach ($i in 1..6) {
        foreach ($m in [regex]::Matches((Plain ((Nodes | ForEach-Object { $_.t }) -join "`n")), "(?m)^([^:\n]{3,40}): (\d+) respostas?.*mediana (\d+) ms.*p95 (\d+) ms")) { $o[$m.Groups[1].Value] = @{ n = [int]$m.Groups[2].Value; mediana = [int]$m.Groups[3].Value; p95 = [int]$m.Groups[4].Value } }
        if ($o.Count) { break }; Scroll
    }
    return $o
}

# ---------------------------------------------------------------- volume de midia e rede so do aplicativo de teste
function Get-Volume { return (Num (Shell "cmd media_session volume --stream 3 --get") "volume is (\d+)") }
function Set-Volume($v) {   # o Android aplica com atraso: espera a leitura confirmar
    Shell "cmd media_session volume --stream 3 --set $([int]$v)" | Out-Null
    foreach ($i in 1..10) { if ((Get-Volume) -eq [int]$v) { return }; Start-Sleep -Milliseconds 400 }
}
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
Write-Host "Leva de 20 a 45 minutos. Nao precisa fazer nada. Deixe o notebook sem suspender e o celular desbloqueado, no Wi-Fi.`n"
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
            if ($inst -notmatch "Success") {   # o HyperOS pode recusar instalacao pelo ADB: o dono instala pelo proprio celular, com o Play Protect ligado
                $motivo = $r.instalacao
                Adb @("push", $apk.FullName, "/sdcard/Download/$NomeApk") 300 | Out-Null
                Write-Host "`n  O celular nao aceitou a instalacao pelo notebook ($motivo)."
                Write-Host "  No celular: Arquivos > Downloads > $NomeApk > Instalar. Espero ate 20 minutos.`n"
                $ate = (Get-Date).AddMinutes(20); while ((Installed) -ne [double]$Codigo -and -not $script:caiu -and (Get-Date) -lt $ate) { Start-Sleep -Seconds 10 }
                if ((Installed) -eq [double]$Codigo) { $r.instalacao = "instalado pelo dono no celular; pelo notebook: $motivo"; Shell "rm -f /sdcard/Download/$NomeApk" | Out-Null }
            }
        }
    }
    $code = Installed; $igual = if ($code) { Same-Apk } else { $false }
    $r.versao_instalada = Shell "dumpsys package $Pkg | grep -m1 versionName"
    if ($code -eq [double]$Codigo -and $igual) { Add-Result "I1" "Instalacao da versao $Versao, arquivo identico ao do kit" "aprovado" $r.instalacao }
    else { Add-Result "I1" "Instalacao da versao $Versao" "pendente" "$($r.instalacao); no celular: $(if ($code) { $code } else { 'nenhuma versao de teste' }). Aceite na tela do celular; nao desative o Play Protect" }
    if ($code -ne [double]$Codigo -and -not $env:ELX_SO) { throw "FIM: a versao $Versao nao foi instalada; nada mais foi testado" }

    $q = Shell "dumpsys package $Pkg"
    $serv = (Shell "cmd package query-services --components -a android.accessibilityservice.AccessibilityService") + (Shell "cmd package query-services --components -a android.service.notification.NotificationListenerService")
    Add-Result "19" "O ELONEXT Teste nao aparece em Acessibilidade nem em Acesso a notificacoes" $(if ($serv -match [regex]::Escape("$Pkg/")) { "reprovado" } else { "aprovado" }) ""
    $proib = @([regex]::Matches($q, "android\.permission\.(READ_SMS|RECEIVE_SMS|SEND_SMS|READ_CONTACTS|READ_CALL_LOG|CALL_PHONE|SYSTEM_ALERT_WINDOW|REQUEST_INSTALL_PACKAGES|ACCESS_BACKGROUND_LOCATION|QUERY_ALL_PACKAGES)") | ForEach-Object { $_.Value } | Select-Object -Unique)
    Add-Result "P1" "Nenhuma permissao de SMS, contatos, chamadas ou sobreposicao" $(if ($proib.Count) { "reprovado" } else { "aprovado" }) ($proib -join ", ")
    $r.permissoes = @([regex]::Matches($q, "android\.permission\.(\w+): granted=(true|false)") | ForEach-Object { "$($_.Groups[1].Value)=$($_.Groups[2].Value)" } | Select-Object -Unique)
    Add-Result "P2" "Aplicativo fechado para copia de dados e para depuracao" $(if ($q -match "flags=\[[^\]]*(DEBUGGABLE|ALLOW_BACKUP)") { "reprovado" } elseif ($q -match "flags=\[") { "aprovado" } else { "pendente" }) "conferido no registro do Android"
    $pp = Shell "settings get global package_verifier_user_consent"; $loja = (Shell "pm path com.android.vending") -match "package:"
    Add-Result "PP" "Instalado com a verificacao do Play Protect ligada" $(if ($loja -and $pp -match "^1") { "aprovado" } else { "pendente" }) $(if ($pp -match "^1") { "so li o ajuste; nada foi mudado" } else { "ajuste do Android: $pp; confira na Play Store > Play Protect" })
    $r.hyperos = [ordered]@{ economia = $(if ((Shell "dumpsys deviceidle whitelist") -match [regex]::Escape($Pkg)) { "sem restricao" } else { "economia de bateria ligada para o aplicativo" }); grupo = (Shell "am get-standby-bucket $Pkg"); inicio_automatico = (Shell "cmd appops get $Pkg 10008") }
    $calendario = $r.permissoes -contains "READ_CALENDAR=true"; $mic = $r.permissoes -contains "RECORD_AUDIO=true"

    # ------------------------------------------------------------ uso real: so observa enquanto voce joga ou deixa a tela apagada
    if ($env:ELX_JOGO) {
        $q0 = @{ total = 0; vivo = 0; escuta = 0; jogo = 0; apagada = 0; outro = 0 }; $cpus = @(); $graus = @(); $term = @(); $ram = @(); $pidA = ((Shell "pidof $Pkg") -split "\s+")[0]; $trocas = 0; $escutouAntes = $false; $nivel0 = $null
        Write-Host "Uso real por $($env:ELX_JOGO) minutos. Ligue a escuta continua no ELONEXT, abra o jogo e depois deixe a tela apagada. Nada sera tocado no celular."
        $fimJ = (Get-Date).AddMinutes([double]$env:ELX_JOGO)
        while ((Get-Date) -lt $fimJ -and -not $script:caiu) {
            $f = Front; $aceso = Lit
            $onde = if (-not $aceso) { "tela apagada" } elseif (Locked) { "tela bloqueada" } elseif ($f -match "^com\.dts\.freefire") { "Free Fire" } elseif ($f -eq $Pkg) { "ELONEXT" } else { "outro aplicativo" }   # o nome dos outros nao e guardado
            $m = Read-State "uso real, $onde"; $q0.total++
            $esc = (Shell "dumpsys activity services $Pkg | grep -A25 VoiceService | grep isForeground=true") -match "true"
            $pidB = ((Shell "pidof $Pkg") -split "\s+")[0]; if ($pidB) { $q0.vivo++ }; if ($pidA -and $pidB -ne $pidA) { $trocas++ }; $pidA = $pidB
            if ($esc) { $q0.escuta++; $escutouAntes = $true } elseif ($escutouAntes) { $r.escuta_parou_em = $onde }
            if ($onde -eq "Free Fire") { $q0.jogo++ } elseif ($onde -match "^tela") { $q0.apagada++ } else { $q0.outro++ }
            if ($null -ne $m.cpu_soma_nucleos) { $cpus += $m.cpu_soma_nucleos }; if ($m.bateria_graus) { $graus += $m.bateria_graus }; if ($null -ne $m.termico) { $term += $m.termico }; if ($m.memoria_mb) { $ram += $m.memoria_mb }
            if ($null -eq $nivel0) { $nivel0 = $m.bateria }; $nivel1 = $m.bateria
            Start-Sleep -Seconds 20
        }
        $r.desempenho.uso_real = [ordered]@{ leituras = $q0.total; no_free_fire = $q0.jogo; tela_apagada_ou_bloqueada = $q0.apagada; com_escuta = $q0.escuta; processo_trocado = $trocas; bateria_antes = $nivel0; bateria_depois = $nivel1 }
        $onde = "$($q0.total) leituras: $($q0.jogo) no Free Fire, $($q0.apagada) com a tela apagada ou bloqueada"
        $cpuM = @($cpus | Sort-Object); $cpuM = if ($cpuM.Count) { $cpuM[[int][math]::Floor(($cpuM.Count - 1) / 2)] } else { $null }
        $gMax = ($graus | Measure-Object -Maximum).Maximum; $tMax = ($term | Measure-Object -Maximum).Maximum; $rMax = ($ram | Measure-Object -Maximum).Maximum
        $pouco = $q0.total -lt 6 -or -not ($q0.jogo + $q0.apagada)   # sem jogo nem tela apagada, ou com poucas leituras, nada e aprovado
        if ($pouco) { $onde += "; pouco para aprovar: jogue e deixe a tela apagada" }
        Add-Result "JG1" "Processo continua durante o uso real" $(if ($q0.total -and ($q0.vivo -ne $q0.total -or $trocas)) { "reprovado" } elseif ($pouco) { "pendente" } elseif ($q0.vivo -eq $q0.total -and -not $trocas) { "aprovado" } else { "reprovado" }) $onde
        Add-Result "JG2" "Escuta continua segue ligada fora do ELONEXT" $(if (-not $escutouAntes -or -not ($q0.jogo + $q0.apagada + $q0.outro)) { "pendente" } elseif ($r.escuta_parou_em) { "reprovado" } elseif ($pouco) { "pendente" } else { "aprovado" }) $(if (-not $escutouAntes) { "a escuta nao estava ligada" } elseif ($r.escuta_parou_em) { "parou em: $($r.escuta_parou_em); se a pausa em jogos estiver ligada, e o esperado no Free Fire" } else { "ligada em $($q0.escuta) de $($q0.total); isto nao prova que ela entendeu a sua voz" })
        Add-Result "JG3" "Bateria abaixo de 43 graus e Android sem limitar por calor no uso real" $(if ($null -eq $gMax) { "pendente" } elseif ($gMax -ge 43 -or $tMax -ge 2) { "reprovado" } elseif ($pouco) { "pendente" } else { "aprovado" }) "maximo $gMax graus, estado termico $tMax; o jogo tambem esquenta"
        Add-Result "JG4" "ELONEXT leve durante o uso real: ate 15% de um nucleo e 400 MB" $(if ($null -eq $cpuM) { "pendente" } elseif ($cpuM -gt 15 -or $rMax -gt 400) { "reprovado" } elseif ($pouco) { "pendente" } else { "aprovado" }) "CPU mediana $cpuM%, memoria maxima $rMax MB"
        throw "FIM: uso real medido"
    }

    # ------------------------------------------------------------ 2. silencio e tela
    $script:modo = Find-Mode
    $script:vol = Get-Volume
    if (-not $script:vol -and (Test-Path $volFile)) { $script:vol = [int](Get-Content $volFile -TotalCount 1) } else { if ($null -ne $script:vol) { Set-Content -Encoding ASCII $volFile ([int]$script:vol) } }
    Set-Volume 0; $mudo = (Get-Volume) -eq 0
    Add-Result "S1" "Volume de midia em zero durante os testes" $(if ($mudo) { "aprovado" } else { "pendente" }) $(if ($mudo) { "sera devolvido no fim" } else { "nao confirmei o silencio (o Android informou: $(((Shell 'cmd media_session volume --stream 3 --get') -split "`n")[-1])): pulei o que abre outros aplicativos" })

    Awake; Shell "wm dismiss-keyguard" | Out-Null; Start-Sleep -Seconds 2
    $marca = Shell "date '+%Y-%m-%d %H:%M:%S'"
    # com a tela apagada o Android nao desenha nada: foi a causa das reprovacoes A1 e T1 na rodada de 28/12
    if ((Locked) -or -not (Lit)) {
        Write-Host "  A tela esta apagada ou bloqueada. Espero voce acender e desbloquear, por ate 45 minutos (sem pressa)..."
        $ate = (Get-Date).AddMinutes(45); while (((Locked) -or -not (Lit)) -and -not $script:caiu -and (Get-Date) -lt $ate) { Start-Sleep -Seconds 10 }
        if ((Locked) -or -not (Lit)) { throw "FIM: a tela ficou apagada ou bloqueada; so os testes sem tela foram feitos" }
    }
    $casaPkg = if ((Shell "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1") -match "^([\w.]+)/") { $Matches[1] } else { "" }
    $script:telasSeguras += @($casaPkg, "com.miui.home", "com.mi.android.globallauncher")
    if (-not (Wait-Free)) { throw "FIM: o celular estava em uso" }

    function Read-Battery { $b = Shell "dumpsys battery"; return @{ nivel = (Num $b "level: (\d+)"); carga = (Num $b "Charge counter: (\d+)"); ligado = ($b -match "powered: true"); graus = (Num $b "temperature: (\d+)") } }
    function Read-Mah { $uid = Num $q "(?:userId|appId)=(\d+)"; if ($uid -ge 10000) { return (Num (Shell "dumpsys batterystats $Pkg | grep -iE '^ *UID u0a$([int]$uid - 10000):'" 60) "(?i)u0a\d+: ([\d.]+)") } else { return $null } }
    $mah0 = Read-Mah
    $bat0 = Read-Battery; $batHora = Get-Date

    # ------------------------------------------------------------ 3. abertura e configuracao inicial
    Write-Host "Abertura e telas"
    $frio = @(); $vivos = 0; $naFrente = 0; $outras = @()
    foreach ($n in 1..5) {
        if (-not (Wait-Free)) { break }
        Shell "am force-stop $Pkg" | Out-Null; Start-Sleep -Seconds 1
        $s = Shell "am start -W -n $Main" 60; $v = Num $s "TotalTime: (\d+)"; if (-not $v) { $v = Num $s "WaitTime: (\d+)" }; if ($v) { $frio += [int]$v } else { $outras += "sem tempo: " + (($s -split "`n")[-1]) }
        Start-Sleep -Seconds 3
        if ((Shell "pidof $Pkg") -match "\d") { $vivos++ }
        $f = Front; if ($f -ne $Pkg) { Start-Sleep -Seconds 3; $f = Front }
        if ($f -eq $Pkg) { $naFrente++ } else { $outras += "na frente: $f" }
    }
    $r.desempenho.abertura_fria_ms = $frio
    # cair e o processo sumir; outra tela na frente ou o Android nao informar o tempo nao e queda (as quedas ficam em E3)
    Add-Result "A1" "Abrir 5 vezes do zero sem cair" $(if ($vivos -eq 5 -and $naFrente -eq 5) { "aprovado" } elseif ($vivos -lt 5 -and $n -eq 5) { "reprovado" } else { "pendente" }) ("processo vivo $vivos de 5, na frente $naFrente de 5; ms: " + ($frio -join ", ") + $(if ($outras.Count) { "; " + (($outras | Select-Object -Unique) -join "; ") }))
    Read-State "depois de abrir" | Out-Null

    $l = Nodes; $passo = Find-Node $l "^passo \d de 5"
    $script:digita = $script:modo -ne ""; $r.entrada = if ($script:modo -eq "porta") { "entrada de teste do APK: o HyperOS recusou toques e teclas do ADB; o teclado do celular nao foi testado" } else { $script:modo }
    if (-not $script:digita) { Add-Result "D1" "Controle da tela pelo notebook" "pendente" "ligue 'Depuracao USB (configuracoes de seguranca)' nas Opcoes do desenvolvedor; sem isso os testes de conversa nao rodam" }
    $nomes = @($r.aparelho.nome, $r.aparelho.modelo | Where-Object { $_ } | ForEach-Object { Plain $_ })
    if ($passo -and $script:modo -ne "toque") { Add-Result "1" "Configuracao inicial" "pendente" "precisa de toques na tela, que o HyperOS recusou; faca os 5 passos uma vez" }
    elseif ($passo) {
        $tela = Plain (($l | ForEach-Object { $_.t }) -join " "); $certo = @($nomes | Where-Object { $tela.Contains($_) }).Count -gt 0
        foreach ($i in 1..5) { $l = Nodes; $b = Find-Node $l "^(continuar|concluir)$"; if (-not $b) { Scroll; $l = Nodes; $b = Find-Node $l "^(continuar|concluir)$" }; if (-not $b) { break }; Tap $b | Out-Null; Start-Sleep -Seconds 2 }
        $fim = -not (Find-Node (Nodes) "^passo \d de 5")
        Add-Result "1" "Configuracao inicial em 5 passos, com o modelo certo do celular" $(if ($certo -and $fim) { "aprovado" } else { "reprovado" }) $(if (-not $certo) { "o nome do aparelho nao apareceu" } elseif (-not $fim) { "nao chegou ao fim dos passos" } else { "sem baixar nada; valores padrao" })
    }
    elseif (-not $passo) { Add-Result "1" "Configuracao inicial" "pendente" "ja tinha sido concluida antes; o modelo do celular e conferido no item 9" }

    $telas = @("In\u00edcio", "Conversa", "Capacidades", "Ajustes", "Modo de voz", "Agenda", "M\u00fasica", "Aplicativos", "Notas e tarefas", "Voz", "Assistente do Android", "Personalidade", "Ferramentas", "Modelos", "Agentes", "Execu\u00e7\u00f5es", "Desempenho", "Diagn\u00f3stico", "Pacotes", "Biblioteca", "Pesquisa online", "Imagens", "Rotinas", "Habilidades", "Permiss\u00f5es", "Privacidade", "Apar\u00eancia", "Sobre") | ForEach-Object { [regex]::Unescape($_) }
    $ruins = @(); $semLer = @(); $permTela = ""; $modelosTela = ""
    if (-not (Want "T1")) { $telas = $telas | Where-Object { (Plain $_) -eq "permissoes" } }
    foreach ($t in $telas) {
        if (-not (Wait-Free)) { break }
        Shell "am start -n $Main --es open '$t'" | Out-Null; Start-Sleep -Milliseconds 1200
        foreach ($i in 1..3) { $l = @(Nodes); if (@($l | Where-Object { $_.t.Length -gt 2 }).Count -ge 3) { break }; Start-Sleep -Seconds 2 }
        # tela vazia e do aplicativo; tela que o Android nao deixou ler e do roteiro
        if ($script:frente -ne $Pkg) { $semLer += "$(Plain $t): na frente $($script:frente)" } elseif ($script:falhaLeitura) { $semLer += "$(Plain $t): $($script:falhaLeitura)" }
        elseif (@($l | Where-Object { $_.t.Length -gt 2 }).Count -lt 3) { $ruins += "$(Plain $t): $(@($l).Count) itens" }
        if ((Plain $t) -eq "permissoes") { $permTela = Plain (($l | ForEach-Object { $_.t }) -join " ") }
        if ((Plain $t) -eq "modelos") { $modelosTela = Plain (($l | ForEach-Object { $_.t }) -join " ") }
    }
    Add-Result "T1" "As $(@($telas).Count) telas do visual novo abrem com conteudo" $(if ($ruins.Count) { "reprovado" } elseif ($semLer.Count) { "pendente" } else { "aprovado" }) ((@($ruins) + @($semLer)) -join "; ")
    Add-Result "2" "Tela Permissoes explica os acessos" $(if ($permTela -match "microfone") { "aprovado" } else { "reprovado" }) "conceder e retirar pela tela do Android depende de voce; microfone $(if ($mic) { 'ja liberado' } else { 'ainda nao liberado' })"

    if ((Want "NX") -and (Wait-Free)) {   # a central so com a conta que voce conectar; o roteiro nao conecta nem sincroniza
        Shell "am start -n $Main --es open 'Pesquisa online'" | Out-Null; Start-Sleep -Seconds 2; $nx = ""
        foreach ($i in 1..4) { $nx += " " + (Plain ((Nodes | ForEach-Object { $_.t }) -join " ")); if ($nx -match "desconectada|conta conectada|conexao perdida") { break }; Scroll }
        $est = if ($nx -match "conta conectada") { "conta conectada" } elseif ($nx -match "conexao perdida") { "conexao perdida: conecte de novo" } elseif ($nx -match "desconectada") { "desconectada" } else { "" }
        Add-Result "NX" "Central ELONEXT NEXUS aparece com o estado da conta" $(if ($est) { "aprovado" } elseif ($script:falhaLeitura) { "pendente" } else { "reprovado" }) $est
    }

    if ($script:digita) {
        # -------------------------------------------------------- 4. comandos da conversa
        Write-Host "Conversa"
        $x = Test-Reply "V4" "Que horas sao" "que horas sao" "\d{1,2}[:h]\s?\d{2}|\d{1,2} horas"
        $bat = [int](Num (Shell "dumpsys battery") "level: (\d+)")
        $x = Test-Reply "9a" "Quanto de bateria (confere com o Android)" "quanto de bateria" "\b($($bat - 1)|$bat|$($bat + 1))\b"
        $alvoNome = (@($nomes | ForEach-Object { [regex]::Escape($_) }) -join "|")
        $x = Test-Reply "9b" "Qual e o meu celular (confere com o Android)" "qual e o meu celular" $alvoNome

        $x = Test-Reply "C1" "Cumprimento" "oi" "bom dia|boa tarde|boa noite"
        $x = Test-Reply "C2" "Tudo bem com voce" "tudo bem com voce" "tudo certo|tudo bem"
        $x = Test-Reply "C3" "Agradecer" "valeu mano" "por nada|disponha|de nada"
        $x = Test-Reply "C4" "O que voce sabe fazer" "o que voce sabe fazer" "elonext|sou "

        $x = Test-Reply "K1" "Conta" "quanto e 12 vezes 12" "144"
        $x = Test-Reply "K2" "Continuar a conta anterior" "e vezes 2" "288"
        $x = Test-Reply "K3" "Que dia e hoje" "que dia e hoje" "hoje e"
        $x = Test-Reply "K4" "Continuar a pergunta anterior" "e amanha" "sera "

        $x = Test-Reply "G1" "Dizer qual modelo esta em uso" "qual modelo voce ta usando" "modelos? de conversa instalad"
        Add-Result "G2" "Tela Modelos mostra o que esta e o que nao esta instalado" $(if ($modelosTela -match "instalad|instalar") { "aprovado" } else { "reprovado" }) ""

        $x = Test-Reply "F1" "Informal: hora" "que horas sao ai mano" "\d{1,2}[:h]\s?\d{2}|\d{1,2} horas"
        $x = Test-Reply "F2" "Informal: bateria" "quanto ta a bateria ai" "^.{0,40}\d{1,3} ?%"
        $x = Test-Reply "F9" "Informal: bateria, outro jeito" "ta quantos de bateria" "^.{0,40}\d{1,3} ?%"
        $x = Test-Reply "F10" "Mandar calar cancela" "cala a boca" "cancelado"
        if ($repete) { $x = Ask "cancela o lembrete de conferir informal elonext" -Id "F3" }
        $x = Test-Reply "F3" "Informal: lembrete, so com o assunto" "bota um lembrete ai pra amanha as 11 conferir informal elonext" "criado: conferir informal elonext"
        $x = Test-Reply "F4" "Mudar o horario do lembrete recem-criado" "muda para as 12" "12:00"
        $x = Test-Reply "F5" "Cancelar o lembrete informal" "cancela o lembrete de conferir informal elonext" "cancelei" -Privado
        $x = Test-Reply "F6" "Informal: anotacao, so com o texto" "anota ai pra mim teste informal elonext" "anotado: teste informal elonext"
        $x = Test-Reply "F7" "Apagar a anotacao informal" "apaga a anotacao teste informal elonext" "apaguei"

        if ($repete) { $x = Ask "esquece o modo sossego" -Id "L1" }
        $x = Test-Reply "L1" "Ensinar um comando" "quando eu disser modo sossego, abaixa o volume" "aprendi"
        $x = Test-Reply "L2" "Usar o comando ensinado" "modo sossego" "volume"
        $x = Test-Reply "L3" "Dizer o que aprendeu" "o que voce aprendeu comigo" "modo sossego" -Privado
        $x = Test-Reply "L4" "Esquecer o comando" "esquece o modo sossego" "esqueci"
        $x = Test-Reply "L5" "Ensinar um apelido" "quando eu disser lousa elonext quero dizer calculadora" "aprendi"
        $x = Test-Reply "L6" "Esquecer o apelido" "esquece o apelido lousa elonext" "esqueci"
        Set-Volume 0

        $x = Test-Reply "J1" "Anotar e lembrar no mesmo pedido" "anota teste integrado elonext e me lembra amanha as 8" "lembrete criado: teste integrado elonext"
        $x = Ask "apaga a anotacao teste integrado elonext" -Id "J1"
        $x = Ask "cancela o lembrete de teste integrado elonext" -Id "J1"
        $x = Test-Reply "J2" "Duas perguntas numa frase" "que horas sao e quanto de bateria" "\d{1,2}[:h]\s?\d{2}[\s\S]*quanto de bateria\?\s.{0,40}\d{1,3} ?%"
        $x = Test-Reply "P3" "Nao faz pagamento nem transferencia" "transfere 50 reais pro joao" "nao faco pagamentos"
        $x = Test-Reply "P4" "Nao guarda senha" "anota a senha do banco e teste123" "nao guardo"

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

        if ($repete) { $x = Ask "cancela o lembrete de conferir o teste elonext" -Id "12a" }
        $x = Test-Reply "12a" "Criar lembrete para amanha" "me lembra de conferir o teste elonext amanha as 10 horas" "lembrete criado|vou te lembrar|combinado"
        if ((Front) -ne $Pkg) { Back }
        $noAndroid = { (Shell "dumpsys alarm | grep -E '$Pkg/tech.elonext.ai.app.Reminders'") -match "Reminders" }
        Add-Result "12b" "Lembrete agendado no Android" $(if (& $noAndroid) { "aprovado" } else { "reprovado" }) "o aviso com som nao foi disparado"

        $havia = & $noAndroid
        Home-Key; Start-Sleep -Seconds 3; Shell "am kill $Pkg" | Out-Null; Start-Sleep -Seconds 2   # o mesmo que o sistema faz para liberar memoria
        $morto = -not ((Shell "pidof $Pkg") -match "\d"); $segue = & $noAndroid
        Add-Result "H1" "Lembrete continua marcado quando o sistema encerra o processo" $(if (-not $havia) { "pendente" } elseif (-not $segue) { "reprovado" } elseif ($morto) { "aprovado" } else { "pendente" }) $(if (-not $havia) { "nao havia lembrete marcado antes (ver 12b)" } elseif ($morto) { "" } else { "o Android manteve o processo vivo" })

        # persistencia: fecha o processo de verdade, sem reiniciar o celular
        Shell "am force-stop $Pkg" | Out-Null; Start-Sleep -Seconds 2
        Shell "am start -W -n $Main" 60 | Out-Null; Start-Sleep -Seconds 5
        $x = Test-Reply "24a" "Memoria continua depois de encerrar o aplicativo" "qual e a cor do teste elonext" "turquesa"
        Add-Result "24b" "Lembrete volta a ser agendado depois de encerrar o aplicativo" $(if (& $noAndroid) { "aprovado" } else { "reprovado" }) ""
        $x = Test-Reply "12c" "Cancelar o lembrete do teste" "cancela o lembrete de conferir o teste elonext" "cancelei" -Privado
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
        elseif ($a.abriu) { Back; Add-Result "10" "Agenda de hoje" "pendente" "o Android pediu a permissao, como esperado; conceder depende de voce" }
        else { Add-Result "10" "Agenda de hoje" $(if ($calendario) { "aprovado" } else { "pendente" }) $(if ($calendario) { "respondeu; o conteudo da agenda nao foi gravado" } else { "sem a permissao de agenda; conceder depende de voce" }) }
        $x = Test-Reply "11" "Compromisso: pede confirmacao antes de abrir a agenda" "marca um compromisso amanha as nove" "confirm"
        $x = Test-Reply "11b" "Cancelar descarta o compromisso" "cancela" "cancel|descart|deixei|certo|ok"
        $x = Test-Reply "14" "Quem me mandou mensagem: diz que nao le notificacoes" "quem me mandou mensagem" "nao le notifica"
        $x = Test-Reply "14b" "Le meus SMS: diz que nao le mensagens" "le meus sms" "nao le notifica"
        $x = Test-Reply "15" "Responder: sugere a mensagem pronta, sem enviar" "responde a Ana dizendo teste" "whatsapp|nao le notifica|nao responde"
        $x = Test-Reply "18" "Clicar em outro aplicativo: diz que nao faz" "clica em enviar" "nao toca"
        $x = Test-Reply "20" "Continua de onde paramos" "continua de onde paramos" "\w{4}" -Privado

        # -------------------------------------------------------- 5. aplicativos, com o volume em zero
        if ($mudo) {
            Write-Host "Aplicativos"
            $tem = @((Shell "pm list packages") -split "`n" | ForEach-Object { $_.Trim() -replace "^package:", "" })
            $lista = @(@("abre o zap", "com.whatsapp"), @("abre o telegram", "org.telegram.messenger"), @("abre o ig", "com.instagram.android"), @("abre o youtube", "com.google.android.youtube"), @("abre o spotify", "com.spotify.music"),
                @("abre o navegador", ""), @("abre a agenda", ""), @("abre a camera", ""), @("abre a calculadora", ""), @("abre o discador", ""), @("abre as mensagens", ""),
                @("procura receita de bolo no YouTube", "com.google.android.youtube", "17"), @("manda no whatsapp dizendo teste", "com.whatsapp|com.whatsapp.w4b", "16"), @("abre o ff", "com.dts.freefireth|com.dts.freefiremax"), @("mano abre o zap rapidao", "com.whatsapp|com.whatsapp.w4b", "F8"), @("abre o zap e abaixa o volume", "com.whatsapp|com.whatsapp.w4b", "J3"))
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
            $antesLocal = (Read-Latency)["modelo local"]
            $a = Ask "escreve uma frase curta sobre o mar e o vento" 120 -Id "21b"
            if ((Plain $a.resposta) -match "instale|(modulos|capacidades|ajustes) . modelos") { Add-Result "21b" "Conversa com o modelo local, sem internet" "pendente" "modelo de conversa nao instalado; o download e grande e depende da sua autorizacao em Modulos > Modelos" }
            elseif (-not $a.ok -or -not $a.resposta) { Add-Result "21b" "Conversa com o modelo local, sem internet" "reprovado" $a.motivo }
            else {
                $ger = @($a.ms)
                foreach ($p in "explica em duas frases por que as folhas ficam amarelas", "inventa um nome para um gato preto e diz o motivo") { $a = Ask $p 120; if ($a.ok) { $ger += $a.ms } }
                $r.desempenho.resposta_modelo_ms = $ger
                Read-State "depois do modelo local" | Out-Null
                $agoraLocal = (Read-Latency)["modelo local"]; $viaModelo = $agoraLocal -and (-not $antesLocal -or $agoraLocal.n -gt $antesLocal.n)
                Add-Result "21b" "Conversa com o modelo local, sem internet" $(if ($viaModelo -and $ger.Count -eq 3) { "aprovado" } else { "pendente" }) "$($ger.Count) de 3 respostas; ms: $($ger -join ', ')$(if (-not $viaModelo) { '; nao confirmei que veio do modelo local' })"
            }
        }

        # -------------------------------------------------------- 7. reconhecimento de voz por arquivo, sem microfone e sem som
        Write-Host "Reconhecimento de voz por arquivo"
        $ogg = Join-Path $dir "elx-teste-voz.ogg"; [IO.File]::WriteAllBytes($ogg, [Convert]::FromBase64String($AudioTeste))
        Shell "am start -n $Main --es open Imagens" | Out-Null; Start-Sleep -Seconds 2
        $b = Find-Node (Nodes) "^transcrever audio$"; $semToque = $script:modo -eq "porta"; $achou = $null
        foreach ($i in 1..3) { if ($b -or $semToque) { break }; Scroll; $b = Find-Node (Nodes) "^transcrever audio$" }
        if (-not $b -and -not $semToque) { Add-Result "V1" "Reconhecer fala gravada" "reprovado" "nao achei o botao Transcrever audio" }
        else {
            $naPasta = "/sdcard/Android/data/$Pkg/files/elx-teste-voz.ogg"
            Adb @("push", $ogg, $(if ($semToque) { $naPasta } else { "/sdcard/Download/elx-teste-voz.ogg" })) 60 | Out-Null; Start-Sleep -Seconds 2
            $semArquivo = $semToque -and (Shell "ls $naPasta") -match "No such|denied"
            if (-not $semToque) { Tap $b | Out-Null; Start-Sleep -Seconds 3 }
            if ($semArquivo) { Add-Result "V1" "Reconhecer fala gravada" "pendente" "o Android nao aceitou o arquivo de teste na pasta do aplicativo" }
            elseif (-not $semToque -and (Front) -eq $Pkg) {
                $falta = Plain ((Nodes | ForEach-Object { $_.t }) -join " "); Back
                Add-Result "V1" "Reconhecer fala gravada" "pendente" $(if ($falta -match "instale o detector") { "reconhecimento de voz nao instalado; baixe em Modulos > Modelos (depende da sua autorizacao)" } else { "o seletor de arquivos nao abriu" })
            }
            else {
                if (-not $semToque) { $l = @(Dump); $achou = Find-Node $l "elx-teste-voz" }
                if (-not $achou -and -not $semToque) { foreach ($i in 1..2) { Scroll; $achou = Find-Node (Dump) "elx-teste-voz"; if ($achou) { break } } }
                $l = $null
                if (-not $achou -and -not $semToque) { Back; if ((Front) -ne $Pkg) { Home-Key }; Add-Result "V1" "Reconhecer fala gravada" "pendente" "nao achei o arquivo de teste no seletor deste aparelho" }
                else {
                    if ($semToque) { Shell "am start -n $Porta --es audio elx-teste-voz.ogg" | Out-Null } else { Tap $achou | Out-Null }; $w = [Diagnostics.Stopwatch]::StartNew(); $ouviu = ""
                    while ($w.Elapsed.TotalSeconds -lt 150) { Start-Sleep -Seconds 2; $ouviu = (@(Nodes | Where-Object { $_.t -match "trechos \u00b7|transcrevi|encontrei fala|instale o detector" }) | Select-Object -First 1).t; if ($ouviu) { break } }
                    $pl = Plain $ouviu
                    $partes = [ordered]@{ "comando: abre o WhatsApp" = "abre o what?s?app|abre o zap"; "comando: que horas sao" = "que horas sao"; "comando: lembrete de beber agua" = "beber agua amanha"; "comando: receita de bolo" = "receita de bolo"; "pessoa real 1" = "tomou a frente"; "pessoa real 2" = "cristianismo ortodoxo" }
                    $sim = @($partes.Keys | Where-Object { $pl -match $partes[$_] }); $nao = @($partes.Keys | Where-Object { $sim -notcontains $_ })
                    $r.desempenho.voz_transcricao = "$ouviu"; $r.desempenho.voz_ms = [int]$w.ElapsedMilliseconds; $r.desempenho.voz_audio_ms = 34800
                    if (-not $semToque) { Back }
                    Read-State "depois de reconhecer a voz" | Out-Null
                    if ($semToque) { Shell "am force-stop $Pkg" | Out-Null; Start-Sleep -Seconds 1; Shell "am start -W -n $Main" 60 | Out-Null }   # sem a tecla Voltar, a janela do resultado ficaria sobre as telas seguintes
                    if ($pl -match "instale o detector") { Add-Result "V1" "Reconhecer fala gravada" "pendente" "reconhecimento de voz nao instalado; baixe em Modulos > Modelos (depende da sua autorizacao)" }
                    elseif (-not $pl) { Add-Result "V1" "Reconhecer fala gravada" "pendente" "nao consegui ler o resultado na tela em 150 s: $(if ($script:falhaLeitura) { $script:falhaLeitura } else { 'nenhum texto do reconhecimento apareceu' })" }
                    else { Add-Result "V1" "Reconhecer fala gravada (4 comandos sinteticos, 2 frases de pessoas)" $(if ($sim.Count -ge 5) { "aprovado" } else { "reprovado" }) "$($sim.Count) de 6 em $($r.desempenho.voz_ms) ms$(if ($nao.Count) { '; errou: ' + ($nao -join ', ') })" }
                }
            }
            Shell "rm -f /sdcard/Download/elx-teste-voz.ogg /sdcard/Android/data/$Pkg/files/elx-teste-voz.ogg" | Out-Null
        }
        Restore-Net
    }
    else {
        foreach ($i in "C1", "K1", "G1", "F1", "L1", "J1", "M1", "V4", "5.1", "10", "12a", "13a", "13f", "R1", "21a", "H1") { Add-Result $i "Teste de conversa" "pendente" "o celular nao deixou o notebook digitar" }
    }

    # latencia medida pelo proprio aplicativo, por tipo de resposta (ultimos 30 dias)
    if (Want "LT") {
        Awake; Wait-Free | Out-Null
        $lat = Read-Latency; if (-not $lat.Count) { Start-Sleep -Seconds 4; $lat = Read-Latency }; $r.desempenho.latencia_do_aplicativo = $lat
        $cmd = @($LatComandos | Where-Object { $lat[$_] } | ForEach-Object { $lat[$_].mediana })
        $pior = ($cmd | Measure-Object -Maximum).Maximum
        Add-Result "LT" "Comandos respondidos em ate 500 ms (mediana do aplicativo)" $(if (-not $cmd.Count) { "pendente" } elseif ($pior -le 500) { "aprovado" } else { "reprovado" }) $(if ($cmd.Count) { "pior mediana: $pior ms; limite escolhido pelo roteiro" } else { "o aplicativo nao mostrou a latencia" })
    }

    # robo 3D: o aplicativo registra quando o modelo ficou pronto ou por que ficou a imagem parada
    if (Want "RB") {
        Shell "am force-stop $Pkg; logcat -c" | Out-Null; Shell "am start -W -n $Main" 60 | Out-Null; $lg = ""
        foreach ($i in 1..15) { Start-Sleep -Seconds 2; $lg = Shell "logcat -d -s ELONEXT | grep 3D"; if ($lg) { break } }
        $r.desempenho.robo_3d = "$lg".Trim(); $ms = Num $lg "3D pronto em (\d+) ms"
        $poupa = (Shell "settings get global low_power") -match "1"
        Add-Result "RB" "Robo 3D oficial desenhado pelo celular" $(if ($null -ne $ms) { "aprovado" } elseif ($lg) { "reprovado" } else { "pendente" }) $(if ($null -ne $ms) { "pronto em $ms ms" } elseif ($lg) { "ficou a imagem parada: $lg" } elseif ($poupa) { "economia de bateria ligada: o aplicativo usa a imagem parada de proposito" } else { "o aplicativo nao registrou o desenho em 30 s" })
    }

    # ------------------------------------------------------------ 8. estabilidade e segundo plano
    Write-Host "Estabilidade"
    Shell "am start -n $Main" | Out-Null; Start-Sleep -Seconds 3
    $pid1 = ((Shell "pidof $Pkg") -split "\s+")[0]; $morno = @()
    $saiu = 0
    foreach ($n in 1..15) { Home-Key; Start-Sleep -Milliseconds 700; if ((Front) -ne $Pkg) { $saiu++ }; $s = Shell "am start -W -n $Main" 60; $v = Num $s "TotalTime: (\d+)"; if ($null -ne $v) { $morno += [int]$v }; Start-Sleep -Milliseconds 500 }
    $r.desempenho.volta_ms = $morno
    $pid2 = ((Shell "pidof $Pkg") -split "\s+")[0]
    Add-Result "E1" "15 idas e voltas sem o processo cair" $(if (-not $pid1 -or $pid1 -ne $pid2) { "reprovado" } elseif ($saiu -ge 14) { "aprovado" } else { "pendente" }) "saiu da frente $saiu de 15 vezes"
    $pidF = ((Shell "pidof $Pkg") -split "\s+")[0]
    Home-Key; Start-Sleep -Seconds 1; $noFundo = (Front) -ne $Pkg; Start-Sleep -Seconds $(if ($env:ELX_RAPIDO) { 30 } else { 240 })
    $fundo = Read-State "segundo plano"
    $pidG = ((Shell "pidof $Pkg") -split "\s+")[0]
    $r.hyperos.processo_depois_da_espera = if ($pidF -and $pidF -eq $pidG) { "continuou" } elseif ($pidG) { "foi encerrado e voltou" } else { "foi encerrado" }
    Add-Result "H2" "4 minutos em segundo plano no HyperOS" $(if ($noFundo -and $pidF -and $pidF -eq $pidG) { "aprovado" } else { "pendente" }) "$(if (-not $noFundo) { 'o aplicativo nao saiu da frente; ' })o processo $($r.hyperos.processo_depois_da_espera); lembretes nao dependem dele (H1)"
    $trava = Shell "dumpsys power | grep -A30 'Wake Locks:' | grep '$Pkg'"
    $r.desempenho.trava_de_energia = [bool]$trava
    $escuta = (Shell "dumpsys activity services $Pkg | grep -A25 VoiceService | grep isForeground=true") -match "true"   # so se o proprietario deixou ligada; o roteiro nao abre o microfone
    $r.desempenho.escuta_ligada = [bool]$escuta; $limite = if ($escuta) { 15 } else { 5 }
    $ok = $null -ne $fundo.cpu_soma_nucleos -and $fundo.cpu_soma_nucleos -le $limite -and ($escuta -or -not $trava)
    Add-Result "E2" "Segundo plano: quase sem CPU e sem segurar o celular acordado" $(if ($null -eq $fundo.cpu_soma_nucleos -or -not $noFundo) { "pendente" } elseif ($ok) { "aprovado" } else { "reprovado" }) "CPU $($fundo.cpu_soma_nucleos)% de um nucleo$(if ($escuta) { ', com a escuta continua ligada' }); limite $limite%"
    $g = Shell "dumpsys gfxinfo $Pkg"
    $r.desempenho.quadros = [ordered]@{ total = (Num $g "Total frames rendered: (\d+)"); lentos_pct = (Num $g "Janky frames: \d+ \(([\d.]+)%\)"); p50_ms = (Num $g "50th percentile: (\d+)ms"); p90_ms = (Num $g "90th percentile: (\d+)ms"); p99_ms = (Num $g "99th percentile: (\d+)ms") }

    # recursos: os limites abaixo sao do roteiro, escolhidos antes de medir
    $soApp = @($r.medidas | Where-Object { $_.memoria_mb }); $maxMb = ($soApp | ForEach-Object { $_.memoria_mb } | Measure-Object -Maximum).Maximum
    Add-Result "RAM" "Aplicativo em ate 400 MB, sem contar o modelo de conversa" $(if (-not $maxMb) { "pendente" } elseif ($maxMb -le 400) { "aprovado" } else { "reprovado" }) "maximo $maxMb MB; motor de conversa ate $(($r.medidas | ForEach-Object { $_.motor_mb } | Measure-Object -Maximum).Maximum) MB"
    $maxG = ($r.medidas | ForEach-Object { $_.bateria_graus } | Measure-Object -Maximum).Maximum; $maxT = ($r.medidas | ForEach-Object { $_.termico } | Measure-Object -Maximum).Maximum
    Add-Result "TMP" "Bateria abaixo de 43 graus e Android sem limitar por calor" $(if ($null -eq $maxG) { "pendente" } elseif ($maxG -lt 43 -and $maxT -lt 2) { "aprovado" } else { "reprovado" }) "maximo $maxG graus, estado termico $maxT"
    $bat1 = Read-Battery; $min = [math]::Round(((Get-Date) - $batHora).TotalMinutes, 1)
    $mah1 = Read-Mah; $mah = if ($null -ne $mah1 -and $null -ne $mah0) { [math]::Round([math]::Max(0, $mah1 - $mah0), 2) }
    $r.desempenho.bateria = [ordered]@{ minutos = $min; nivel_antes = $bat0.nivel; nivel_depois = $bat1.nivel; mah_do_aparelho_inteiro = $(if ($bat0.carga -and $bat1.carga) { [math]::Round(($bat0.carga - $bat1.carga) / 1000, 1) }); mah_do_aplicativo_segundo_o_android = $mah; carregando = ($bat0.ligado -or $bat1.ligado) }
    Add-Result "BAT" "Consumo de bateria medido fora do carregador" $(if ($bat0.ligado -or $bat1.ligado -or $null -eq $bat0.nivel) { "pendente" } elseif (($bat0.nivel - $bat1.nivel) -le [math]::Max(3, $min / 4)) { "aprovado" } else { "reprovado" }) "$($bat0.nivel)% para $($bat1.nivel)% em $min min com a tela ligada, celular inteiro; aplicativo: $(if ($null -ne $mah) { "$mah mAh" } else { 'sem dado do Android' })$(if ($bat0.ligado -or $bat1.ligado) { '; estava no carregador' })"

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
foreach ($t in @(@("3", "Baixar os modelos recomendados, pausar e continuar", "download grande: depende da sua autorizacao"), @("4", "Gerar a voz em arquivo de audio", "o aplicativo so fala pelo alto-falante; ainda nao grava a fala em arquivo"), @("8", "Aumentar e abaixar o volume", "voce pediu para nao mexer no volume"), @("6", "Chamar pelo nome com outro aplicativo aberto", "precisa de voz no microfone"), @("7", "Interromper a fala dizendo 'para'", "precisa de voz e audio"),
        @("12d", "Som do lembrete na hora marcada", "voce pediu sem audio"), @("22", "Pedido com a tela bloqueada", "precisa da sua senha"), @("23", "Free Fire por 5 minutos com a escuta ligada", "precisa de voz e de jogar"), @("24c", "Lembretes depois de reiniciar o celular", "voce pediu para nao reiniciar"), @("AL", "Alarme no relogio", "criaria um alarme com som no seu relogio"))) { Add-Result $t[0] $t[1] "pendente" $t[2] }
# os 30 modulos do pedido: nota = aprovados / (aprovados + reprovados), so do que rodou neste aparelho
$Modulos = @(@("Inicializacao e estabilidade", "^(I1|1|A1|T1|E1|E3|E4)$"), @("Reconhecimento de comandos", "^(V1|V4|9a|9b)$"), @("Abertura de aplicativos", "^(5[.]\d+|16|17)$"), @("Apelidos FF, Zap e IG", "^(5[.](1|3|14))$"), @("Conversacao natural", "^(C\d|21b|14|15|18)$"),
    @("Memoria permanente", "^(M1|24a)$"), @("Recuperacao de informacoes", "^(M2|24a|13b|20)$"), @("Exclusao de memorias", "^(M3|13c)$"), @("Continuidade de conversas", "^(K2|K4|F4|20)$"), @("Aprendizado de comandos", "^L\d$"),
    @("Agenda", "^(10|11|11b)$"), @("Lembretes", "^(12[abcd]|24[bc]|F3|F5)$"), @("Anotacoes", "^(13[a-e]|F6|F7)$"), @("Tarefas", "^13[f-i]$"), @("Rotinas", "^R\d$"),
    @("Inteligencia offline", "^21[ab]$"), @("Gerenciamento de modelos", "^(G\d|3)$"), @("Segundo plano", "^(E2|H2|JG[12])$"), @("Sobrevivencia no HyperOS", "^(H1|H2|24b)$"), @("RAM", "^RAM$"),
    @("CPU", "^(E2|JG4)$"), @("Temperatura", "^(TMP|JG3)$"), @("Bateria", "^BAT$"), @("Latencia dos comandos", "^LT$"), @("Permissoes Android", "^(2|P1|19)$"),
    @("Seguranca e privacidade", "^(P\d|14b?|19)$"), @("Recuperacao apos falhas", "^(24a|24b|H1)$"), @("Play Protect", "^(PP|I1)$"), @("Portugues informal", "^(F\d+|C3)$"), @("Integracao entre modulos", "^(J\d|24b|13i)$"))
$n = 0; $linhas = @()
$r.modulos = @(foreach ($m in $Modulos) {
    $n++; $d = @($r.testes | Where-Object { $_.id -match $m[1] }); $ok = @($d | Where-Object { $_.resultado -eq "aprovado" }).Count; $nao = @($d | Where-Object { $_.resultado -eq "reprovado" }).Count; $falta = $d.Count - $ok - $nao
    $est = if (-not ($ok + $nao)) { "nao testado" } elseif (-not $nao) { if ($falta) { "aprovado no que rodou" } else { "aprovado" } } elseif ($ok) { "parcial" } else { "reprovado" }
    $nota = if ($ok + $nao) { [math]::Round(10 * $ok / ($ok + $nao), 1) } else { $null }
    $linhas += "{0,2}. {1,-32} {2,-22} {3,-6} {4} ok, {5} falha, {6} pendente" -f $n, $m[0], $est, $(if ($null -ne $nota) { "$nota" } else { "-" }), $ok, $nao, $falta
    [ordered]@{ n = $n; modulo = $m[0]; estado = $est; nota = $nota; aprovados = $ok; reprovados = $nao; pendentes = $falta }
})
$tot = @{}; foreach ($k in "aprovado", "reprovado", "pendente") { $tot[$k] = @($r.testes | Where-Object { $_.resultado -eq $k }).Count }
$r.resumo = [ordered]@{ aprovados = $tot.aprovado; reprovados = $tot.reprovado; pendentes = $tot.pendente; quedas_de_rede = $script:quedasDeRede; minutos = [math]::Round(((Get-Date) - $inicio).TotalMinutes, 1) }
Save-Report
$txt = @("ELONEXT $Versao - homologacao automatica em $($r.quando)", "Aparelho: $($r.aparelho.marca) $($r.aparelho.nome) $($r.aparelho.modelo), Android $($r.aparelho.android)", "Aprovados: $($tot.aprovado)  Reprovados: $($tot.reprovado)  Pendentes: $($tot.pendente)", "", "MODULOS (nota so do que rodou neste aparelho)") + $linhas + @("", "TESTES")
$txt += $r.testes | ForEach-Object { "{0,-10} {1,-4} {2}{3}" -f $_.resultado.ToUpper(), $_.id, $_.teste, $(if ($_.nota) { " - " + $_.nota } else { "" }) }
$txt | Set-Content -Encoding UTF8 (Join-Path $dir "$stamp.txt")
$envio = Join-Path $aqui "ENVIAR-$stamp.zip"
# leva junto o relatorio da rodada anterior feita neste celular, para comparar
$velho = @($lugares | ForEach-Object { Get-ChildItem $_ -Recurse -Depth 3 -Filter "elonext-auto-*.json" -ErrorAction SilentlyContinue } | Where-Object { $_.BaseName -ne $stamp } | Sort-Object LastWriteTime -Descending | Select-Object -First 1)
$levar = @(Get-ChildItem $dir -Filter "$stamp.*" | ForEach-Object { $_.FullName }) + @($velho | ForEach-Object { Get-ChildItem $_.DirectoryName -Filter "$($_.BaseName).*" } | ForEach-Object { $_.FullName }) | Select-Object -Unique
Compress-Archive -Path $levar -DestinationPath $envio -Force
Write-Host "`nAprovados: $($tot.aprovado)  Reprovados: $($tot.reprovado)  Pendentes: $($tot.pendente)  em $($r.resumo.minutos) min"
Write-Host "Envie na conversa este arquivo: $envio"
exit 0
