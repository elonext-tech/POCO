<#
Grava a tela do celular enquanto a capsula GHOST ONE passa por todas as animacoes, sem som e sem microfone.
Uso: de dois cliques em GRAVAR.cmd, com o celular ligado por USB e o ELONEXT 0.18.2 ou mais novo instalado.
     Por Wi-Fi: powershell -ExecutionPolicy Bypass -File gravar-ghost.ps1 -Endereco IP:PORTA
Nao instala, nao desinstala, nao le nada do aplicativo e nao da permissao por voce. Feche conversas antes: a tela e gravada.
Texto sem acentos de proposito: o PowerShell 5 le arquivos sem BOM na codificacao antiga.
#>
param([string]$Endereco = "", [string]$Adb = "", [int]$Segundos = 65)
$ErrorActionPreference = "Stop"
$Pkg = "tech.elonext.ai"; $Main = "$Pkg/tech.elonext.ai.app.MainActivity"
if (-not $Adb) {
    $c = Get-Command adb -ErrorAction SilentlyContinue
    $Adb = if ($c) { $c.Source } else { @("$env:USERPROFILE\android-build\sdk\platform-tools\adb.exe", "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1 }
    if (-not $Adb) { Write-Host "adb nao encontrado. Use -Adb caminho\adb.exe"; exit 2 }
}
$alvo = @()
function Phone {
    $ErrorActionPreference = "Continue"
    $a = @($script:alvo) + @($args)
    return ((& $Adb @a 2>&1 | ForEach-Object { "$_" }) -join "`n").Trim()
}
function Aguardar($texto, $prova, $vezes = 60) { Write-Host $texto; foreach ($n in 1..$vezes) { if (& $prova) { return $true }; Start-Sleep -Seconds 3 }; return $false }
function Pode { (Phone shell appops get $Pkg SYSTEM_ALERT_WINDOW) -match "SYSTEM_ALERT_WINDOW: allow" }

if ($Endereco) { Phone connect $Endereco | Out-Null; $alvo = @("-s", $Endereco) }
if ((Phone get-state) -notmatch "^device$") { Write-Host "Preciso de um unico celular conectado e autorizado. Por Wi-Fi: -Endereco IP:PORTA"; exit 3 }
$p = Phone shell dumpsys package $Pkg
$codigo = if ($p -match "versionCode=(\d+)") { [int]$Matches[1] } else { 0 }
if ($codigo -lt 1802) { Write-Host "Instale antes o ELONEXT 0.18.2 assinado. Versao encontrada: $codigo"; exit 4 }

if (-not (Pode)) {
    Phone shell am start -a android.settings.action.MANAGE_OVERLAY_PERMISSION -d "package:$Pkg" | Out-Null
    if (-not (Aguardar "No celular, ligue 'Sobrepor a outros apps' para o ELONEXT. Se estiver cinza: informacoes do aplicativo, menu de tres pontos, Permitir configuracoes restritas." { Pode })) { Write-Host "Sem a permissao a capsula animada nao aparece. Nada foi mudado."; exit 5 }
}
$pasta = Join-Path $PSScriptRoot "relatorio"; New-Item -ItemType Directory -Force $pasta | Out-Null
$base = Join-Path $pasta ("ghost-one-" + (Get-Date).ToString("yyyyMMdd-HHmmss")); $la = "/sdcard/elonext-ghost.mp4"
Phone logcat -b crash -c | Out-Null
Phone shell "am start -n $Main --es open 'GHOST ONE'" | Out-Null
Write-Host ""; Write-Host "GRAVANDO por $Segundos segundos."
Write-Host "No celular: role a tela GHOST ONE e toque em 'Ver todas as animacoes'. Depois nao toque em nada ate acabar."
Phone shell screenrecord --time-limit $Segundos --bit-rate 12000000 $la | Out-Null
Phone pull $la "$base.mp4" | Out-Null
Phone shell rm -f $la | Out-Null
if (-not (Test-Path "$base.mp4") -or (Get-Item "$base.mp4").Length -lt 100KB) { Write-Host "A gravacao nao saiu. Alguns celulares pedem a tela acesa e desbloqueada. Rode de novo."; exit 6 }
$queda = (Phone logcat -b crash -d) -match [regex]::Escape($Pkg)
[ordered]@{ quando = (Get-Date).ToString("yyyy-MM-dd HH:mm"); tipo = $(if ((Phone shell getprop ro.kernel.qemu) -eq "1") { "emulador" } else { "fisico" }); versao = $codigo
    marca = Phone shell getprop ro.product.brand; modelo = Phone shell getprop ro.product.model; android = Phone shell getprop ro.build.version.release; hyperos = Phone shell getprop ro.mi.os.version.name
    animacoes_do_sistema = Phone shell settings get global animator_duration_scale; queda = $queda; video_sha256 = (Get-FileHash "$base.mp4" -Algorithm SHA256).Hash.ToLower() } | ConvertTo-Json | Set-Content -Encoding UTF8 "$base.json"
Write-Host "Pronto: $base.mp4"; Write-Host "Queda do aplicativo: $(if ($queda) { 'SIM' } else { 'nenhuma' }). Confira o video antes de enviar."
