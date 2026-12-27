package tech.elonext.ai.home;

/** Why the house did not answer, with a sentence for the owner; never carries the access key or an address. */
public final class HomeException extends Exception {
    private static final long serialVersionUID = 1L;
    public enum Why { ADDRESS, OFFLINE, KEY, REFUSED }
    public final Why why;
    public HomeException(Why why, String text) { super(text); this.why = why; }

    static HomeException offline() { return new HomeException(Why.OFFLINE, "Não consegui falar com a central da casa. Confira se ela está ligada e se o celular está na mesma rede."); }
    static HomeException key() { return new HomeException(Why.KEY, "A central da casa recusou a chave de acesso. Confira a chave na tela Casa inteligente."); }
}
