# Aplicativo ELONEXT

O assistente do ELONEXT sobre os pilares do POCO. Voz, memória, automação, visão e modelos ficam em `assistant/` (origem em [assistant/ORIGEM.md](../assistant/ORIGEM.md)); os pilares cuidam do aparelho.

| Sistema | Onde está |
|---|---|
| Intelligence Core | `assistant/intelligence-core`, motor `libelxengine*.so` (llama.cpp em processo separado), leitura do pilar 03 em `InstantWords.kt` |
| Voice & Interaction | `assistant/voice-sherpa`, `VoiceStack`, `VoiceService`, papel de assistente do Android |
| Android Agent | `DeviceCommands` (entende) e `AndroidDevice` (pede ao Android por Intents públicos) |
| Memory & Learning | SQLite local com auditoria encadeada, lembretes, rotinas, biblioteca e pacotes offline |
| Acesso ao aparelho | `PhoneRead` (agenda e dados), `NoticeReader` (notificações), `ScreenTouch` + `ScreenAgent` (toque na tela), `PermissionCenter`; cada um só funciona depois que o dono libera |
| Notas e dia | `Notes` e `DailyRequests`: anotações, listas, tarefas e resumo do dia |
| Runtime do aparelho | `PocoRuntime.kt`: pilares 01, 04, 05 e 06 apertam o orçamento do assistente e nunca o afrouxam. Aparelho fora do catálogo POCO recebe o perfil conservador |
| Outras marcas | `PhoneMaker` orienta bateria e início automático; `AppRoles` abre discador, calculadora etc. pelo papel. Marca desconhecida segue o caminho do Android padrão. Exige arm64-v8a e Android 8.1 ou mais novo |
| Experience | `Palette` (azul e laranja), planeta, estado e modo na tela inicial |

O pilar 02 não executa modelos aqui: o motor GGUF do assistente já faz isso. O pilar 07 fica como biblioteca: o app já tem a própria cadeia de voz, e as duas trariam versões diferentes do ONNX Runtime no mesmo APK.

## Instalar para homologação

O APK `-homologacao` usa o pacote `tech.elonext.ai.homologacao` e o nome **ELONEXT Teste**. Ele instala ao lado do aplicativo assinado e não toca nos dados dele.

1. Copie o APK para o celular e abra pelo Gerenciador de arquivos. Autorize "instalar apps desconhecidos" só para ele.
2. Abra o **ELONEXT Teste** e siga a configuração. As permissões são pedidas no uso; negar uma não trava o resto.
3. Em Central › Inteligência › Modelos, instale o conjunto indicado para o aparelho, de preferência no Wi-Fi e carregando. Cada arquivo é conferido por SHA-256.
4. Para chamar com a tela apagada, ative a escuta em Central › Assistente › Voz. A notificação fixa mostra quando o microfone está ligado e tem os botões de pausar e parar.
5. Central › Permissões mostra o que cada acesso faz e como liberar. Se o Android bloquear notificações ou acessibilidade, siga o aviso no fim dessa tela.
6. No HyperOS, em Configurações › Apps › ELONEXT Teste, ligue o início automático e escolha "Sem restrições" na bateria. O app não faz isso sozinho.

Sem nenhum modelo já funcionam: comandos do celular, contas, datas, lembretes, memórias, rotinas e os fatos que vêm no app. Conversa livre e voz própria dependem dos modelos.

Cada máquina cria a própria chave de depuração. Para trocar um APK de teste por outro feito em outra máquina, desinstale o anterior.

## Homologar pelo notebook com Windows

O kit em ZIP leva o APK de teste, os roteiros e um manual. Extraia ao lado de `platform-tools` e abra `INICIAR_TESTES.bat`: ele acha o ADB e o celular (cabo ou Wi-Fi), instala a versão de teste ao lado da principal, mede e faz os 24 testes. Cada resposta é gravada na hora, e abrir de novo continua do que faltou. Não apaga dados e não anota número de série.

```bash
tools/homologation/kit/montar.sh app/build/outputs/apk/debug/app-debug.apk <pasta-de-saida>
```

## Gerar e assinar

```bash
./gradlew :app:assembleDebug
```

O release usa a chave que já existe, só na máquina do proprietário. Na raiz do repositório, crie `keystore.properties` (ignorado pelo Git) com `storeFile`, `storePassword`, `keyAlias` e `keyPassword` da chave atual:

```bash
./gradlew :app:assembleRelease
```

Confira antes de instalar por cima da 0.11.0. O SHA-256 do certificado precisa ser `83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5`; se for outro, o Android recusa a atualização:

```bash
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

Sem a chave, o mesmo comando gera `app-release-unsigned.apk`, que não instala até ser assinado. `-PelonextLite` gera a edição leve.

A biblioteca de voz inclui o espeak-ng (GPL-3.0). O uso próprio não cria obrigação; entregar o APK a outras pessoas exige cumprir a GPL.
