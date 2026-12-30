import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import com.android.apksig.KeyConfig;
import com.android.apksig.apk.ApkUtils;
import java.io.*;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.*;

/**
 * Assina e publica sozinho as versões aprovadas nos testes. Roda no computador que guarda a chave oficial; a chave e a senha nunca saem dele.
 *
 * Antes de assinar, confere sem confiar na central: a declaração assinada pelo GitHub diz qual repositório, ramo e fluxo produziram exatamente
 * este arquivo. Depois confere pacote, versão, depuração, cada modelo com o catálogo de dentro do APK e, no fim, o certificado oficial.
 *
 * O Stable é o ELONEXT, com a chave oficial. O Beta é o ELONEXT TESTE, outro aplicativo, com a chave só dele, que fica em teste.keystore ao
 * lado da pasta: uma chave nunca assina o pacote da outra.
 *
 * preparar BASE PASTA: guarda os modelos do último APK completo, para não baixá-los nem enviá-los de novo.
 * parear SERVIDOR NOME: pede a autorização; escreve o código em stderr e a credencial em stdout.
 * conferir: lê de stdin o caminho da chave, o alias e a senha. esperar SERVIDOR: lê a credencial e espera o dono autorizar.
 * entregar SERVIDOR PASTA APK SOMA NOVIDADES: assina e publica no Stable o APK que veio dentro do kit, só se ele tiver a soma dada. É a primeira
 * versão oficial, ou uma saída com o GitHub parado: quem responde pela origem é o kit entregue ao dono. Lê de stdin o mesmo que rodar.
 * rodar SERVIDOR PASTA: lê de stdin, uma por linha, a credencial, o caminho da chave, o alias e a senha.
 */
public final class Assinador {
    static final String CERT = System.getProperty("elx.cert", "83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5"), CERT_TESTE = System.getProperty("elx.cert.teste", "fbadd5b3231cad41519cdf119d9ddf2aef961229a377e3783e8ed265537b6aff"), PACOTE = "tech.elonext.ai", PACOTE_TESTE = PACOTE + ".homologacao", MODELOS = "assets/modelos/";
    static final String EMISSOR = "https://token.actions.githubusercontent.com", CHAVES = System.getProperty("elx.jwks", EMISSOR + "/.well-known/jwks");
    static final Map<String, String[]> ORIGENS = Map.of("android", new String[] {"1507911531", "elonext-tech/poco/.github/workflows/versao.yml"}, "windows", new String[] {"1515089211", "elonext-tech/elonext-nexus/.github/workflows/versao-computador.yml"});
    static final Map<String, String> RAMOS = Map.of("stable", "refs/heads/main", "beta", "refs/heads/homologacao");
    static final int PEDACO = 2 << 20; static final long VALE = 15 * 86_400L;
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    static Path registro;

    public static void main(String[] a) throws Exception {
        try {
            switch (a.length == 0 ? "" : a[0]) {
                case "preparar": preparar(Path.of(a[1]), Path.of(a[2])); break;
                case "parear": parear(a[1], a[2]); break;
                case "esperar": esperar(a[1]); break;
                case "conferir": { String[] l = linhas(3); chave(Path.of(l[0]), l[1], l[2].toCharArray()); diz("Chave oficial conferida."); break; }
                case "juntar": juntar(Path.of(a[1]), Path.of(a[2]), Path.of(a[3])); break;
                case "entregar": entregar(a[1], Path.of(a[2]), Path.of(a[3]), a[4], a[5]); break;
                case "rodar": rodar(a[1], Path.of(a[2])); break;
                default: throw new Recusa("Use: preparar, parear ou rodar.");
            }
        } catch (Recusa x) { diz("PAROU: " + x.getMessage()); System.exit(1); }
        catch (IOException x) { diz("Sem conexão ou arquivo ilegível (" + x.getClass().getSimpleName() + "). " + (a[0].equals("rodar") ? "Tento de novo na próxima vez." : "Rode de novo quando a internet voltar.")); System.exit(2); }
    }
    static final class Recusa extends RuntimeException { private static final long serialVersionUID = 1; Recusa(String m) { super(m); } }
    static void diz(String t) { System.err.println(t); if (registro != null) try { Files.writeString(registro, LocalDateTime.now().withNano(0) + "  " + t + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND); } catch (IOException ignored) { /* sem registro, continua na tela */ } }

    // ---------------------------------------------------------------- pedido de autorização e fila
    static void parear(String servidor, String nome) throws Exception {
        Map<?, ?> r = objeto(pede(servidor + "/v1/publisher/pair", "POST", null, texto(Map.of("name", nome)))); System.err.println("\n    CODIGO: " + r.get("code") + "\n"); System.out.println(r.get("token"));
    }
    static void esperar(String servidor) throws Exception {
        String credencial = linhas(1)[0]; for (int i = 0; i < 180; i++) { if ("on".equals(objeto(pede(servidor + "/v1/publisher", "GET", credencial, null)).get("state"))) { diz("Autorizado."); return; } Thread.sleep(5000); } throw new Recusa("O código venceu sem autorização. Rode de novo.");
    }
    /** Dados secretos entram por stdin: argumento de programa aparece na lista de processos do computador. */
    static String[] linhas(int n) throws IOException { BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)); String[] l = new String[n]; for (int i = 0; i < n; i++) if ((l[i] = in.readLine()) == null) throw new Recusa("Faltam dados na entrada."); l[0] = l[0].replace("\ufeff", ""); return l; }
    static void rodar(String servidor, Path pasta) throws Exception {
        registro = pasta.resolve("registro.txt"); if (Files.exists(registro) && Files.size(registro) > 200_000) Files.delete(registro);
        String[] l = linhas(4); String credencial = l[0]; ApkSigner.SignerConfig oficial = chave(Path.of(l[1]), l[2], l[3].toCharArray());   // confere a chave antes de baixar qualquer coisa
        boolean falhou = false;
        for (String plataforma : List.of("android", "windows")) {
            Map<?, ?> estado = objeto(pede(servidor + "/v1/publisher?platform=" + plataforma, "GET", credencial, null)); if (!"on".equals(estado.get("state"))) throw new Recusa("O painel ainda não autorizou este computador.");
            for (Object o : (List<?>) estado.get("builds")) try { publica(servidor, credencial, pasta, (Map<?, ?>) o, oficial); } catch (Recusa x) { falhou = true; diz("RECUSADA " + ((Map<?, ?>) o).get("version_name") + ": " + x.getMessage()); }
        }
        diz(falhou ? "Terminou com recusa." : "Em dia."); if (falhou) System.exit(1);
    }
    static void entregar(String servidor, Path pasta, Path apk, String soma, String novidades) throws Exception {
        registro = pasta.resolve("registro.txt"); String[] l = linhas(4); ApkSigner.SignerConfig oficial = chave(Path.of(l[1]), l[2], l[3].toCharArray());
        if (!hex(apk).equals(soma)) throw new Recusa("o APK do kit não é o que foi conferido."); Path junto = pasta.resolve("junto.tmp"), pronto = pasta.resolve("ELONEXT.apk");
        try { doAndroid(apk, PACOTE, -1); juntar(apk, pasta, junto); assina(junto, pronto, oficial, CERT); envia(servidor, l[0], pronto, "android", "stable", null, novidades); diz("PUBLICADO o ELONEXT oficial. SHA-256 " + hex(pronto)); } finally { Files.deleteIfExists(junto); }
    }
    /** O que está dentro do APK: o aplicativo do canal, a versão anunciada (-1 não confere) e nada de depuração. */
    static void doAndroid(Path apk, String pacote, long codigo) throws Exception {
        ByteBuffer m = new Zip(apk).manifesto(); if (!pacote.equals(ApkUtils.getPackageNameFromBinaryAndroidManifest(m.duplicate().order(ByteOrder.LITTLE_ENDIAN)))) throw new Recusa("o aplicativo de dentro não é o deste canal.");
        if (codigo >= 0 && ApkUtils.getLongVersionCodeFromBinaryAndroidManifest(m.duplicate().order(ByteOrder.LITTLE_ENDIAN)) != codigo) throw new Recusa("a versão de dentro do APK é outra."); if (ApkUtils.getDebuggableFromBinaryAndroidManifest(m.duplicate().order(ByteOrder.LITTLE_ENDIAN))) throw new Recusa("é uma compilação de depuração.");
    }
    static ApkSigner.SignerConfig chave(Path arquivo, String alias, char[] senha) throws Exception { return chave(arquivo, alias, senha, CERT, "Esta não é a chave oficial. Nada foi assinado."); }
    /** A senha desta é a padrão do Android: quem guarda o aplicativo de teste é o arquivo, que não vai para o repositório. */
    static ApkSigner.SignerConfig deTeste(Path pasta) throws Exception {
        Path f = pasta.toAbsolutePath().resolveSibling("teste.keystore"); if (!Files.exists(f)) throw new Recusa("falta a chave do ELONEXT TESTE neste computador. Rode a configuração do kit mais recente.");
        return chave(f, "androiddebugkey", "android".toCharArray(), CERT_TESTE, "Esta não é a chave do ELONEXT TESTE. Nada foi assinado.");
    }
    static ApkSigner.SignerConfig chave(Path arquivo, String alias, char[] senha, String certificado, String outra) throws Exception {
        KeyStore k; try { k = KeyStore.getInstance(arquivo.toFile(), senha); } catch (IOException x) { throw new Recusa("A chave não abriu. Confira o arquivo e a senha."); }
        PrivateKey p; try { p = (PrivateKey) k.getKey(alias, senha); } catch (UnrecoverableKeyException x) { throw new Recusa("A senha não abre a chave " + alias + "."); } X509Certificate c = (X509Certificate) k.getCertificate(alias);
        if (p == null || c == null) throw new Recusa("O arquivo não tem a chave " + alias + "."); if (!hex(c.getEncoded()).equals(certificado)) throw new Recusa(outra);
        return new ApkSigner.SignerConfig.Builder("ELONEXT", new KeyConfig.Jca(p), List.of(c)).build();
    }
    static void publica(String servidor, String credencial, Path pasta, Map<?, ?> b, ApkSigner.SignerConfig oficial) throws Exception {
        String plataforma = (String) b.get("platform"), canal = (String) b.get("channel"), nome = (String) b.get("version_name"), soma = (String) b.get("sha256"), pacote = canal.equals("stable") ? PACOTE : PACOTE_TESTE; long codigo = (Long) b.get("version_code"), tamanho = (Long) b.get("size");
        diz("Conferindo " + plataforma + " " + nome + " (" + canal + ").");
        origem((String) b.get("proof"), plataforma, canal, soma);
        Path leve = pasta.resolve("entrada.tmp"), junto = pasta.resolve("junto.tmp"), pronto = pasta.resolve(!plataforma.equals("android") ? "ELONEXT.exe" : canal.equals("stable") ? "ELONEXT.apk" : "ELONEXT-TESTE.apk");
        try {
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(leve))) { for (Object h : (List<?>) b.get("hashes")) { byte[] p = bytes(servidor + "/v1/publisher/builds/" + h, credencial); if (!hex(p).equals(h)) throw new Recusa("um pedaço chegou diferente."); out.write(p); } }
            if (Files.size(leve) != tamanho || !hex(leve).equals(soma)) throw new Recusa("o arquivo não é o que o GitHub declarou.");
            if (plataforma.equals("android")) {
                doAndroid(leve, pacote, codigo);
                juntar(leve, pasta, junto); if (canal.equals("stable")) assina(junto, pronto, oficial, CERT); else assina(junto, pronto, deTeste(pasta), CERT_TESTE);
            } else Files.move(leve, pronto, StandardCopyOption.REPLACE_EXISTING);
            envia(servidor, credencial, pronto, plataforma, canal, nome, (String) b.get("notes")); diz("PUBLICADA " + plataforma + " " + nome + " no canal " + canal + ". SHA-256 " + hex(pronto));
        } finally { Files.deleteIfExists(leve); Files.deleteIfExists(junto); }
    }
    /** A resposta de um envio pode se perder: se a central recusar porque a versão já existe, vale o que está no ar. */
    static void envia(String servidor, String credencial, Path f, String plataforma, String canal, String nome, String novidades) throws Exception {
        try { manda(servidor, credencial, f, plataforma, canal, nome, novidades); }
        catch (Recusa x) { if (!canal.equals("stable") || !x.getMessage().contains("Já existe") || !pede(servidor + "/v1/downloads", "GET", null, null).contains(hex(f))) throw x; diz("Esta mesma versão já está no ar."); }
    }
    static void manda(String servidor, String credencial, Path f, String plataforma, String canal, String nome, String novidades) throws Exception {
        long n = Files.size(f); List<Object> somas = new ArrayList<>(); byte[] b;
        try (InputStream in = Files.newInputStream(f)) { while ((b = in.readNBytes(PEDACO)).length > 0) somas.add(hex(b)); }
        Map<String, Object> c = new LinkedHashMap<>(); c.put("platform", plataforma); c.put("channel", canal); c.put("size", n); c.put("sha256", hex(f)); c.put("hashes", somas); c.put("notes", novidades == null ? "" : novidades); if (!plataforma.equals("android")) c.put("version_name", nome);
        Map<?, ?> r = objeto(pede(servidor + "/v1/publisher/releases", "POST", credencial, texto(c))); String id = (String) r.get("id"); Set<Object> tem = new HashSet<>((List<?>) r.get("have")); int enviados = 0;
        try (InputStream in = Files.newInputStream(f)) { for (long i = 0; (b = in.readNBytes(PEDACO)).length > 0; i++) if (!tem.contains(i)) { envia(servidor + "/v1/publisher/releases/" + id + "?part=" + i, credencial, b); enviados++; } }
        diz("Enviados " + enviados + " de " + somas.size() + " pedaços; o resto a central já tinha."); pede(servidor + "/v1/publisher/releases/" + id, "POST", credencial, texto(Map.of("action", "publish")));
    }

    // ---------------------------------------------------------------- origem: declaração assinada pelo GitHub
    static void origem(String prova, String plataforma, String canal, String soma) throws Exception {
        String[] p = prova == null ? new String[0] : prova.split("\\."), de = ORIGENS.get(plataforma); String ramo = RAMOS.get(canal); if (p.length != 3 || de == null || ramo == null) throw new Recusa("veio sem a declaração do GitHub.");
        Map<?, ?> topo = objeto(new String(b64(p[0]), StandardCharsets.UTF_8)), c = objeto(new String(b64(p[1]), StandardCharsets.UTF_8)); long t = System.currentTimeMillis() / 1000;
        boolean certo = "RS256".equals(topo.get("alg")) && EMISSOR.equals(c.get("iss")) && ("elonext-build:" + soma).equals(c.get("aud")) && de[0].equals(c.get("repository_id")) && ramo.equals(c.get("ref")) && "github-hosted".equals(c.get("runner_environment"))
            && ("push".equals(c.get("event_name")) || "workflow_dispatch".equals(c.get("event_name"))) && (de[1] + "@" + ramo).equalsIgnoreCase((String) c.get("job_workflow_ref")) && c.get("iat") instanceof Long && (Long) c.get("iat") > t - VALE && (Long) c.get("iat") < t + 300;
        if (!certo) throw new Recusa("a declaração do GitHub é de outra origem ou de outro arquivo.");
        for (Object o : (List<?>) objeto(pede(CHAVES, "GET", null, null)).get("keys")) { Map<?, ?> k = (Map<?, ?>) o; if (!Objects.equals(k.get("kid"), topo.get("kid"))) continue;
            Signature s = Signature.getInstance("SHA256withRSA"); s.initVerify(KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(new BigInteger(1, b64((String) k.get("n"))), new BigInteger(1, b64((String) k.get("e")))))); s.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII)); if (s.verify(b64(p[2]))) return; }
        throw new Recusa("a assinatura do GitHub não confere.");
    }

    // ---------------------------------------------------------------- APK completo: modelos primeiro, sempre no mesmo lugar, para só o que muda ser enviado
    static final class Entrada { String nome; int metodo, hora, data; long crc, menor, maior, onde, inicio; }
    static final class Zip {
        final Path arquivo; final List<Entrada> entradas = new ArrayList<>();
        Zip(Path p) throws IOException {
            arquivo = p; try (RandomAccessFile f = new RandomAccessFile(p.toFile(), "r")) {
                int n = (int) Math.min(f.length(), 65_557); ByteBuffer b = le(f, f.length() - n, n); int fim = -1; for (int i = n - 22; i >= 0; i--) if (b.getInt(i) == 0x06054b50) { fim = i; break; } if (fim < 0) throw new Recusa("o arquivo não é um APK inteiro.");
                int quantos = b.getShort(fim + 10) & 0xffff; ByteBuffer c = le(f, b.getInt(fim + 16) & 0xffffffffL, b.getInt(fim + 12));
                for (int i = 0, at = 0; i < quantos; i++) { if (c.getInt(at) != 0x02014b50) throw new Recusa("o índice do APK está quebrado."); Entrada e = new Entrada(); if ((c.getShort(at + 8) & 1) != 0) throw new Recusa("o APK tem arquivo cifrado.");
                    e.metodo = c.getShort(at + 10); e.hora = c.getShort(at + 12) & 0xffff; e.data = c.getShort(at + 14) & 0xffff; e.crc = c.getInt(at + 16) & 0xffffffffL; e.menor = c.getInt(at + 20) & 0xffffffffL; e.maior = c.getInt(at + 24) & 0xffffffffL; e.onde = c.getInt(at + 42) & 0xffffffffL;
                    int nl = c.getShort(at + 28) & 0xffff; byte[] nome = new byte[nl]; c.position(at + 46); c.get(nome); e.nome = new String(nome, StandardCharsets.UTF_8); at += 46 + nl + (c.getShort(at + 30) & 0xffff) + (c.getShort(at + 32) & 0xffff);
                    ByteBuffer l = le(f, e.onde, 30); if (l.getInt(0) != 0x04034b50) throw new Recusa("o APK está quebrado."); e.inicio = e.onde + 30 + (l.getShort(26) & 0xffff) + (l.getShort(28) & 0xffff); entradas.add(e); } }
            if (entradas.stream().map(e -> e.nome).distinct().count() != entradas.size()) throw new Recusa("o APK tem nomes repetidos.");
        }
        Entrada acha(String nome) { return entradas.stream().filter(e -> e.nome.equals(nome)).findFirst().orElseThrow(() -> new Recusa("falta " + nome + " no APK.")); }
        InputStream abre(Entrada e) throws IOException { InputStream so = trecho(e); return e.metodo == 0 ? so : new InflaterInputStream(so, new Inflater(true), 1 << 16); }
        InputStream trecho(Entrada e) throws IOException { return new Trecho(Channels.newInputStream(FileChannel.open(arquivo).position(e.inicio)), e.menor); }
        byte[] tudo(String nome) throws IOException { try (InputStream in = abre(acha(nome))) { return in.readAllBytes(); } }
        ByteBuffer manifesto() throws IOException { return ByteBuffer.wrap(tudo("AndroidManifest.xml")); }
    }
    static final class Trecho extends FilterInputStream { long resta; Trecho(InputStream in, long n) { super(in); resta = n; }
        @Override public int read() throws IOException { byte[] b = new byte[1]; return read(b, 0, 1) < 0 ? -1 : b[0] & 0xff; }
        @Override public int read(byte[] b, int at, int n) throws IOException { if (resta <= 0) return -1; int k = in.read(b, at, (int) Math.min(n, resta)); if (k > 0) resta -= k; return k; } }
    static ByteBuffer le(RandomAccessFile f, long at, int n) throws IOException { byte[] b = new byte[n]; f.seek(at); f.readFully(b); return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }
    static final class Escreve implements Closeable {
        final OutputStream out; long at; final List<Entrada> feitas = new ArrayList<>(); Escreve(Path p) throws IOException { out = new BufferedOutputStream(Files.newOutputStream(p), 1 << 20); }
        void copia(Zip z, Entrada e) throws IOException {
            byte[] nome = e.nome.getBytes(StandardCharsets.UTF_8); int ajuste = e.metodo != 0 ? 1 : e.nome.endsWith(".so") ? 16_384 : 4, falta = (int) ((ajuste - (at + 30 + nome.length) % ajuste) % ajuste); while (falta > 0 && falta < 6) falta += ajuste;
            byte[] extra = new byte[falta]; if (falta > 0) ByteBuffer.wrap(extra).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 0xd935).putShort((short) (falta - 4)).putShort((short) ajuste);   // campo de alinhamento do Android
            Entrada n = new Entrada(); n.nome = e.nome; n.metodo = e.metodo; n.hora = e.hora; n.data = e.data; n.crc = e.crc; n.menor = e.menor; n.maior = e.maior; n.onde = at;
            ByteBuffer h = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN); h.putInt(0x04034b50).putShort((short) 20).putShort((short) 0x800); comum(h, n, nome.length); h.putShort((short) extra.length); out.write(h.array()); out.write(nome); out.write(extra);
            try (InputStream in = z.trecho(e)) { long copiados = in.transferTo(out); if (copiados != e.menor) throw new Recusa("o APK terminou antes da hora."); } at += 30 + nome.length + extra.length + e.menor; feitas.add(n);
        }
        static void comum(ByteBuffer h, Entrada n, int nome) { h.putShort((short) n.metodo).putShort((short) n.hora).putShort((short) n.data).putInt((int) n.crc).putInt((int) n.menor).putInt((int) n.maior).putShort((short) nome); }
        @Override public void close() throws IOException {
            long inicio = at; for (Entrada n : feitas) { byte[] nome = n.nome.getBytes(StandardCharsets.UTF_8); ByteBuffer h = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN); h.putInt(0x02014b50).putShort((short) 20).putShort((short) 20).putShort((short) 0x800); comum(h, n, nome.length); h.position(42); h.putInt((int) n.onde); out.write(h.array()); out.write(nome); at += 46 + nome.length; }
            ByteBuffer f = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN); f.putInt(0x06054b50).putInt(0).putShort((short) feitas.size()).putShort((short) feitas.size()).putInt((int) (at - inicio)).putInt((int) inicio); out.write(f.array()); out.close();
        }
    }
    static void preparar(Path base, Path pasta) throws Exception {
        Files.createDirectories(pasta); Zip z = new Zip(base); Path novo = pasta.resolve("modelos.tmp"); int n = 0;
        try (Escreve w = new Escreve(novo)) { List<Entrada> l = new ArrayList<>(z.entradas); l.sort(Comparator.comparing(e -> e.nome)); for (Entrada e : l) if (e.nome.startsWith(MODELOS)) { w.copia(z, e); n++; } }
        if (n == 0) { Files.delete(novo); throw new Recusa("este APK não traz os modelos. Use o último APK completo."); } Zip g = new Zip(novo); confere(g, g.entradas, catalogo(z)); Files.move(novo, pasta.resolve("modelos.zip"), StandardCopyOption.REPLACE_EXISTING); diz(n + " modelos guardados e conferidos.");
    }
    /** Desde a 0.22.0 a compilação já traz as partes de dentro do aplicativo, conferidas aqui com o catálogo dela. Uma compilação mais antiga ainda recebe as guardadas. Pacote opcional nunca entra no APK. */
    static void juntar(Path leve, Path pasta, Path saida) throws Exception {
        Zip a = new Zip(leve); if (a.entradas.stream().anyMatch(e -> e.nome.startsWith("META-INF/") && e.nome.matches(".*\\.(RSA|DSA|EC|SF)"))) throw new Recusa("a compilação já veio assinada.");
        List<Entrada> dela = new ArrayList<>(); for (Entrada e : a.entradas) if (e.nome.startsWith(MODELOS)) dela.add(e);
        Path m = pasta.resolve("modelos.zip"); if (dela.isEmpty() && !Files.exists(m)) throw new Recusa("falta o arquivo de modelos: rode a configuração com o último APK completo.");
        Zip modelos = dela.isEmpty() ? new Zip(m) : a; if (dela.isEmpty()) dela = modelos.entradas; dela.sort(Comparator.comparing(e -> e.nome));
        confere(modelos, dela, catalogo(a)); try (Escreve w = new Escreve(saida)) { for (Entrada e : dela) w.copia(modelos, e); for (Entrada e : a.entradas) if (!e.nome.startsWith(MODELOS)) w.copia(a, e); }
    }
    static Map<String, Map<?, ?>> catalogo(Zip z) throws IOException {
        Map<String, Map<?, ?>> r = new HashMap<>(); for (Object o : (List<?>) objeto(new String(z.tudo("assets/models.json"), StandardCharsets.UTF_8)).get("models")) { Map<?, ?> m = (Map<?, ?>) o; if (m.get("pack") != null) continue; List<?> fs = (List<?>) m.get("files"); if (fs == null || fs.isEmpty()) r.put(MODELOS + m.get("id") + ".bin", m); else for (Object f : fs) r.put(MODELOS + m.get("id") + ".d/" + ((Map<?, ?>) f).get("path"), (Map<?, ?>) f); } return r;
    }
    static void confere(Zip modelos, List<Entrada> quais, Map<String, Map<?, ?>> catalogo) throws Exception {
        for (Entrada e : quais) { Map<?, ?> f = catalogo.get(e.nome); MessageDigest d = MessageDigest.getInstance("SHA-256"); long n = 0; try (InputStream in = modelos.abre(e)) { byte[] b = new byte[1 << 16]; for (int k; (k = in.read(b)) > 0; n += k) d.update(b, 0, k); }
            if (f == null || !hexa(d.digest()).equals(f.get("sha256")) || !Objects.equals(f.get("sizeBytes"), n)) throw new Recusa("o modelo " + e.nome.substring(MODELOS.length()) + " não é o do catálogo desta versão. Rode a configuração de novo com o APK completo mais recente."); }
    }
    static void assina(Path entra, Path sai, ApkSigner.SignerConfig quem, String certificado) throws Exception {
        try { new ApkSigner.Builder(List.of(quem)).setInputApk(entra.toFile()).setOutputApk(sai.toFile()).setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true).setV4SigningEnabled(false).setDebuggableApkPermitted(false).build().sign();
            ApkVerifier.Result r = new ApkVerifier.Builder(sai.toFile()).build().verify(); if (!r.isVerified() || r.getSignerCertificates().size() != 1 || !hex(r.getSignerCertificates().get(0).getEncoded()).equals(certificado)) throw new Recusa("a assinatura não passou na conferência.");
        } catch (Exception x) { Files.deleteIfExists(sai); throw x; }
    }

    // ---------------------------------------------------------------- rede, somas e JSON
    static HttpRequest.Builder para(String url, String credencial) { HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(3)); if (credencial != null) b.header("authorization", "Bearer " + credencial); return b; }
    static <T> HttpResponse<T> insiste(HttpRequest q, HttpResponse.BodyHandler<T> h) throws Exception {
        for (int i = 0; ; i++) { try { HttpResponse<T> r = HTTP.send(q, h); if (r.statusCode() < 500 && r.statusCode() != 429 || i == 4) return r; } catch (IOException x) { if (i == 4) throw x; } Thread.sleep(2000L << i); } }
    static String certo(HttpResponse<?> r, String corpo) { if (r.statusCode() / 100 == 2) return corpo; String porque = null; try { porque = (String) objeto(corpo).get("detail"); } catch (RuntimeException ignored) { /* resposta sem detalhe */ } if (r.statusCode() == 401) porque = "a central não reconhece este computador. Rode a configuração de novo."; throw new Recusa(porque != null ? porque : "a central respondeu " + r.statusCode() + "."); }
    static String pede(String url, String metodo, String credencial, String corpo) throws Exception { HttpResponse<String> r = insiste(para(url, credencial).header("content-type", "application/json").method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(corpo)).build(), HttpResponse.BodyHandlers.ofString()); return certo(r, r.body()); }
    static byte[] bytes(String url, String credencial) throws Exception { HttpResponse<byte[]> r = insiste(para(url, credencial).build(), HttpResponse.BodyHandlers.ofByteArray()); if (r.statusCode() != 200) certo(r, new String(r.body(), StandardCharsets.UTF_8)); return r.body(); }
    static void envia(String url, String credencial, byte[] b) throws Exception { HttpResponse<String> r = insiste(para(url, credencial).header("content-type", "application/octet-stream").header("x-sha256", hex(b)).PUT(HttpRequest.BodyPublishers.ofByteArray(b)).build(), HttpResponse.BodyHandlers.ofString()); certo(r, r.body()); }
    static String hexa(byte[] d) { StringBuilder s = new StringBuilder(); for (byte x : d) s.append(String.format("%02x", x)); return s.toString(); }
    static String hex(byte[] b) throws Exception { return hexa(MessageDigest.getInstance("SHA-256").digest(b)); }
    static String hex(Path p) throws Exception { MessageDigest d = MessageDigest.getInstance("SHA-256"); try (InputStream in = Files.newInputStream(p)) { byte[] b = new byte[1 << 20]; for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n); } return hexa(d.digest()); }
    static byte[] b64(String s) { return Base64.getUrlDecoder().decode(s); }
    static String texto(Object o) {
        if (o instanceof Map) { StringJoiner j = new StringJoiner(",", "{", "}"); ((Map<?, ?>) o).forEach((k, v) -> j.add(texto(k) + ":" + texto(v))); return j.toString(); } if (o instanceof List) { StringJoiner j = new StringJoiner(",", "[", "]"); for (Object v : (List<?>) o) j.add(texto(v)); return j.toString(); } if (o instanceof Number) return o.toString();
        StringBuilder s = new StringBuilder("\""); for (char c : String.valueOf(o).toCharArray()) if (c == '"' || c == '\\') s.append('\\').append(c); else if (c < 0x20 || c > 0x7e) s.append(String.format("\\u%04x", (int) c)); else s.append(c); return s.append('"').toString();
    }
    static Map<?, ?> objeto(String s) { Object o; try { o = new Json(s).tudo(); } catch (RuntimeException x) { o = null; } if (!(o instanceof Map)) throw new Recusa("resposta inesperada."); return (Map<?, ?>) o; }
    static final class Json { final String s; int i; Json(String s) { this.s = s; }
        Object tudo() { Object v = valor(0); pula(); if (i != s.length()) throw new IllegalArgumentException(); return v; }
        void pula() { while (i < s.length() && s.charAt(i) <= ' ') i++; }
        char ve() { pula(); return s.charAt(i); }
        Object valor(int f) {
            if (f > 30) throw new IllegalArgumentException(); char c = ve();
            if (c == '{') { i++; Map<String, Object> m = new LinkedHashMap<>(); if (ve() == '}') { i++; return m; } while (true) { if (ve() != '"') throw new IllegalArgumentException(); String k = frase(); if (ve() != ':') throw new IllegalArgumentException(); i++; m.put(k, valor(f + 1)); c = ve(); i++; if (c == '}') return m; if (c != ',') throw new IllegalArgumentException(); } }
            if (c == '[') { i++; List<Object> l = new ArrayList<>(); if (ve() == ']') { i++; return l; } while (true) { l.add(valor(f + 1)); c = ve(); i++; if (c == ']') return l; if (c != ',') throw new IllegalArgumentException(); } }
            if (c == '"') return frase(); int de = i; while (i < s.length() && ",]} \n\r\t".indexOf(s.charAt(i)) < 0) i++; String t = s.substring(de, i); if (t.equals("true") || t.equals("false")) return Boolean.valueOf(t); if (t.equals("null")) return null; if (t.matches("-?\\d{1,18}")) return Long.valueOf(t); return Double.valueOf(t);
        }
        String frase() { StringBuilder b = new StringBuilder(); for (i++; ; i++) { char c = s.charAt(i); if (c == '"') { i++; return b.toString(); } if (c != '\\') { b.append(c); continue; } c = s.charAt(++i); int k = "bfnrt".indexOf(c); if (c == 'u') { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; } else b.append(k < 0 ? c : "\b\f\n\r\t".charAt(k)); } }
    }
    private Assinador() { }
}
