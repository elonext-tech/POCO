package tech.elonext.nexus;

import java.io.IOException;
import java.util.*;

/**
 * Uma versão oficial oferecida pela central. O que está aqui veio da rede: antes de instalar, o aplicativo ainda confere no próprio arquivo
 * o pacote, a versão maior e o certificado igual ao do aplicativo instalado. A central nunca é a única garantia.
 */
public final class NexusUpdate {
    public final String id, packageName, versionName, sha256, certSha256, channel, notes;
    final String path;
    public final long versionCode, size;
    public final int minSdk;

    NexusUpdate(Map<String, Object> m) throws IOException {
        id = MiniJson.text(m.get("id")); packageName = MiniJson.text(m.get("package")); versionName = MiniJson.text(m.get("version_name")); sha256 = MiniJson.text(m.get("sha256")); certSha256 = MiniJson.text(m.get("cert_sha256"));
        channel = MiniJson.text(m.get("channel")); notes = MiniJson.text(m.get("notes")); path = MiniJson.text(m.get("path")); versionCode = number(m.get("version_code")); size = number(m.get("size")); minSdk = (int) number(m.get("min_sdk"));
        // O caminho é da própria central: um endereço completo aqui mandaria a credencial para outro servidor.
        if (!path.matches("/v1/updates/[\\w-]{1,64}") || !sha256.matches("[0-9a-f]{64}") || size <= 0 || versionCode <= 0) throw new IOException("a central descreveu a versão de um jeito inválido");
    }
    private static long number(Object o) { return o instanceof Number ? ((Number) o).longValue() : 0; }
}
