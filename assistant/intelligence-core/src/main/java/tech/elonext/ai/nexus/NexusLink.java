package tech.elonext.ai.nexus;

/** How the connection to the central stands, in the owner's words. "Ativo" only after the central itself confirmed the account in this run of the app. */
public enum NexusLink {
    OFF("Desconectado"), CONNECTING("Conectando"), CHECKING("Verificando conta"), ACTIVE("Ativo"), UNAVAILABLE("Temporariamente indisponível");

    public final String text;
    NexusLink(String text) { this.text = text; }

    /**
     * @param step       CONNECTING or CHECKING while the owner is entering an account; null otherwise
     * @param registered this phone has a credential
     * @param reachable  there is a network and the central did not fail just now
     * @param confirmed  the central accepted the credential in this run
     */
    public static NexusLink of(NexusLink step, boolean registered, boolean reachable, boolean confirmed) {
        if (step == CONNECTING || step == CHECKING) return step;
        return !registered ? OFF : !reachable ? UNAVAILABLE : confirmed ? ACTIVE : CHECKING;
    }
}
