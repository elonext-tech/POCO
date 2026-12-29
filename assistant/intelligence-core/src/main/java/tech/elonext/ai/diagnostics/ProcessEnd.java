package tech.elonext.ai.diagnostics;

/**
 * Why Android ended the app the last time, in the owner's words. The numbers are the public ones of ApplicationExitInfo
 * (Android 11 and later). What Android does not explain is said as such: a phone maker's own battery manager ends an app
 * with a plain signal and leaves no other trace.
 */
public final class ProcessEnd {
    private ProcessEnd() {}

    /** Null when there is nothing to explain: the owner closed it, it was updated or it ended by itself. */
    public static String words(int reason) {
        switch (reason) {
            case 2: return "o sistema do celular encerrou o aplicativo, sem dizer o motivo";
            case 3: return "o Android encerrou o aplicativo por falta de memória";
            case 4: case 5: case 7: return "o aplicativo fechou por um erro";
            case 6: return "o aplicativo parou de responder e o Android o encerrou";
            case 8: return "uma permissão mudou e o Android reiniciou o aplicativo";
            case 9: return "o Android encerrou o aplicativo por uso alto do celular";
            case 13: case 14: return "o Android encerrou o aplicativo em segundo plano";
            default: return null;
        }
    }

    /** What helps in that case; "" when nothing the owner does changes it. */
    public static String advice(int reason) {
        switch (reason) {
            case 2: case 9: case 13: case 14: return "Em Ajustes › Permissões, deixe a bateria do ELONEXT sem restrições; em celulares Xiaomi, ligue também o Início automático.";
            case 3: return "Escolha uma opção menor em Capacidades › Modelos ou feche o que estiver pesado.";
            default: return "";
        }
    }
}
