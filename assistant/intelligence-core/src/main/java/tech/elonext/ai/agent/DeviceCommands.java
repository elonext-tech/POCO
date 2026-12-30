package tech.elonext.ai.agent;

import tech.elonext.ai.language.Entities;
import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/**
 * Device commands the app itself carries out through public Android intents (§25): open an installed app, search the web
 * in the browser, set an alarm or a timer in the clock app, and prefill a phone number in the dialer. Nothing here needs a
 * special permission, accessibility or root: every action opens the system's own app, where the person sees the result
 * (the dialer only fills the number; calling is still the person's tap). Parsing is exact (anchored patterns over the
 * normalized text), so a request that does not match is left to the rest of the pipeline instead of being guessed.
 */
public final class DeviceCommands {
    private DeviceCommands() {}

    public enum Kind { OPEN_APP, WEB_SEARCH, ALARM, TIMER, DIAL, SMS, SETTINGS, MEDIA, VOLUME, STATUS, PROFILE, EVENT, CONTACT, SCREEN,
        TORCH, CAMERA, NAVIGATE, SHARE, SITE, MEDIA_SEARCH, VISION, SCREEN_LOOK, SOUND,
        /** The house (módulo 69): carried out by {@code home.HomeControl}, not by Android. */
        HOME,
        /** The phone's calendar, notifications and facts, read only when asked. */
        CALENDAR, NOTICES, PHONE,
        /** Answers a notification from the notification itself; always confirmed with the person's name and the text. */
        REPLY,
        /** Text ready in the chat or e-mail app; the owner picks who and sends. */
        CHAT, EMAIL,
        /** Taps on the app in front, with the accessibility service the owner turned on ({@link ScreenAgent}). */
        TOUCH,
        /** Nothing to run: one honest sentence (what Android does not allow) or the question that is missing. */
        EXPLAIN }

    /** "marca uma reunião com o João amanhã às 15h na agenda" (T50): opens the calendar's own editor; the owner saves. */
    private static final Pattern EVENT = Pattern.compile("^(?:marca|marque|marcar|cria|crie|criar|coloca|coloque|agenda|agende|agendar|adiciona|adicione|anota|anote|poe|bota)"
        + "(?: na agenda| no calendario)?(?: um| uma)? (evento|compromisso|reuniao|consulta|encontro)(?: na agenda| no calendario)?(?: (?:chamad[oa]|de|sobre|com o titulo|com titulo))?(?: (?!(?:para|pra) (?:hoje|amanha|depois|segunda|terca|quarta|quinta|sexta|sabado|domingo|dia|o dia|a proxima|o proximo)\\b)(.{1,60}?))?"
        + " ((?:para |pra )?(?:hoje|amanha|depois de amanha|(?:na |no |nesta |neste |proxima |proximo )?(?:segunda|terca|quarta|quinta|sexta|sabado|domingo)(?: feira)?|(?:no )?dia \\d{1,2}(?: de [a-z]+)?)"
        + "(?: (?:as|a|ao) (?:\\d{1,2})(?:(?:h|:)\\d{2})?(?: ?h(?:oras?)?)?(?: (?:da|de) (?:manha|tarde|noite))?| ao meio dia)?)(?: na agenda| no calendario)?$");
    /** "liga para a Ana", "manda mensagem para o João" without a number (T50): the Android contact picker, no READ_CONTACTS. */
    private static final Pattern CONTACT = Pattern.compile("^(?:(liga|ligue|ligar|telefona|telefone|telefonar)|(?:manda|mande|mandar|envia|envie|enviar|escreve|escreva)(?: uma?)? (?:mensagem|sms|torpedo)) (?:para|pro|pra) (?:o |a |minha |meu )?([a-z]+(?: [a-z]+){0,2})$");
    /** "manda mensagem pra Ana dizendo que chego às 8": the same picker, and the message app opens with the text written. */
    static final Pattern CONTACT_TEXT = Pattern.compile("^(?:manda|mande|mandar|envia|envie|enviar|escreve|escreva)(?: uma?)? (?:mensagem|sms|torpedo) (?:para|pro|pra) (?:o |a |minha |meu )?"
        + "([a-z]+(?: [a-z]+){0,2}?) (?:dizendo|falando|avisando|contando|perguntando)(?: que)? (.{1,300})$");
    private static final Set<String> NOT_CONTACTS = new HashSet<>(Arrays.asList("mim", "voce", "ninguem", "todo mundo", "todos", "emergencia", "policia", "bombeiros", "samu"));

    /** "modo trabalho", "ativa o perfil descanso", "volta ao modo automático" (T40): handled by the ELONEXT itself, not by Android. */
    private static final Pattern PROFILE = Pattern.compile("^(?:(?:ativa|ative|ativar|liga|ligue|coloca|coloque|bota|muda|mude|troca|troque|entra|entre|usa|use|passa|passe|vai|volta|volte|vamos)"
        + "(?: (?:o|no|pro|pra|para o|para|ao|a))? )?(?:perfil|modo) (trabalho|descanso|economia|economico|gamer|jogo|automatico|auto|inteligente|equilibrado|avancado|maximo)$");

    /** "mostra a conversa", "abre minhas memórias", "abre configurações", "fecha tudo": the ELONEXT's own screens. */
    private static final Pattern SCREEN = Pattern.compile("^(?:(?:abre|abra|abrir|mostra|mostre|mostrar|me mostra|quero ver|deixa eu ver|exibe|exibir) (?:a |as |o |os |minhas? |meus? |nossa )?"
        + "(conversa|conversa escrita|chat|memorias|modelos|modulos|capacidades|ghost one|central|central de controle|configuracoes|ajustes|configuracoes do elonext|ajustes do elonext|biblioteca|pacotes(?: de conhecimento)?|diagnostico|aprendizado|agentes|privacidade)"
        + "|(fecha tudo|feche tudo|fechar tudo|fecha a conversa|fecha a central|fecha as configuracoes|fecha isso|volta (?:para|pra|pro|ao) (?:o |a )?(?:inicio|tela inicial|principal)|tela inicial))$");

    // ---- IA PRO: direct phone actions. Free text (place, title, message) is matched on the text without digit conversion.
    static final Pattern TORCH = Pattern.compile("^(?:(liga|ligue|ligar|acende|acenda|acender|ativa|ative|ativar)|(desliga|desligue|desligar|apaga|apague|apagar|desativa|desative|desativar))(?: a| o)? (?:lanterna|flash|luz do celular|luz da camera)(?: do celular)?$");
    /** "liga o wifi", "desliga o bluetooth", "ativa o modo avião": since Android 10 no app flips these; their panel opens. */
    static final Pattern SWITCH = Pattern.compile("^(?:(liga|ligue|ligar|ativa|ative|ativar|habilita|habilite|habilitar|coloca|coloque|bota|poe|entra|entre)|(desliga|desligue|desligar|desativa|desative|desativar|desabilita|desabilite|desabilitar|tira|tire|tirar|sai|saia|sair))"
        + "(?: o| a| os| as| no| na| do| da| em)? (wi ?fi|wi-fi|wifi|bluetooth|bt|gps|localizacao|dados(?: moveis| do celular)?|internet(?: do celular)?|rede movel|4g|5g|modo (?:de )?aviao|(?:modo )?nao perturb[ae]|modo (?:foco|silencioso total))(?: do celular)?$");
    static final Pattern CAMERA = Pattern.compile("^(?:(?:abr[ae]|abrir)(?: a)? camera(?: do (?:celular|sistema|aparelho|telefone))?(?: (?:para|pra) (?:tirar |bater )?(?:uma |umas )?fotos?)?|(?:abr[ae]|lig[ae]|ligue|ligar)(?: a)? camera (?:para|pra)(?: (?:eu|mim|a gente))? (?:tirar|bater) (?:uma |umas |a )?fotos?(?: (?:do|da|de|dos|das|com|no|na) [a-z ]{2,40})?|(?:quero |vou )?(?:tir[ae]|tirar|bat[ae]|bater)(?: uma| umas)? (?:fotos?|selfie))$");
    static final Pattern VOLUME_TO = Pattern.compile("^(?:(?:coloc[ae]|colocar|coloqu[ae]|deix[ae]|deixar|poe|bot[ae]|botar|mud[ae]|mudar|ajust[ae]|ajustar|aument[ae]|aumentar|baix[ae]|baixar|diminui|diminuir|abaix[ae]|abaixar|sob[ae]|subir) )?(?:o )?(?:volume|som)(?: do celular)?(?: (?:em|no|na|para|pra|pro|a|ate))?(?: o| a)? (?:(\\d{1,4})(?: ?%| por ?(?:cento|100))?|(maximo|talo)|(minimo|zero)|(metade|meio))$");
    static final Pattern BRIGHTNESS = Pattern.compile("^(?:(?:aument[ae]|aumentar|reduz|reduza|reduzir|clare(?:ia|ie|ar)|diminui|diminuir|baix[ae]|baixar|abaix[ae]|abaixar|sob[ae]|subir|mud[ae]|mudar|ajust[ae]|ajustar|coloc[ae]|colocar|coloqu[ae]|deix[ae]|mex[ae] n[oa]|abr[ae]|abrir)(?: um pouco)?(?: o| a)? )?(?:brilho|claridade da tela|luminosidade da tela)(?: da tela| do celular)?(?: (?:em|no|para|pra|pro)(?: o)? (?:\\d{1,3}(?: ?%| por ?(?:cento|100))?|maximo|minimo|metade))?$");
    static final Pattern NAVIGATE = Pattern.compile("^(?:(?:me (?:lev[ae]|gui[ae])|(?:trac[ae]|tracar|faz|faca|abr[ae]|abrir|cri[ae]|mostr[ae])(?: a| uma)? rota|rota|naveg[ae]|navegar|quero ir) (?:ate|para|pra|pro|a)|(como (?:eu )?(?:chego|chegar|faco para chegar)) (?:em|no|na|ate|a|ao))(?: o| a| os| as)? (.{2,100})$");
    /** "como chego no mestre", "me leva a sério": destinations that are not places on a map. */
    private static final Pattern NOT_PLACE = Pattern.compile("^(?:serio|mal|mal .*|crer|inicio|conversa|tela .*|configuracoes.*|ajustes.*|la|ai|isso|ele|ela|memorias|modelos|dormir|jogar|.*\\b(?:nivel|mestre|diamante|desafiante|patente|ranking|rank|elo|acordo|conclusao|resultado|solucao|resposta|objetivo|meta|verdade|fim|final|topo)\\b.*)$");
    static final Pattern SHARE = Pattern.compile("^(?:compartilh[ae]|compartilhar) (?:(?:o |esse |este |um )?(?:texto|recado)(?: que diz| dizendo)?:? (.{1,4000})|(isso|isto|(?:o |um |esse )?texto|essa resposta|a resposta|uma mensagem))$");
    private static final String HOST = "((?:https?://)?(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,24}(?:/[a-z0-9./%=+#:@-]{0,200})?)";
    static final Pattern SITE = Pattern.compile("^(?:abr[ae]|abrir|entr[ae] (?:em|n[oa])|entrar (?:em|n[oa])|acess[ae]|acessar|visit[ae]|visitar|vai (?:em|n[oa]))(?: o| a)?(?: (?:site|pagina)(?: d[aoe])?)? " + HOST + "$");
    static final Pattern SITE_NAME = Pattern.compile("^(?:abr[ae]|abrir|entr[ae] n[oa]|entrar n[oa]|acess[ae]|acessar|visit[ae]|visitar)(?: o| a)? (?:site|pagina)(?: oficial)? d[aoe] ([a-z0-9][a-z0-9 .&-]{1,60})$");
    private static final String PLAYER = "(youtube music|yt music|youtube|spotify|spotifai|iutube)";
    static final Pattern MEDIA_SEARCH = Pattern.compile("^(?:(toc[ae]|tocar|toque|coloc[ae]|colocar|coloqu[ae]|poe|bot[ae]|botar|ouvir|quero ouvir|solt[ae])|pesquis[ae]|pesquisar|procur[ae]|procurar|busc[ae]|buscar|assistir|quero ver|quero assistir)(?: por| a musica| o video| um video d[eo])? (.{2,120}?) no " + PLAYER + "$");
    static final Pattern MEDIA_SEARCH2 = Pattern.compile("^(?:pesquis[ae]|pesquisar|procur[ae]|procurar|busc[ae]|buscar) no " + PLAYER + "(?: por)? (.{2,120})$|^(?:abr[ae]|abrir)(?: o)? " + PLAYER + " e (?:(toc[ae]|toque|coloc[ae]|poe|bota)|pesquis[ae]|procur[ae]|busc[ae])(?: por)? (.{2,120})$");
    static final Pattern PRINT = Pattern.compile("^(?:tir[ae]|tirar|faz|faca|fazer|bat[ae]|bater|da)(?: um| uma)? (?:print|prints|printscreen|captura de tela|screenshot)(?: d?[aen]?(?:ss|st)?a?(?: minha)? tela)?$");
    static final Pattern CALL_WHO = Pattern.compile("^(?:(?:(?:liga|ligue|ligar|telefona|telefone|telefonar) (?:para|pro|pra)|(?:faz|faca|fazer) uma ligacao(?: (?:para|pra))?)|((?:manda|mande|mandar|envia|envie|enviar|escreve|escreva)(?: uma?)? (?:mensagem|sms)(?: (?:para|pro|pra))?))(?: (?:ele|ela|eles|elas|alguem|essa pessoa|esse numero|essa|esse))?$");
    static final Pattern LOOK_FRONT = Pattern.compile("^(?:olh[ae] (?:para|pra) (?:mim|a minha cara|o meu rosto)|me olh[ae]|(?:voce )?(?:esta|ta|consegue|pode) me (?:vendo|ver|enxergando|enxergar)(?: agora| ai)?|(?:voce )?(?:me )?(?:reconhece|reconheceu|sabe quem (?:eu )?sou)(?: agora| pelo rosto| pela camera)?|quem (?:e|sou) (?:eu|que (?:ta|esta) aqui)|(?:abr[ae]|abrir|lig[ae]|ligue|us[ae])(?: a)? camera (?:frontal|da frente|de selfie))$");
    static final Pattern LOOK_BACK = Pattern.compile("^(?:olh[ae] (?:isso|isto|aquilo|aqui)(?: aqui| ai)?(?: e (?:me )?(?:diz|diga|fala|fale|responde) (.{3,160}))?|(?:abr[ae]|abrir|lig[ae]|ligue|ligar|ativ[ae]|ativar)(?: a| sua| a sua| os| seus| os seus)? (?:visao|olhos|camera traseira|camera de tras)|(?:lig[ae]|ligue|ligar|us[ae])(?: a)? camera"
        + "|(?:o )?que (?:(?:e que )?(?:voce )?(?:esta |ta )?(?:vendo|enxergando)|(?:voce )?(?:ve|enxerga))(?: agora| ai| aqui)?|(?:me (?:diz|diga|fala|fale) o que (?:voce )?(?:ve|esta vendo|ta vendo))|descrev[ae] (?:isso|a cena|o que (?:voce )?(?:ve|esta vendo|ta vendo)))$");
    /** Also a question about the conversation: the caller only takes it as a look when nothing else is being talked about. */
    static final Pattern LOOK_VAGUE = Pattern.compile("^(?:o )?que (?:e|eh|sao) (?:isso|isto|aquilo)(?: aqui| ai)?$");
    static final Pattern LOOK_READ = Pattern.compile("^(?:(?:le|leia|ler) (?:isso|isto|aqui|(?:esse|este|essa|esta) (?:texto|placa|papel|rotulo|etiqueta|bula|pagina|folha|cartaz|embalagem|recado|bilhete)|o que (?:esta|ta) escrito)(?: aqui| ai)?(?: (?:para|pra) mim)?|(?:o )?que (?:e que )?(?:esta|ta) escrito (?:aqui|ai|nisso|n?ess[ea] [a-z]{3,14}|n?est[ea] [a-z]{3,14}))$");
    static final Pattern LOOK_SWITCH = Pattern.compile("^(?:troc[ae]|troque|trocar|mud[ae]|mudar|vir[ae]|virar|invert[ae]|inverter)(?: de| a| para a outra| pra outra)? camera$");
    static final Pattern LOOK_PRESENCE = Pattern.compile("^(?:(?:confer[ae]|verific[ae]|confirm[ae]|v[ae]|ver) (?:se|que) (?:sou eu|eu sou eu)(?: (?:mesmo|de verdade|aqui|ao vivo))*|(?:faz|faca|fazer)(?: a| uma)? (?:prova|verificacao) de (?:presenca|vida))$");
    static final Pattern LOOK_SIGNS = Pattern.compile("^(?:(lig(?:a|ue|ar)|ativ(?:a|e|ar))|deslig(?:a|ue|ar)|desativ(?:a|e|ar)|par(?:a|e) (?:com )?)(?: (?:os|o controle por|os controles por|o reconhecimento de|a leitura de))? gestos(?: (?:da|com a) mao| (?:da|pela|na) camera)?$");
    static final Pattern LOOK_CLOSE = Pattern.compile("^(?:(?:fech[ae]|fechar|deslig[ae]|desligue|desligar|encerr[ae]|encerrar|par[ae])(?: a| sua| a sua| os| seus| os seus)? (?:camera|visao|olhos)|par[ae] de (?:olhar|ver|filmar))$");
    /** "que barulho é esse?", "escuta o ambiente": one short recording, named and dropped (module 61). */
    static final Pattern SOUND = Pattern.compile("^(?:(?:que|qual)(?: e)?(?: o| esse| este)? (?:som|barulho|ruido)(?: (?:e|eh|foi|seria))?(?: (?:esse|este|isso|aquele|que (?:ta|esta) (?:tocando|fazendo|vindo)))?(?: (?:ai|aqui|agora|la fora|em volta))?"
        + "|(?:escut[ae]|ouv[ae]|ouvir|escutar|identific[ae]|reconhec[ae]|analis[ae])(?: so)? (?:o ambiente|em volta|ao redor|(?:esse|este|o) (?:som|barulho|ruido))(?: (?:ai|aqui|agora|la fora|em volta|ao redor|do ambiente))?"
        + "|o que (?:voce |vc |ce )?(?:ta|esta|consegue) (?:ouvindo|escutando|ouvir|escutar)(?: (?:ai|aqui|agora|em volta|ao redor|la fora|no ambiente))"
        + "|(?:voce |vc |ce )?(?:ta|esta) (?:ouvindo|escutando) (?:um |uma |o |a |esse |essa |algum |alguma )?(.{3,30}))$");
    static final Pattern SCREEN_LOOK = Pattern.compile("^(?:(?:(le|leia|ler)(?: o texto d)?|olh[ae]|olhar|explic[ae]|resum[ae]|descrev[ae]|analis[ae]|entend[ae])(?: ?a| ?ess?[ea]| ?est[ea])?(?: minha)? tela(?: do celular| para mim| pra mim)?|(?:o )?que (?:e que )?(?:tem|ha|esta|ta|aparece|esta aparecendo|ta aparecendo)( escrito)?(?: aqui)? (?:na|nessa|nesta)(?: minha)? tela(?: do celular| agora)?)$");
    static final Pattern ST_HEADSET = Pattern.compile("^(?:(?:eu )?(?:estou|to|tou) (?:com|usando)(?: o| os| meu| meus)? (?:fones?|headset)(?: de ouvido)?(?: bluetooth)?(?: conectados?| ligados?)?|(?:tem|o|os|meu|meus)(?: algum)? (?:fones?|headset)(?: de ouvido)?(?: bluetooth)?(?: (?:esta|ta|estao|tao))? (?:conectados?|ligados?|plugados?))$");
    static final Pattern ST_THERMAL = Pattern.compile("^(?:(?:o |meu |o meu )?(?:celular|aparelho|telefone) (?:esta|ta)(?: muito| meio| ficando| muito mais)? (?:quente|esquentando|superaquecendo|superaquecido|fervendo)(?: demais| muito)?|(?:qual|como esta|como ta)(?: e)?(?: a)? temperatura do (?:celular|aparelho|telefone))$");

    static String screen(String word) {
        switch (word) {
            case "conversa": case "conversa escrita": case "chat": return "Conversa";
            case "memorias": return "Memórias";
            case "modelos": return "Armazenamento";
            case "biblioteca": return "Biblioteca";
            case "diagnostico": return "Diagnóstico";
            case "aprendizado": return "Aprendizado";
            case "agentes": return "Agentes";
            case "privacidade": return "Privacidade";
            default: return word.startsWith("pacotes") ? "Armazenamento" : word.startsWith("central") || word.equals("modulos") || word.equals("capacidades") ? "Capacidades" : word.equals("ghost one") ? "GHOST ONE" : "Ajustes";
        }
    }

    public static final class Command {
        public final Kind kind;
        public final Map<String, String> args;
        /** Needs the owner's confirmation before running (dialing a number). */
        public final boolean sensitive;
        Command(Kind kind, Map<String, String> args, boolean sensitive) { this.kind = kind; this.args = Collections.unmodifiableMap(args); this.sensitive = sensitive; }
        public String arg(String k) { return args.get(k); }
        /** A copy with one more argument (the event's resolved start time, T50). */
        public Command with(String k, String v) { Map<String, String> a = new LinkedHashMap<>(args); a.put(k, v); return new Command(kind, a, sensitive); }

        /** What will happen, in words, for confirmation and audit. */
        public String describe() {
            switch (kind) {
                case OPEN_APP: return "abrir " + arg("app");
                case WEB_SEARCH: return "pesquisar \"" + arg("query") + "\" no navegador";
                case ALARM: return String.format(Locale.ROOT, "criar um alarme para %s:%s", arg("hour"), arg("minute"));
                case TIMER: return "iniciar um timer de " + human(Integer.parseInt(arg("seconds")));
                case SMS: return "abrir a mensagem (SMS) para o número " + arg("number");
                case SETTINGS: return arg("state") != null ? "abrir o painel " + SWITCH_NAMES.get(arg("panel"))[1] + " para você " + ("on".equals(arg("state")) ? "ligar" : "desligar")
                    : "abrir as configurações" + (arg("panel").equals("geral") ? "" : " de " + arg("panel"));
                case MEDIA: return MEDIA_WORDS.get(arg("action"));
                case VOLUME: return arg("direction").equals("set") ? "deixar o volume em " + arg("percent") + "%" : arg("direction").equals("mute") ? "silenciar o som" : (arg("direction").equals("up") ? "aumentar" : "diminuir") + " o volume" + (arg("percent") == null ? "" : " em " + arg("percent") + "%");
                case STATUS: return "ver " + STATUS_WORDS.get(arg("what"));
                case PROFILE: return "mudar para o perfil " + arg("label");
                case EVENT: return "abrir a agenda com o evento \"" + arg("title") + "\"" + (arg("begin_label") == null ? "" : " " + arg("begin_label"));
                case CONTACT: return "abrir a lista de contatos do Android para você escolher " + arg("name") + " e depois " + ("whatsapp".equals(arg("action"))
                    ? "abrir a conversa no WhatsApp" + (arg("text") == null ? "" : " com o texto \"" + arg("text") + "\"; o envio é seu") : "sms".equals(arg("action"))
                    ? "abrir a mensagem" + (arg("text") == null ? "" : " com o texto \"" + arg("text") + "\"; o envio é seu") : "abrir o discador");
                case TORCH: return ("on".equals(arg("state")) ? "ligar" : "desligar") + " a lanterna";
                case CAMERA: return "abrir a câmera do celular";
                case NAVIGATE: return "abrir o mapa com a rota para " + arg("place");
                case SHARE: return "abrir a lista de compartilhar com o seu texto";
                case SITE: return arg("app") != null ? "abrir " + InsideApps.what(this) : "abrir o site " + arg("url").replaceFirst("^https://", "");
                case MEDIA_SEARCH: return ("true".equals(arg("play")) ? "tocar \"" : "procurar \"") + arg("query") + "\" no " + ("spotify".equals(arg("app")) ? "Spotify" : "youtube".equals(arg("app")) ? "YouTube" : "YouTube Music");
                case VISION: return "close".equals(arg("action")) ? "fechar a câmera" : "presence".equals(arg("action")) ? "conferir sua presença" : "gestures_on".equals(arg("action")) ? "ligar os gestos" : "gestures_off".equals(arg("action")) ? "desligar os gestos" : "switch".equals(arg("action")) ? "trocar de câmera" : "read".equals(arg("action")) ? "ler o que a câmera mostra" : "olhar pela câmera";
                case SCREEN_LOOK: return "ler a sua tela uma vez";
                case SOUND: return "escutar o ambiente por alguns segundos";
                case EXPLAIN: return "responder";
                case CALENDAR: return "ler a sua agenda de " + ("today".equals(arg("range")) ? "hoje" : "tomorrow".equals(arg("range")) ? "amanhã" : "sete dias");
                case NOTICES: return "playing".equals(arg("action")) ? "ver que música está tocando" : "open".equals(arg("action")) ? "abrir a notificação" + (arg("app") == null ? " mais recente" : " de " + arg("app")) : "ler as suas notificações" + (arg("app") == null ? "" : " de " + arg("app"));
                case PHONE: return "ver os dados do celular";
                case REPLY: return "responder " + (arg("name") == null ? "a última mensagem" : arg("name")) + (arg("app") == null ? "" : " no " + arg("app")) + " com o texto \"" + arg("text") + "\"";
                case CHAT: return "abrir o " + ("telegram".equals(arg("app")) ? "Telegram" : "WhatsApp") + " com o texto \"" + arg("text") + "\"";
                case EMAIL: return "abrir um e-mail" + (arg("to") == null ? "" : " para " + arg("to"));
                case TOUCH: return ScreenAgent.describe(arg("app"), arg("steps"));
                case HOME: return tech.elonext.ai.home.HomePhrases.describe(args);
                case SCREEN: return "Início".equals(arg("screen")) ? "voltar para o início" : "abrir " + arg("screen");
                default: return "abrir o discador com o número " + arg("number");
            }
        }
    }

    /** What the Android side reports: whether the system accepted the request, and what to tell the person. */
    public static final class Result {
        public final boolean ok; public final String text;
        /** The effect was read back from the system (torch state, volume level), not only accepted. */
        public final boolean verified;
        public Result(boolean ok, String text) { this(ok, text, false); }
        public Result(boolean ok, String text, boolean verified) { this.ok = ok; this.text = text; this.verified = verified; }
    }

    /** Carries out a command; implemented by the app with public intents. */
    public interface Executor {
        /** Installed launchable apps, label → package, for {@link #matchApp}. */
        Map<String, String> launchableApps();
        Result execute(Command c, String resolvedPackage);
        /** Why this kind cannot run on this phone right now, in the owner's words, or null when it can. */
        default String unavailable(Kind k) { return null; }
        /** The same for this exact command: part of a kind can have an ordinary way even when the rest does not. */
        default String unavailable(Command c) { return unavailable(c.kind); }
        /** True while the camera session is open, so "o que é isso?" is about what the camera shows. */
        default boolean seeing() { return false; }
        /** What the owner has not allowed yet for this kind, or null; running the command is what asks for it. */
        default String missing(Kind k) { return null; }
        /** The conversation waiting for an answer: {key, person, app}; {@code name} null for the newest. Null when there is none. */
        default String[] replyTarget(String name) { return null; }
    }

    static final Pattern OPEN = Pattern.compile("^(?:por favor )?(?:abr[ae]|abrir|abre|inici[ae]|iniciar|execut[ae]|executar|entr[ae] n[oa]|entrar n[oa])(?: o| a)?(?: (?:app|aplicativo))?(?: d[oa])? ([a-z0-9][a-z0-9 .+&-]{0,40})$");
    static final Pattern SEARCH = Pattern.compile("^(?:pesquis[ae]|pesquisar|procur[ae]|procurar|busc[ae]|buscar)(?: por| sobre)? (.{2,120}?) (?:na internet|no google|na web|no navegador)$");
    static final Pattern SEARCH2 = Pattern.compile("^(?:pesquis[ae]|pesquisar|procur[ae]|procurar|busc[ae]|buscar) (?:na internet|no google|na web|no navegador)(?: por| sobre)? (.{2,120})$");
    static final Pattern ALARM = Pattern.compile("^(?:cri[ae]|criar|coloqu[ae]|coloca|colocar|defin[ae]|definir|program[ae]|programar|bot[ae]|ativ[ae]|me acord[ae])(?: um)?(?: alarme)? (?:para |pras |pra |as |a )?(?:as )?(\\d{1,2})(?:(?::| e | horas e |h)(\\d{1,2}))?(?: horas?| h)?(?: (?:da|de) (manha|tarde|noite))?(?: minutos?)?$");
    static final Pattern TIMER = Pattern.compile("^(?:(?:cri[ae]|criar|coloqu[ae]|coloca|colocar|bot[ae]|botar|inici[ae]|iniciar|marc[ae]|marcar|program[ae]|programar)(?: um)? )?(?:timer|time(?= de \\d)|temporizador|cronometro)(?: de| para| por)? (\\d{1,4}) (segundos?|minutos?|horas?)$");
    static final Pattern DIAL = Pattern.compile("^(?:liga|ligue|ligar|disca|disque|discar|telefona|telefone|telefonar) (?:para o |para |pro |pra )?(?:numero |o numero )?(1[0-9]{2}|\\+?[0-9][0-9 ()-]{6,19})$");

    static final Pattern SMS = Pattern.compile("^(?:mand[ae]|mandar|envi[ae]|enviar|escrev[ae]|escrever)(?: uma?)? (?:mensagem|sms|torpedo)(?: de texto)? (?:para |pro |pra )(?:o numero )?(\\+?[0-9][0-9 ()-]{6,19})$");
    static final Pattern SETTINGS = Pattern.compile("^(?:abr[ae]|abrir|abre|mostr[ae]|mostrar|vai para|ir para)(?: as| a| o)? (?:configuracoes|configuracao|ajustes|ajuste)(?: (?:de|do|da|dos|das))?(?: (wi[ -]?fi|internet|bluetooth|bateria|som|sons|tela|brilho|localizacao|gps|aplicativos|apps|armazenamento|rede|dados moveis|notificacoes|acessibilidade|seguranca|teclado|data e hora|nfc))?(?: do (?:celular|aparelho|telefone))?$");
    static final Pattern MEDIA = Pattern.compile("^(?:(paus[ae]|pausar|pare|parar|para)(?: a| o) (?:musica|video|midia|podcast|faixa)|(pausa|pause)|(continu[ae]|continuar|retom[ae]|retomar|toc[ae]|tocar|solt[ae]|soltar)(?: a| o)? (?:musica|video|midia|podcast|faixa)"
        + "|((?:toc[ae]|tocar|toque|coloc[ae]|colocar|coloqu[ae]|poe|bot[ae]|botar|solt[ae]|soltar)(?: uma| um| alguma| algum| o| a)? (?:musica|musiquinha|som))|(?:proxima|pul[ae]|pular|avanc[ae]|avancar)(?: a| essa| esta)? (musica|faixa)(?: seguinte)?|(?:volt[ae]|voltar)(?: a| para a)? (musica|faixa) (?:anterior)|(musica anterior))$");
    static final Pattern VOLUME = Pattern.compile("^(?:(aument[ae]|aumentar|sob[ae]|subir)|(baix[ae]|baixar|diminu[ai]|diminuir|abaix[ae]|abaixar))(?: um pouco)?(?: o)? (?:volume|som)$|^(silenci[ae]|silenciar|mut[ae]|mutar|tir[ae] o som)(?: o)?(?: (?:volume|som|celular|aparelho|telefone))?$");
    static final Pattern STATUS_CUE = Pattern.compile("^(?:quanto|quanta|qual|quais|como|ve|veja|mostra|mostre|me diga|diga|tem|estou|to|o celular|meu celular)( [a-z]+){0,7}$");

    /** Panel of each switch → {name in a sentence, "do/de …" form}. */
    static final Map<String, String[]> SWITCH_NAMES = new HashMap<>();
    static {
        SWITCH_NAMES.put("wifi", new String[] {"o Wi-Fi", "do Wi-Fi"});
        SWITCH_NAMES.put("bluetooth", new String[] {"o Bluetooth", "do Bluetooth"});
        SWITCH_NAMES.put("localização", new String[] {"a localização (GPS)", "da localização"});
        SWITCH_NAMES.put("internet", new String[] {"os dados móveis", "de internet"});
        SWITCH_NAMES.put("modo avião", new String[] {"o modo avião", "do modo avião"});
        SWITCH_NAMES.put("não perturbe", new String[] {"o Não perturbe", "do Não perturbe"});
    }

    static final Map<String, String> MEDIA_WORDS = new HashMap<>();
    static final Map<String, String> STATUS_WORDS = new HashMap<>();
    static {
        MEDIA_WORDS.put("pause", "pausar a música"); MEDIA_WORDS.put("play", "continuar a música");
        MEDIA_WORDS.put("next", "pular para a próxima faixa"); MEDIA_WORDS.put("previous", "voltar para a faixa anterior");
        STATUS_WORDS.put("battery", "a bateria"); STATUS_WORDS.put("memory", "a memória livre");
        STATUS_WORDS.put("storage", "o armazenamento"); STATUS_WORDS.put("network", "a conexão de rede");
        STATUS_WORDS.put("headset", "se há fone conectado"); STATUS_WORDS.put("thermal", "a temperatura do celular");
    }

    static final Pattern ST_BATTERY = Pattern.compile(".*(?:(?:quanto|quanta|qual|como) (?:tem de |tenho de |ainda tem de |sobrou de |resta de |de |e |esta |ta |tem )?(?:a |o )?(?:minha |meu )?(?:bateria|nivel da bateria|carga da bateria)|bateria (?:do|de) (?:celular|aparelho|telefone)|(?:nivel|porcentagem) da bateria).*");
    static final Pattern ST_CHARGING = Pattern.compile("^(?:(?:o |a |meu |minha |o meu |a minha )?(?:celular|aparelho|telefone|bateria) )?(?:esta|ta) (?:carregando|carregad[oa]|no carregador|na tomada)$");
    static final Pattern ST_MEMORY = Pattern.compile(".*(?:ram (?:livre|disponivel|sobrando|em uso|usada)|(?:quanta|quanto|qual|como) (?:de |e |esta |ta |tem )?(?:a )?(?:memoria )?ram|memoria ram (?:livre|disponivel)|quant[oa] (?:de |tem de )?memoria (?:esta |ta |tem |eu tenho )?(?:livre|disponivel|sobrando)).*");
    static final Pattern ST_STORAGE = Pattern.compile(".*(?:espaco livre|espaco (?:no|do|sobrando no) (?:celular|aparelho|telefone)|armazenamento (?:livre|disponivel|sobrando)|(?:quanto|quanta|qual|como) (?:de |e |esta |ta |tem )?(?:o )?armazenamento).*");
    static final Pattern ST_NETWORK = Pattern.compile(".*(?:(?:tem|estou|to|esta|ta|estamos) (?:com )?(?:internet|conectado|conectada|online|wi[ -]?fi)|(?:como|qual) (?:esta |ta |e )?(?:a |o )?(?:minha |meu )?(?:internet|conexao|wi[ -]?fi|rede)(?: agora)?$|(?:wi[ -]?fi|internet) (?:esta|ta) (?:ligad[oa]|conectad[oa]|funcionando)).*");

    /** "como está a bateria" → battery. Only these question shapes count, so "como funciona a internet" is not a status query. */
    static String status(String t) {
        if (ST_HEADSET.matcher(t).matches()) return "headset";
        if (ST_THERMAL.matcher(t).matches()) return "thermal";
        if (ST_CHARGING.matcher(t).matches()) return "battery";
        if (!STATUS_CUE.matcher(t).matches()) return null;
        if (ST_BATTERY.matcher(t).matches()) return "battery";
        if (ST_MEMORY.matcher(t).matches()) return "memory";
        if (ST_STORAGE.matcher(t).matches()) return "storage";
        if (ST_NETWORK.matcher(t).matches()) return "network";
        return null;
    }

    static String panel(String word) {
        if (word == null) return "geral";
        switch (word.replace(" ", "").replace("-", "")) {
            case "wifi": case "internet": return "wifi";
            case "sons": case "som": return "som";
            case "brilho": case "tela": return "tela";
            case "gps": case "localizacao": return "localização";
            case "apps": case "aplicativos": return "aplicativos";
            case "rede": case "dadosmoveis": return "rede";
            case "notificacoes": return "notificações";
            case "seguranca": return "segurança";
            default: return word;
        }
    }

    /** The command in this utterance, or null when it is not one of these exact forms. */
    public static Command parse(String normalized) {
        String raw = Text.fold(normalized == null ? "" : normalized).trim().replaceAll("\\s+", " ");
        if (raw.isEmpty() || raw.length() > 4200) return null;
        raw = spotify(raw);
        Command c = exact(raw);
        String plain = polite(raw);
        if (c == null && !plain.equals(raw)) c = exact(plain);
        return c != null ? c : open(Entities.digits(plain));
    }

    /** "toca djavan no spotify" is heard as "toca djavanos potife": the ending gives back the "no" the recognizer joined. */
    static String spotify(String t) {
        return t.contains("potif") ? t.replaceFirst("^(toc[ae]r?|coloc[ae]r?|bot[ae]r?|poe) (.{2,60}?)(?: no| nos| os|(?<=n)n?os|os) (?:es|s)?potif[a-z]*$", "$1 $2 no spotify") : t;
    }

    /** "você pode abrir … pra mim, por favor" → "abrir …": courtesy around a request changes nothing in it. */
    static String polite(String t) {
        String p = t.replaceFirst("^(abr[ae]|abrir) (?:ai |la |logo )?(?:(?:para|pra) mim )?(?=[oa] |[a-z0-9])", "$1 ").replaceFirst("^(abr[ae]|abrir) (o|a) (?:meu|minha) ", "$1 $2 ").replaceFirst("^(?:por favor|por gentileza|elonext),? ", "").replaceFirst("^(?:voce )?(?:pode|consegue|poderia) (?:me )?(?=[a-z]+[aei]r\\b)", "")
            .replaceFirst(",? (?:por favor|por gentileza|(?:para|pra) mim|ai)$", "").replaceFirst(",? (?:por favor|(?:para|pra) mim)$", "").trim();
        return p.isEmpty() ? t : p;
    }

    /** Opens the app with exactly this label (the owner chose it among the ones offered). */
    public static Command openApp(String label) { return new Command(Kind.OPEN_APP, Collections.singletonMap("app", label), false); }

    /** The dialer with this number, always confirmed first. */
    public static Command dial(String number) { return new Command(Kind.DIAL, Collections.singletonMap("number", number.replace(" ", "")), true); }

    private static Command open(String t) {
        Matcher m = OPEN.matcher(t);
        if (!m.matches()) return null;
        String app = m.group(1).trim();
        return app.isEmpty() || NOT_APPS.contains(app) ? null : new Command(Kind.OPEN_APP, Collections.singletonMap("app", app), false);
    }

    /** A text for Android's own list of who receives it. */
    public static Command share(String text) { return of(Kind.SHARE, "text", text); }

    /** A message ready to send in WhatsApp; the owner picks the conversation and sends. */
    public static Command chat(String name, String text) { return of(Kind.CHAT, "app", "whatsapp", "name", name, "text", text); }

    /** An address this app itself found, like the page of a headline. */
    public static Command site(String url) { return of(Kind.SITE, "url", url); }

    static Command of(Kind k, String... pairs) {
        Map<String, String> a = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) if (pairs[i + 1] != null) a.put(pairs[i], pairs[i + 1]);
        return new Command(k, a, false);
    }

    /** A look through the camera with a question the caller already understood; {@code lens} null keeps the one in use. */
    public static Command look(String question, String lens) { return of(Kind.VISION, "action", "look", "lens", lens, "question", question); }

    /** The phone actions added in IA PRO; {@code raw} keeps number words ("Sete de Setembro"), {@code t} has them as digits. */
    private static Command direct(String raw, String t) {
        Matcher m;
        if ((m = TORCH.matcher(t)).matches()) return of(Kind.TORCH, "state", m.group(1) != null ? "on" : "off");
        if ((m = SWITCH.matcher(t)).matches()) {
            String w = m.group(3), panel = w.startsWith("wi") ? "wifi" : w.equals("bluetooth") || w.equals("bt") ? "bluetooth" : w.equals("gps") || w.equals("localizacao") ? "localização" : w.contains("perturb") || w.contains("foco") || w.contains("silencioso") ? "não perturbe" : w.startsWith("modo") ? "modo avião" : "internet";
            boolean on = m.group(1) != null;
            String[] name = SWITCH_NAMES.get(panel);
            return of(Kind.SETTINGS, "panel", panel, "state", on ? "on" : "off", "note", "O Android não deixa um aplicativo " + (on ? "ligar " : "desligar ") + name[0]
                + " sozinho: abri o painel " + name[1] + " para você tocar.");
        }
        if (LOOK_CLOSE.matcher(t).matches()) return of(Kind.VISION, "action", "close");
        if (LOOK_PRESENCE.matcher(t).matches()) return of(Kind.VISION, "action", "presence", "lens", "front");
        Matcher signs = LOOK_SIGNS.matcher(t);
        if (signs.matches()) return of(Kind.VISION, "action", signs.group(1) != null ? "gestures_on" : "gestures_off");
        if (LOOK_SWITCH.matcher(t).matches()) return of(Kind.VISION, "action", "switch");
        if (LOOK_FRONT.matcher(t).matches()) return of(Kind.VISION, "action", "look", "lens", "front");
        if ((m = LOOK_BACK.matcher(raw)).matches()) return of(Kind.VISION, "action", "look", "lens", raw.matches("(?:olh|abr|lig|ativ|us).*") ? "back" : null, "question", m.group(1));
        if (LOOK_VAGUE.matcher(t).matches()) return of(Kind.VISION, "action", "look", "vague", "true", "question", t);   // the camera answers it as "o que é isso?" (PointedObject)
        if (LOOK_READ.matcher(t).matches()) return of(Kind.VISION, "action", "read");
        if ((m = SOUND.matcher(t)).matches()) {
            String about = m.group(1) == null ? null : tech.elonext.ai.voice.AmbientSounds.asked(m.group(1));
            if (m.group(1) == null || about != null) return of(Kind.SOUND, "about", about);
        }
        if ((m = SCREEN_LOOK.matcher(t)).matches()) return of(Kind.SCREEN_LOOK, "action", m.group(1) != null || m.group(2) != null ? "read" : "look");
        if (CAMERA.matcher(t).matches()) return of(Kind.CAMERA);
        if (PRINT.matcher(t).matches())
            return of(Kind.EXPLAIN, "text", "O Android não deixa um aplicativo tirar print por você: aperte os botões de ligar e de baixar o volume juntos. Se quiser, diga \"o que tem na minha tela\" que eu leio uma vez.");
        if ((m = VOLUME_TO.matcher(t)).matches()) {
            int v = m.group(2) != null ? 100 : m.group(3) != null ? 0 : m.group(4) != null ? 50 : Integer.parseInt(m.group(1));
            if (v > 100) return of(Kind.EXPLAIN, "text", "O volume vai de 0 a 100 por cento. Quanto você quer?");
            return volumeBy(t, v);
        }
        if (BRIGHTNESS.matcher(t).matches() && !t.equals("brilho")) return of(Kind.SETTINGS, "panel", "brilho", "level", level(t));
        if ((m = MEDIA_SEARCH.matcher(raw)).matches()) return media(m.group(3), m.group(2), m.group(1) != null);
        if ((m = MEDIA_SEARCH2.matcher(raw)).matches())
            return m.group(1) != null ? media(m.group(1), m.group(2), false) : media(m.group(3), m.group(5), m.group(4) != null);
        String url = raw.replace(" ponto ", ".").replace(" barra ", "/");
        if ((m = SITE.matcher(url)).matches()) return of(Kind.SITE, "url", "https://" + m.group(1).replaceFirst("^https?://", ""));
        if ((m = SITE_NAME.matcher(raw)).matches()) return of(Kind.WEB_SEARCH, "query", "site oficial " + m.group(1).trim());
        if ((m = NAVIGATE.matcher(raw)).matches() && !NOT_PLACE.matcher(m.group(2)).matches()) return of(Kind.NAVIGATE, "place", m.group(2).trim());
        if ((m = SHARE.matcher(raw)).matches())
            return m.group(1) != null ? of(Kind.SHARE, "text", m.group(1).trim())
                : of(Kind.EXPLAIN, "text", "Qual texto você quer compartilhar?", "ask", "compartilha o texto ");
        if ((m = CALL_WHO.matcher(t)).matches())
            return of(Kind.EXPLAIN, "text", m.group(1) == null ? "Para quem você quer ligar? Diga o nome ou o número." : "Para quem é a mensagem? Diga o nome ou o número.",
                "ask", m.group(1) == null ? "liga para " : "manda mensagem para ");
        return null;
    }

    /** "aumenta" and "diminui" by a step, or the percentage; null when none was said. */
    private static String level(String t) {
        Matcher n = Pattern.compile("\\b(\\d{1,3})\\b").matcher(t);
        if (n.find()) return Integer.parseInt(n.group(1)) > 100 ? null : n.group(1);
        return t.endsWith("maximo") ? "100" : t.endsWith("minimo") ? "1" : t.endsWith("metade") ? "50" : t.matches("(?:aument|sob|sub|clar).*") ? "up" : t.matches("(?:redu|dimin|baix|abaix).*") ? "down" : null;
    }

    private static Command media(String player, String query, boolean play) {
        return of(Kind.MEDIA_SEARCH, "app", player.startsWith("spotif") ? "spotify" : player.endsWith("music") ? "youtube_music" : "youtube", "query", query.trim(), "play", String.valueOf(play));
    }

    /**
     * The same command with its free text as the owner typed it (accents, capitals, punctuation), when those words are
     * found in {@code original}; the folded text is kept otherwise.
     */
    public static Command asTyped(Command c, String original) {
        if (c == null || original == null) return c;
        if (c.kind == Kind.TOUCH || c.kind == Kind.REPLY || c.kind == Kind.CHAT || c.kind == Kind.EMAIL) {
            Command typed = PhoneWords.parse(original);
            return typed != null && typed.kind == c.kind ? typed : c;
        }
        String key = c.kind == Kind.NAVIGATE ? "place" : c.kind == Kind.SHARE ? "text" : c.kind == Kind.MEDIA_SEARCH || c.kind == Kind.WEB_SEARCH || c.kind == Kind.SITE ? "query" : c.kind == Kind.VISION ? "question" : c.kind == Kind.CONTACT ? "text" : c.kind == Kind.HOME ? "name" : null;
        if (key == null || c.arg(key) == null) return c;
        Command said = parse(original);   // before abbreviations were expanded: "tá" stays "tá" in a message
        boolean longer = c.kind == Kind.NAVIGATE && said != null && said.arg(key) != null && said.arg(key).startsWith(c.arg(key) + " ");   // the place was already cut at its clause
        if (said != null && said.kind == c.kind && said.arg(key) != null && !longer) c = c.with(key, said.arg(key));
        StringBuilder re = new StringBuilder();
        for (String w : c.arg(key).split("[^a-z0-9]+")) if (!w.isEmpty()) re.append(re.length() == 0 ? "" : "[^a-z0-9]+").append(w);
        if (re.length() == 0) return c;
        Matcher m = Pattern.compile("(?<![a-z0-9])" + re + "(?![a-z0-9])" + ("text".equals(key) ? "[^a-z0-9]*$" : "")).matcher(Text.foldSameLength(original));
        return m.find() ? c.with(key, original.substring(m.start(), m.end()).trim()) : c;
    }

    /** A request to the house; locks, gates, the garage and the alarm ask for the owner's confirmation. */
    public static Command home(Map<String, String> args) { return new Command(Kind.HOME, args, tech.elonext.ai.home.HomePhrases.sensitive(args)); }

    /** "Abre as configurações", without saying whose: ELONEXT's inside it, the phone's when another app is in front. */
    public static Command where(Command c, boolean inside) { return !inside && "either".equals(c.arg("whose")) ? of(Kind.SETTINGS, "panel", "geral") : c; }

    private static Command exact(String raw) {
        String t = Entities.digits(raw);
        Matcher m;
        if ((m = SCREEN.matcher(t)).matches())
        {
            Command own = new Command(Kind.SCREEN, Collections.singletonMap("screen", m.group(2) != null ? "Início" : screen(m.group(1))), false);
            return "configuracoes".equals(m.group(1)) || "ajustes".equals(m.group(1)) ? own.with("whose", "either") : own;
        }
        if ((m = PROFILE.matcher(t)).matches()) {
            String w = m.group(1), p = w.startsWith("trab") ? "WORK" : w.startsWith("desc") ? "REST" : w.startsWith("econ") ? "ECONOMIC"
                : w.equals("gamer") || w.equals("jogo") ? "GAMER" : w.startsWith("auto") ? "AUTO" : w.startsWith("avanc") || w.equals("maximo") ? "ADVANCED" : "SMART";
            Map<String, String> a = new LinkedHashMap<>();
            a.put("profile", p);
            a.put("label", "WORK".equals(p) ? "trabalho" : "REST".equals(p) ? "descanso" : "ECONOMIC".equals(p) ? "economia" : "GAMER".equals(p) ? "gamer"
                : "AUTO".equals(p) ? "automático" : "ADVANCED".equals(p) ? "avançado" : "inteligente");
            return new Command(Kind.PROFILE, a, false);
        }
        Command inside = InsideApps.parse(polite(raw));   // before the general search and the app names, which would take part of it
        if (inside != null) return inside;
        Command chat = PhoneWords.chat(raw);   // before the SMS forms, which would take "João no telegram" as the name
        if (chat != null) return chat;
        Command direct = direct(raw, t);
        if (direct != null) return direct;
        Map<String, String> house = tech.elonext.ai.home.HomePhrases.parse(t, false);
        if (house != null) return home(house);
        if (t.contains("alarme") && (m = ALARM.matcher(t)).matches()) {
            int h = Integer.parseInt(m.group(1)), min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            if ("tarde".equals(m.group(3)) || "noite".equals(m.group(3))) { if (h < 12) h += 12; }
            if (h > 23 || min > 59) return null;
            Map<String, String> a = new LinkedHashMap<>();
            a.put("hour", String.valueOf(h)); a.put("minute", String.format(Locale.ROOT, "%02d", min));
            return new Command(Kind.ALARM, a, false);
        }
        if ((m = TIMER.matcher(t)).matches()) {
            long n = Long.parseLong(m.group(1));
            long s = m.group(2).startsWith("hora") ? n * 3600 : m.group(2).startsWith("minuto") ? n * 60 : n;
            if (s < 1 || s > 24 * 3600) return null;
            return new Command(Kind.TIMER, Collections.singletonMap("seconds", String.valueOf(s)), false);
        }
        if ((m = DIAL.matcher(t)).matches()) {
            String number = m.group(1).replaceAll("[^0-9+]", "");
            // 190, 192, 193…: the dialer opens with the number and the person presses call, like any other.
            if (number.length() != 3 && number.replace("+", "").length() < 7 || number.length() > 16) return null;
            return new Command(Kind.DIAL, Collections.singletonMap("number", number), true);
        }
        if ((m = SMS.matcher(t)).matches()) {
            String number = m.group(1).replaceAll("[^0-9+]", "");
            if (number.replace("+", "").length() < 7 || number.length() > 16) return null;
            return new Command(Kind.SMS, Collections.singletonMap("number", number), true);
        }
        if ((m = EVENT.matcher(t)).matches()) {
            String kind = m.group(1), rest = m.group(2) == null ? "" : m.group(2).trim();
            String word = "reuniao".equals(kind) ? "reunião" : kind;
            String title = rest.isEmpty() ? word : ("reuniao".equals(kind) || "consulta".equals(kind) || "encontro".equals(kind) ? word + " " + rest : rest);
            Map<String, String> a = new LinkedHashMap<>();
            a.put("title", Character.toUpperCase(title.charAt(0)) + title.substring(1));
            a.put("when", m.group(3).replaceFirst("^(?:para|pra) ", ""));
            return new Command(Kind.EVENT, a, true);
        }
        if ((m = CONTACT_TEXT.matcher(raw)).matches()) {
            if (NOT_CONTACTS.contains(m.group(1))) return null;   // "manda mensagem pra mim dizendo …" is not a contact
            Map<String, String> a = new LinkedHashMap<>();
            a.put("action", "sms");
            a.put("name", m.group(1));
            a.put("text", m.group(2).trim());
            return new Command(Kind.CONTACT, a, true);
        }
        if ((m = CONTACT.matcher(t)).matches() && !NOT_CONTACTS.contains(m.group(2))) {
            Map<String, String> a = new LinkedHashMap<>();
            a.put("action", m.group(1) != null ? "dial" : "sms");
            a.put("name", m.group(2));
            return new Command(Kind.CONTACT, a, true);
        }
        if ((m = SETTINGS.matcher(t)).matches()) return new Command(Kind.SETTINGS, Collections.singletonMap("panel", panel(m.group(1))), false);
        if ((m = MEDIA.matcher(t)).matches()) {
            String action = m.group(1) != null || m.group(2) != null ? "pause" : m.group(3) != null || m.group(4) != null ? "play" : m.group(5) != null ? "next" : "previous";
            return new Command(Kind.MEDIA, Collections.singletonMap("action", action), false);
        }
        if ((m = VOLUME.matcher(t)).matches())
            return new Command(Kind.VOLUME, Collections.singletonMap("direction", m.group(1) != null ? "up" : m.group(2) != null ? "down" : "mute"), false);
        String what = status(t);
        if (what != null) return new Command(Kind.STATUS, Collections.singletonMap("what", what), false);
        if ((m = SEARCH.matcher(t)).matches() || (m = SEARCH2.matcher(t)).matches())
            return new Command(Kind.WEB_SEARCH, Collections.singletonMap("query", m.group(1).trim()), false);
        return PhoneWords.parse(raw);
    }

    /** Words that follow "abra" without naming an app ("abra a porta", "abra um lembrete" belong elsewhere). */
    static final Set<String> NOT_APPS = new HashSet<>(Arrays.asList("porta", "janela", "um lembrete", "lembrete", "a porta", "o arquivo", "arquivo", "mente", "o jogo"));

    /** Outcome of finding an app by spoken name. */
    public static final class AppMatch {
        public final String label, pkg; public final List<String> alternatives;
        AppMatch(String label, String pkg, List<String> alternatives) { this.label = label; this.pkg = pkg; this.alternatives = alternatives; }
        public boolean found() { return pkg != null; }
    }

    /** What people say or what the recognizer writes → the names the app may have on the phone, best first. */
    private static final Map<String, List<String>> NICK = new HashMap<>();
    /** Names that came with a signed update of the owner's central. Only another way to say an app; the built-in ones win. */
    private static volatile Map<String, String> moreNames = Collections.emptyMap();
    public static void setMoreNames(Map<String, String> saidToLabel) { moreNames = Collections.unmodifiableMap(new HashMap<>(saidToLabel)); }
    private static List<String> nicknames(String want) {
        List<String> own = NICK.get(want);
        String more = own == null ? moreNames.get(want) : null;
        return more == null ? own : Collections.singletonList(more);
    }
    private static void nick(String labels, String... said) { for (String s : said) NICK.put(s, Arrays.asList(labels.split("\\|"))); }
    static {
        nick("free fire|free fire max", "ff", "f f", "efe efe", "efi efi", "effe effe", "efefe", "fri fire", "free faire", "frifaire", "fri faire", "fre fire", "free fair", "frifas", "freefire", "fogo gratis",
            "free fires", "fee fire", "free fear", "free fearing", "free feed", "free fee", "feefee", "fi fire", "free faier", "fri faier", "uff", "frifiri", "fri firi");
        nick("free fire max", "ff max", "ffm", "efe efe max", "efi efi max", "fri fire max", "free faire max", "freefire max", "free fire maximo");
        // The last lines of WhatsApp and Free Fire are what the recognizer wrote for them in T67 (docs/TEST_REPORT.md).
        nick("whatsapp", "zap", "zapzap", "zap zap", "zapsap", "zap sap", "uatizap", "uotizapi", "watizap", "zapi", "uats", "uatsap", "uatzap", "uotsap", "uotizap", "whats", "whats app", "watsapp", "wpp",
            "wp", "w p", "w p p", "wwp", "wpc", "dablio pe pe", "dabliu pe pe", "dablio p p", "dabliu p p", "what s app", "what s up", "whats up", "whatsup", "what app", "whatsapps",
            "ozap", "o zap", "zaps", "zape", "zapy", "zappy", "zapi zapi", "os api", "usar", "uats app", "uatizapi", "zapi zap", "whatsapp messenger");
        nick("whatsapp business", "zap business", "whats business", "zap comercial");
        nick("instagram", "insta", "ig", "instagran", "ista", "instra");
        nick("facebook", "face", "feice", "feicebuque", "feisbuque", "fb");
        nick("youtube", "yt", "iutube", "iutubi", "you tube", "iu tube", "youtubi");
        nick("youtube music|yt music", "yt music", "iutube music", "youtube musica");
        nick("tiktok|tik tok", "tik tok", "tiktok", "tique toque", "tic toc", "tik tock", "teco teco", "ttk", "tktk");
        nick("nubank|nu", "nu", "nu bank", "nubanco", "nu banco", "roxinho");
        nick("spotify", "potife", "potifei", "spotifai", "espotifai", "spotfy", "espotify");
        nick("telegram", "telegran", "telegrama", "tele");
        nick("maps|google maps|mapas", "mapa", "mapas", "maps", "google mapas", "google maps", "gps");
        nick("chrome|google chrome", "chrome", "cromo", "google chrome", "crome", "navegador");
        nick("play store|google play store|google play", "play store", "playstore", "loja de aplicativos", "google play", "play");
        nick("ifood", "i food", "ai food", "aifood");
        nick("discord", "discordi", "disco rd", "disc", "dis");
        nick("mercado livre", "ml", "mercado livri", "meli");
        nick("kwai", "kuai", "cuai", "kwaii");
        nick("x|twitter", "twitter", "tuiter");
        nick("messenger", "mensenger", "messenger do facebook");
        nick("netflix", "netiflix", "netflics");
        nick("gmail", "g mail", "gimeil", "gemeil");
        nick("galeria|fotos|google fotos", "galeria", "fotos", "album");
        nick("camera", "camera");
    }

    /**
     * Finds the installed app the person named: exact label, then a known nickname, then a label that starts with or
     * contains every word of the name, then its initials. Several equally good labels are returned as alternatives (the
     * person is asked), never picked at random. A name that only resembles a label opens it when a single long label is one
     * letter away; anything less certain is asked too.
     */
    public static AppMatch matchApp(String name, Map<String, String> apps) {
        String want = Text.fold(name).trim();
        List<String> exact = new ArrayList<>(), prefix = new ArrayList<>(), words = new ArrayList<>(), initials = new ArrayList<>();
        boolean acronym = want.length() >= 2 && want.matches("[a-z]+");
        List<String> nick = nicknames(want);
        for (String label : apps.keySet()) {
            String l = Text.fold(label).trim();
            if (l.equals(want)) exact.add(label);
            else if (l.startsWith(want + " ") || l.replace(" ", "").equals(want.replace(" ", ""))) prefix.add(label);
            else if (Arrays.stream(want.split(" ")).allMatch(w -> (" " + l + " ").contains(" " + w + " "))) words.add(label);
            else if (acronym && initialsOf(l).equals(want)) initials.add(label);
        }
        if (exact.isEmpty() && nick != null)
            for (String target : nick)
                for (String label : apps.keySet()) if (Text.fold(label).trim().equals(target)) return new AppMatch(label, apps.get(label), Collections.<String>emptyList());
        // The initials ("ff" = Free Fire) only count when no label matched the words themselves.
        for (List<String> tier : Arrays.asList(exact, prefix, words, initials)) {
            if (tier.size() == 1) return new AppMatch(tier.get(0), apps.get(tier.get(0)), Collections.<String>emptyList());
            if (tier.size() > 1) { Collections.sort(tier); return new AppMatch(null, null, tier); }
        }
        return resembling(want.replace(" ", ""), apps);
    }

    /**
     * The installed app inside a longer request, with what has to be said about the rest: "whatsapp e o free fire" (Android
     * shows one app at a time), "zap da minha mãe" and "conversa no whatsapp" (which conversation is the owner's choice).
     * Only a messenger is opened for somebody's name: "o insta do meu primo" is not this phone's. Null when no part names an app.
     */
    public static String[] appInside(String name, Map<String, String> apps) {
        String t = Text.fold(name).trim();
        String[] two = t.split(" e (?:depois )?(?:o |a )?");
        if (two.length == 2 && saysApp(two[0], apps) && saysApp(two[1], apps))
            return new String[] {two[0], " Só cabe um aplicativo na frente por vez: peça " + matchApp(two[1], apps).label + " quando quiser."};
        Matcher m = Pattern.compile("^(?:(?:conversa|chat|mensagens?|grupo|status)(?: [a-z ]{0,30})? (?:no|do|pelo) (.+)|(.+?) (da|do|com|na conversa|no grupo) .+)$").matcher(t);
        if (!m.matches()) return null;
        String app = m.group(1) != null ? m.group(1) : m.group(2);
        if (m.group(3) != null && m.group(3).startsWith("d") && !(saysApp(app, apps) && Text.fold(matchApp(app, apps).label + "").matches(".*(?:whatsapp|telegram|messenger|signal).*"))) return null;
        return saysApp(app, apps) ? new String[] {app, " A conversa ou a tela dentro dele é você que escolhe."} : null;
    }

    // ---- what the recognizer writes instead of the order (T67) ----

    /** "abre" heard as "abri", "abriu", "aria"; "acende" as "acendi": only the last vowel of the imperative is lost. */
    private static final String HEARD_OPEN = "abr[aeiou]|abri[ouv]|abrir|abriiu|abrio|abra?em?|a bri|aria|abrimos|abre se";
    private static final Pattern MISHEARD_OPEN = Pattern.compile("^(.{0,24}?)\\b(?:" + HEARD_OPEN + ") (?:(?:ai|la|logo|(?:para|pra) mim|so) )?(?:(?:o|a|os|as|um|uma|no|na|u|ao) )?(?:(?:meu|minha) )?(?:(?:app|aplicativo) )?(?:d[oa] )?([a-z0-9][a-z0-9 .+&-]{0,40}?)(?: (?:ai|agora|logo|(?:para|pra) mim|por favor|por gentileza))*$");
    /** What may come before the order: a call, courtesy, or the assistant's name as the recognizer spells it. */
    private static final Pattern CALLED = Pattern.compile("^(?:(?:ei|hey|oi|ai|ola|ok|entao|agora|por favor|it|i t|e t|et|e te|te|i te|aite|ite|[a-z]*(?:lon|lun|eun|eon|nex|nes|nec)[a-z]*(?: (?:next|nest|neste|nesti|ste|este|te|que))*|p?elo[a-z]*(?: (?:next|nest|neste|nesti|ste|este|te|que))*|elock|elooneste|euneste|eloneque|jarvis|javis)[ ,.]*)*$");
    private static final Map<String, String> HEARD_VERB = new HashMap<>();
    static {
        for (String w : new String[] {"acendi", "acendeu", "acendia"}) HEARD_VERB.put(w, "acende");
        for (String w : new String[] {"apagui", "apagou"}) HEARD_VERB.put(w, "apaga");
        for (String w : new String[] {"aumento", "aumentou", "almenta"}) HEARD_VERB.put(w, "aumenta");
        for (String w : new String[] {"diminui u", "diminuiu"}) HEARD_VERB.put(w, "diminui");
        for (String w : new String[] {"abaixou", "abaixo"}) HEARD_VERB.put(w, "abaixa");
        for (String w : new String[] {"desligou", "desligo"}) HEARD_VERB.put(w, "desliga");
        for (String w : new String[] {"pausou", "pauso"}) HEARD_VERB.put(w, "pausa");
    }

    /** "aumenta o volume em 25%" adds to what there is; "aumenta para 25%" and "volume em 25%" set it. */
    static Command volumeBy(String t, int v) {
        Matcher m = Pattern.compile("^(?:(aument|sob|sub)|(?:abaix|baix|diminu|reduz))\\S* .*\\bem \\d{1,3}\\b.*").matcher(t);
        return m.matches() ? of(Kind.VOLUME, "direction", m.group(1) != null ? "up" : "down", "percent", String.valueOf(v)) : of(Kind.VOLUME, "direction", "set", "percent", String.valueOf(v));
    }

    /**
     * The order behind a sentence the recognizer wrote with a neighbouring form of the verb ("abri o WhatsApp", "Elonest
     * abriu o Free Fire"). It is an order only when everything else fits: nothing before the verb but a call, and after it
     * the name of an installed app or an exact, reversible phone command. Null otherwise: "ela abriu o WhatsApp" and "eu
     * abri a conta" stay what they are.
     */
    public static Command misheard(String said, Map<String, String> apps) {
        String t = Text.fold(latin(said == null ? "" : said)).replaceAll("[^a-z0-9 .+&-]", " ").replaceAll("[ .]+$|(?<![a-z0-9])\\.|\\.(?= |$)", " ").trim().replaceAll("\\s+", " ");
        if (t.isEmpty() || t.length() > 90) return null;
        Matcher m = MISHEARD_OPEN.matcher(t);
        if (m.matches() && CALLED.matcher(m.group(1).trim()).matches()) {
            boolean asks = said.trim().endsWith("?") && t.contains("abriu");   // "abriu o WhatsApp?" asks whether it opened
            String app = soundsLike(said, m.group(2).trim());
            if (!asks && !NOT_APPS.contains(app) && apps != null && saysApp(app, apps) && matchApp(app, apps).found()) return openApp(app);
        }
        int space = t.indexOf(' ');
        String verb = space < 0 || said.trim().endsWith("?") ? null : HEARD_VERB.get(t.substring(0, space));
        Command c = verb == null ? null : exact(verb + t.substring(space));
        return c != null && !c.sensitive && (c.kind == Kind.TORCH || c.kind == Kind.VOLUME || c.kind == Kind.MEDIA) ? c : null;
    }

    /**
     * Like {@link #misheard}, for a sentence already understood as a request to the phone: the app does not have to be
     * installed, so the owner hears "não encontrei" with the name instead of "ainda não sei fazer isso".
     */
    public static Command misheardOpen(String said) {
        String t = Text.fold(latin(said == null ? "" : said)).replaceAll("[^a-z0-9 .+&-]", " ").trim().replaceAll("[ .]+$", "").replaceAll("\\s+", " ");
        Matcher m = MISHEARD_OPEN.matcher(t);
        return m.matches() && !said.trim().endsWith("?") && CALLED.matcher(m.group(1).trim()).matches() && !NOT_APPS.contains(m.group(2).trim()) && m.group(2).trim().split(" ").length <= 3 ? openApp(m.group(2).trim()) : null;
    }

    /** Short orders sometimes come out in Cyrillic from the multilingual recognizer ("Абрію зап"): the same sounds in our letters. */
    static String latin(String s) {
        boolean any = false;
        for (int i = 0; i < s.length() && !any; i++) any = Character.UnicodeBlock.of(s.charAt(i)) == Character.UnicodeBlock.CYRILLIC;
        if (!any) return s;
        String from = "абвгґдежзиійїклмнопрстуфхцчшщыэюяєъь";
        String[] to = {"a", "b", "v", "g", "g", "d", "e", "j", "z", "i", "i", "i", "i", "c", "l", "m", "n", "o", "p", "r", "s", "t", "u", "f", "r", "ts", "tch", "ch", "ch", "i", "e", "iu", "ia", "e", "", ""};
        StringBuilder b = new StringBuilder();
        for (char ch : s.toLowerCase(Locale.ROOT).toCharArray()) { int k = from.indexOf(ch); if (k < 0) b.append(ch); else b.append(to[k]); }
        return b.toString().replaceAll("^abriv? ?", "abri ").replaceAll("^abri iu(?= )", "abriu");
    }

    /**
     * A sentence that came in Cyrillic was never dictated in Cyrillic by this owner, so after "abri" the sound is enough:
     * "ватсап", "а чи запи" and "вашап" are how the recognizer spells WhatsApp when it picks the wrong alphabet.
     */
    private static String soundsLike(String said, String app) {
        if (said.chars().noneMatch(c -> Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CYRILLIC)) return app;
        String s = app.replace(" ", "");
        return s.matches(".*(?:[zsj]|ch)ap.*") ? "whatsapp" : s.matches("i?ut[su]{0,2}[ou]?b.*") ? "youtube" : s.matches("fr[ie]{1,2}f[aei].*") ? "free fire" : app;
    }

    /** True when the name is a nickname or the words of an installed label, not only something that resembles one. */
    static boolean saysApp(String name, Map<String, String> apps) {
        String want = Text.fold(name).trim();
        List<String> nick = nicknames(want);
        for (String label : apps.keySet()) {
            String l = Text.fold(label).trim();
            if (l.equals(want) || l.replace(" ", "").equals(want.replace(" ", "")) || want.length() >= 4 && l.startsWith(want + " ") || nick != null && nick.contains(l)) return true;
        }
        return false;
    }

    private static AppMatch resembling(String want, Map<String, String> apps) {
        List<String> near = new ArrayList<>();
        int best = 9;
        if (want.length() >= 4)
            for (String label : apps.keySet()) {
                String l = Text.fold(label).replace(" ", "");
                int limit = want.length() >= 7 ? 2 : 1, d;
                if (l.length() < 4 || !want.replaceAll("[^0-9]", "").equals(l.replaceAll("[^0-9]", "")) || (d = distance(want, l, limit)) > limit) continue;
                near.add(label);
                best = Math.min(best, d);
            }
        if (near.size() == 1 && best == 1 && want.length() >= 6) return new AppMatch(near.get(0), apps.get(near.get(0)), Collections.<String>emptyList());
        Collections.sort(near);
        return new AppMatch(null, null, near.size() > 3 ? near.subList(0, 3) : near);
    }

    /** Letters to insert, remove, change or swap to get from one word to the other; stops caring above {@code limit}. */
    static int distance(String a, String b, int limit) {
        if (Math.abs(a.length() - b.length()) > limit) return limit + 1;
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++)
            for (int j = 1; j <= b.length(); j++) {
                int same = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j], d[i][j - 1]) + 1, d[i - 1][j - 1] + same);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
            }
        return d[a.length()][b.length()];
    }

    /** "free fire max" → "ffm": the first letter of each word of a label with two or more words, else "". */
    static String initialsOf(String foldedLabel) {
        String[] w = foldedLabel.split("[^a-z0-9]+");
        StringBuilder b = new StringBuilder();
        for (String x : w) if (!x.isEmpty()) b.append(x.charAt(0));
        return b.length() >= 2 ? b.toString() : "";
    }

    static String human(int seconds) {
        if (seconds % 3600 == 0) return seconds / 3600 + (seconds == 3600 ? " hora" : " horas");
        if (seconds % 60 == 0) return seconds / 60 + (seconds == 60 ? " minuto" : " minutos");
        return seconds + (seconds == 1 ? " segundo" : " segundos");
    }
}
