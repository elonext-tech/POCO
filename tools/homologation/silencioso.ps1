<#
Prova silenciosa do ELONEXT oficial no celular, pelo ADB. Nao toca som, nao vibra, nao fala e nao mexe em conversas.
Uso:  powershell -ExecutionPolicy Bypass -File silencioso.ps1 -Apk ELONEXT-x.y.z-oficial-arm64.apk [-Endereco IP:PORTA]
Atualiza por cima da versao instalada (nunca desinstala), confere que os dados ficaram, abre o aplicativo, mede memoria,
CPU, bateria, temperatura e espaco antes e depois. Se alguem estiver usando o celular, espera. No fim devolve volume,
vibracao e Nao Perturbe como estavam. O microfone e o alto-falante nao sao provados aqui: ficam para voce, acordado.
Texto sem acentos de proposito: o PowerShell 5 le arquivos sem BOM na codificacao antiga.
#>
param([Parameter(Mandatory = $true)][string]$Apk, [string]$Endereco = "", [string]$Adb = "", [int]$MinutosEmEspera = 10)
$ErrorActionPreference = "Stop"
$Pkg = "tech.elonext.ai"; $Main = "$Pkg/tech.elonext.ai.app.MainActivity"
$oficial = "83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5"
if (-not $Adb) {
    $lugares = @("$env:USERPROFILE\android-build\sdk\platform-tools\adb.exe", "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe")
    $c = Get-Command adb -ErrorAction SilentlyContinue
    $Adb = if ($c) { $c.Source } else { $lugares | Where-Object { Test-Path $_ } | Select-Object -First 1 }
    if (-not $Adb) { Write-Host "adb nao encontrado. Use -Adb caminho\adb.exe"; exit 2 }
}
$alvo = @()
function Phone {
    $ErrorActionPreference = "Continue"
    $a = @($script:alvo) + @($args)
    return ((& $Adb @a 2>&1 | ForEach-Object { "$_" }) -join "`n").Trim()
}
$Apk = (Resolve-Path $Apk).Path
if ($Endereco) { Phone connect $Endereco | Out-Null; $alvo = @("-s", $Endereco) }
if ((Phone get-state) -notmatch "^device$") { Write-Host "Preciso de um unico celular conectado e autorizado. Por Wi-Fi: -Endereco IP:PORTA"; exit 3 }
if ((Phone shell getprop ro.product.cpu.abi) -ne "arm64-v8a") { Write-Host "Este APK e so para arm64-v8a."; exit 4 }

$r = [ordered]@{ quando = (Get-Date).ToString("yyyy-MM-dd HH:mm"); tipo = "fisico, silencioso"; apk_sha256 = (Get-FileHash $Apk -Algorithm SHA256).Hash.ToLower(); apk_mb = [math]::Round((Get-Item $Apk).Length / 1MB, 1)
    marca = Phone shell getprop ro.product.brand; modelo = Phone shell getprop ro.product.model; android = Phone shell getprop ro.build.version.release; api = Phone shell getprop ro.build.version.sdk; hyperos = Phone shell getprop ro.mi.os.version.name; provas = @() }
if ((Phone shell getprop ro.kernel.qemu) -eq "1") { $r.tipo = "emulador" }
$pasta = Join-Path (Split-Path $Apk) "relatorio"; New-Item -ItemType Directory -Force $pasta | Out-Null
$arquivo = Join-Path $pasta ("silencioso-" + (Get-Date).ToString("yyyyMMdd-HHmmss") + ".json")
function Salvar { $r | ConvertTo-Json -Depth 6 | Set-Content -Encoding UTF8 $arquivo }
function Prova($nome, [bool]$ok, $detalhe) { $script:r.provas += [ordered]@{ prova = $nome; passou = $ok; detalhe = "$detalhe" }; Write-Host ("  " + $(if ($ok) { "passou" } else { "FALHOU" }) + ": $nome. $detalhe"); Salvar }

# Quem usa o celular tem a vez: tela acesa sem ser por este roteiro, ou ligacao, faz esperar.
$script:minha = $false
function Livre {
    while ($true) {
        $acesa = (Phone shell "dumpsys power | grep -m1 mWakefulness=") -match "Awake"
        $chamada = (Phone shell "dumpsys telephony.registry | grep -m1 mCallState") -notmatch "=0"
        $toque = 999999
        if ((Phone shell "dumpsys power | grep -m1 -i 'lastUserActivityTime='") -match "\((\d+) ms ago\)") { $toque = [long]$Matches[1] }
        $frente = Phone shell "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'"
        if (-not $chamada -and (-not $acesa -or $toque -gt 60000 -or ($script:minha -and $frente -match "u0 $([regex]::Escape($Pkg))/"))) { return }
        Write-Host "  O celular esta em uso. Espero um minuto..."; Start-Sleep -Seconds 60
    }
}
function Espaco {
    $d = Phone shell "dumpsys diskstats"
    $nomes = if ($d -match "Package Names: \[(.*?)\]") { $Matches[1] -split "," | ForEach-Object { $_.Trim('"') } } else { @() }
    $i = [array]::IndexOf(@($nomes), $Pkg); $o = [ordered]@{}
    if ($i -ge 0) { foreach ($p in @(@("aplicativo_mb", "App Sizes"), @("dados_mb", "App Data Sizes"), @("cache_mb", "Cache Sizes"))) { if ($d -match "(?m)^$($p[1]): \[(.*?)\]") { $o[$p[0]] = [math]::Round([long](($Matches[1] -split ",")[$i]) / 1MB, 1) } } }
    # O diskstats e refeito pelo Android uma vez por dia: a pasta de instalacao e medida direto (sem a otimizacao, que o ADB nao le).
    $o.estatistica = "do ultimo calculo diario do Android"
    $m = Phone shell "du -sk `$(dirname `$(pm path $Pkg | head -n 1 | cut -d: -f2)) 2>/dev/null"
    if ($m -match "(?m)^(\d+)\s") { $o.instalacao_mb = [math]::Round([long]$Matches[1] / 1024, 1) }
    $m = Phone shell "du -sk /sdcard/Android/data/$Pkg 2>/dev/null"
    if ($m -match "^(\d+)") { $o.pasta_externa_mb = [math]::Round([long]$Matches[1] / 1024, 1) }
    $o.livre_no_celular = (Phone shell "df -h /data | tail -1")
    return $o
}
function Medir($nome) {
    $m = Phone shell dumpsys -t 40 meminfo -s $Pkg
    $b = Phone shell dumpsys battery
    $id = (Phone shell pidof $Pkg) -split " " | Select-Object -First 1
    $cpu = $null
    if ($id -match "^\d+$") {
        $le = { $s = Phone shell cat /proc/$id/stat; if ($s -match "^\d+ \(.*\) (\S.*)$") { $v = $Matches[1] -split " "; [long]$v[11] + [long]$v[12] } }
        $a = & $le; Start-Sleep -Seconds 10; $z = & $le; if ($null -ne $a -and $null -ne $z) { $cpu = [math]::Round(($z - $a) / 10.0, 1) }
    }
    $o = [ordered]@{ momento = $nome; memoria_mb = if ($m -match "TOTAL(?: PSS)?:?\s+(\d+)") { [int]([int]$Matches[1] / 1024) }; cpu_por_cento_de_um_nucleo = $cpu; bateria = if ($b -match "level: (\d+)") { [int]$Matches[1] }; graus = if ($b -match "temperature: (\d+)") { [int]$Matches[1] / 10 } }
    Write-Host "  $nome`: $($o.memoria_mb) MB, CPU $($o.cpu_por_cento_de_um_nucleo)%, bateria $($o.bateria)%, $($o.graus) graus"
    $script:r.medidas = @($script:r.medidas) + $o; Salvar; return $o
}
function Versao { $p = Phone shell dumpsys package $Pkg; [ordered]@{ codigo = if ($p -match "versionCode=(\d+)") { [int]$Matches[1] }; nome = if ($p -match "versionName=(\S+)") { $Matches[1] }; primeira = if ($p -match "firstInstallTime=(.+)") { $Matches[1].Trim() } } }

# Silencio: guarda como estava e devolve no fim, mesmo se algo falhar no meio.
$antes = [ordered]@{ zen = Phone shell settings get global zen_mode; vibra = Phone shell settings get system haptic_feedback_enabled; volume = "" }
if ((Phone shell "cmd media_session volume --stream 3 --get") -match "volume is (\d+)") { $antes.volume = $Matches[1] }
Write-Host "Celular: $($r.marca) $($r.modelo), Android $($r.android). Relatorio: $arquivo"
try {
    Livre
    Phone shell cmd notification set_dnd none | Out-Null
    Phone shell settings put system haptic_feedback_enabled 0 | Out-Null
    if ($antes.volume) { Phone shell "cmd media_session volume --stream 3 --set 0" | Out-Null }
    $mudo = (Phone shell settings get global zen_mode) -ne "0"
    Prova "celular em silencio" $mudo "Nao Perturbe total durante a prova"
    if (-not $mudo) { throw "O celular nao aceitou o silencio pelo ADB. Ligue o Nao Perturbe total nele e rode de novo." }

    $v0 = Versao; $r.antes = $v0; $r.espaco_antes = Espaco
    $sair = Phone install -r $Apk
    Prova "instalar por cima, sem desinstalar" ($sair -match "Success") ($(if ($sair -match "(INSTALL_[A-Z_]+)") { $Matches[1] }))
    if ($sair -notmatch "Success") { throw "A instalacao foi recusada. Nada foi apagado." }
    $v1 = Versao; $r.depois = $v1
    if ($v0.codigo) {
        Prova "versao mais nova" ($v1.codigo -gt $v0.codigo) "$($v0.codigo) para $($v1.codigo)"
        Prova "mesma instalacao: os dados ficaram" ($v1.primeira -eq $v0.primeira) "primeira instalacao em $($v1.primeira)"
    }
    Phone logcat -b crash -c | Out-Null
    Livre; $script:minha = $true
    $tempos = @()
    foreach ($n in 1..3) {
        $w = Phone shell am start -W -n $Main; if ($w -match "TotalTime: (\d+)") { $tempos += [int]$Matches[1] }
        Start-Sleep -Seconds 5; Phone shell input keyevent KEYCODE_HOME | Out-Null; Start-Sleep -Seconds 2; Phone shell am kill $Pkg | Out-Null; Start-Sleep -Seconds 1
    }
    $r.abertura_ms = $tempos; Prova "abre tres vezes" ($tempos.Count -eq 3) "$($tempos -join ', ') ms"
    Phone shell am start -n $Main | Out-Null; Start-Sleep -Seconds 60
    Medir "aberto, em repouso" | Out-Null
    foreach ($tela in "Armazenamento", "Voz", "conversa") { Livre; Phone shell am start -n $Main --es screen $tela | Out-Null; Start-Sleep -Seconds 4 }
    Prova "troca de telas" ([bool](Phone shell pidof $Pkg)) ""
    Phone shell input keyevent KEYCODE_HOME | Out-Null; $script:minha = $false
    Phone shell input keyevent KEYCODE_SLEEP | Out-Null
    Write-Host "  Tela apagada por $MinutosEmEspera minutos..."; Start-Sleep -Seconds (60 * $MinutosEmEspera)
    $e = Medir "em espera, tela apagada"
    if ($e.memoria_mb) { Prova "RAM em espera ate 100 MB (meta)" ($e.memoria_mb -le 100) "$($e.memoria_mb) MB" }
    $r.espaco_depois = Espaco
    $mb = $r.espaco_depois.instalacao_mb
    if ($mb) { Prova "instalacao ate 500 MB" ($mb -le 500) "$mb MB, sem contar a otimizacao do Android e os dados" }
    if ([int]$r.api -ge 36) { $r.ilha_oficial = Phone shell "dumpsys notification | grep -m3 -i promoted" }
    $quedas = Phone logcat -b crash -d
    Prova "nenhuma queda" ($quedas -notmatch [regex]::Escape($Pkg)) ""
}
catch { Write-Host "Parou: $_"; $r.parou = "$_" }
finally {
    if ($antes.volume) { Phone shell "cmd media_session volume --stream 3 --set $($antes.volume)" | Out-Null }
    if ($antes.vibra -match "^\d$") { Phone shell settings put system haptic_feedback_enabled $antes.vibra | Out-Null }
    $modo = switch ($antes.zen) { "1" { "priority" } "2" { "none" } "3" { "alarms" } default { "off" } }
    Phone shell cmd notification set_dnd $modo | Out-Null
    $r.silencio_devolvido = ((Phone shell settings get global zen_mode) -eq $antes.zen)
    $r.nao_provado_aqui = @("microfone e alto-falante reais", "palavra de ativacao a distancia", "ilha com voz de verdade", "convivencia com musica")
    Salvar
    Write-Host "Ajustes devolvidos: $($r.silencio_devolvido). Relatorio: $arquivo"
}
