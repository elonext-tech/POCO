package tech.elonext.ai.core;

import java.util.regex.*;

/** Jokes, tongue twisters, riddles and photo captions: folk texts and lines of ours, told in turn, with no model. */
final class Fun {
    private static final String[] JOKES = {
        "O que o zero disse para o oito? Bonito cinto!",
        "Por que o livro de matemática vive triste? Porque está cheio de problemas.",
        "O que o pato disse para a pata? Vem quá!",
        "Por que a planta não foi à festa? Porque estava de raiz presa em casa.",
        "Qual é o cúmulo da rapidez? Fechar a gaveta com a chave dentro.",
        "O que a parede disse para a outra parede? A gente se encontra no canto.",
        "Por que o computador foi ao médico? Porque estava com vírus.",
        "O que é um pontinho verde no canto da sala? Uma ervilha de castigo.",
        "Por que o relógio foi para a diretoria? Porque tomou muito tempo da aula.",
        "Qual é o doce preferido do átomo? Pé de moléculas.",
        "O que o tomate foi fazer no banco? Tirar extrato."};
    private static final String[] TWISTERS = {
        "O rato roeu a roupa do rei de Roma. Agora três vezes, bem rápido!",
        "Três pratos de trigo para três tigres tristes. Tente dizer cinco vezes sem parar!",
        "O sapo dentro do saco, o saco com o sapo dentro, o sapo batendo papo e o papo soltando vento.",
        "Num ninho de mafagafos há sete mafagafinhos. Quem os desmafagafizar, bom desmafagafizador será.",
        "A aranha arranha a rã, a rã arranha a aranha. Nem a aranha arranha a rã, nem a rã arranha a aranha.",
        "Pedro tem o peito preto, o peito de Pedro é preto. Quem disser que o peito de Pedro é preto tem o peito mais preto que o peito de Pedro."};
    private static final String[] RIDDLES = {
        "O que é, o que é: quanto mais se tira, maior fica? Resposta: o buraco.",
        "O que é, o que é: tem dentes mas não morde? Resposta: o pente.",
        "O que é, o que é: cai em pé e corre deitada? Resposta: a chuva.",
        "O que é, o que é: tem coroa mas não é rei, tem escama mas não é peixe? Resposta: o abacaxi.",
        "O que é, o que é: anda com os pés na cabeça? Resposta: o piolho.",
        "O que é, o que é: é seu, mas os outros usam mais que você? Resposta: o seu nome."};
    private static final String[] FAMILY = {
        "Meu amor maior cabe num abraço pequeno.", "Com você do lado, todo dia comum vira lembrança boa.", "A melhor parte da minha vida tem o seu sorriso.",
        "Eu te ensino o mundo, e você me ensina o amor.", "Onde você está, meu coração descansa."};
    private static final String[] CAPTIONS = {
        "A felicidade mora nas coisas simples.", "Um dia de cada vez, com o coração leve.", "Coleciono momentos, não pressa.", "Que a vida seja boa e a luz bonita.", "Gratidão por hoje, coragem para amanhã."};

    private static final String ASK = "^(?:(?:ei|oi|ai|agora|entao|por favor|elonext|it) )*(?:(?:voce )?(?:pode|sabe|consegue) )?(?:me )?(?:cont\\w+|fal[ae]r?|diz|dizer|diga|ensin\\w+|mand[ae]r?|da|de|solta|faz|fazer|sabe|quero|sugere|outr[oa]|mais|uma?)\\b.*?\\b";
    private static final Pattern JOKE = Pattern.compile(ASK + "piadas?\\b(?! (?:sobre|de|do|da|com) ).*"), TWIST = Pattern.compile(ASK + "trava linguas?\\b.*"),
        RIDDLE = Pattern.compile(ASK + "(?:charadas?|adivinhas?|adivinhacao)\\b.*"), CAPTION = Pattern.compile(ASK + "(?:frase|legenda)s? (?:bonita|fofa|linda|legal|curta|boa)?s? ?(?:para|pra)\\b.*\\b(?:foto|post|postar|status|stories|instagram|insta|legenda)\\b.*");
    private static final Pattern FAMILIAR = Pattern.compile("\\b(?:filh[oa]s?|filhinh[oa]|net[oa]s?|bebe|mae|pai|marido|esposa|namorad[oa]|familia|avo|vo|irma|irmao)\\b");
    private static final Pattern ABOUT = Pattern.compile("\\b(?:traduz\\w*|signific\\w*|o que e (?:uma?|a) (?:piada|charada)|explic\\w*|anot\\w+|lembr\\w+)\\b");

    private int turn;
    Fun(long seed) { turn = (int) Math.floorMod(seed, 997L); }

    /** The next one of what was asked, or null. */
    synchronized String answer(String norm) {
        String t = norm.replaceAll("[^a-z0-9 ]+", " ").replaceAll("\\s+", " ").trim();
        if (ABOUT.matcher(t).find()) return null;
        String[] from = JOKE.matcher(t).matches() ? JOKES : TWIST.matcher(t).matches() ? TWISTERS : RIDDLE.matcher(t).matches() ? RIDDLES : CAPTION.matcher(t).matches() ? FAMILIAR.matcher(t).find() ? FAMILY : CAPTIONS : null;
        return from == null ? null : from[turn++ % from.length];
    }
}
