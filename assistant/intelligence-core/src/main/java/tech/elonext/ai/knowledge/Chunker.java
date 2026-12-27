package tech.elonext.ai.knowledge;

import java.util.*;

/**
 * Structure-aware chunking (AI-LABS rag-engineering 7.0.0 §3): splits by section, then by paragraph,
 * targeting ~200–800 tokens with a small overlap; every chunk carries its section heading.
 */
public final class Chunker {
    private final int targetChars, overlapChars;

    public Chunker(int targetChars, int overlapChars) { this.targetChars = targetChars; this.overlapChars = overlapChars; }

    public static final class Chunk {
        public final String heading, text; public final Integer page;
        Chunk(String h, String t, Integer p) { heading = h; text = t; page = p; }
    }

    public List<Chunk> split(List<DocumentParser.Section> sections) {
        List<Chunk> out = new ArrayList<>();
        for (DocumentParser.Section s : sections) {
            String[] paras = s.text.split("\\n\\s*\\n|(?<=[.!?])\\n");
            StringBuilder b = new StringBuilder();
            for (String p : paras) {
                p = p.trim();
                if (p.isEmpty()) continue;
                while (p.length() > targetChars * 2) {  // very long paragraph: cut at a sentence end
                    int cut = p.lastIndexOf(". ", targetChars);
                    if (cut < targetChars / 2) cut = targetChars;
                    flush(out, s, b);
                    out.add(new Chunk(s.heading, p.substring(0, cut + 1).trim(), s.page));
                    p = p.substring(Math.max(0, cut + 1 - overlapChars)).trim();
                }
                if (b.length() + p.length() > targetChars && b.length() > 0) {
                    String tail = b.length() > overlapChars ? b.substring(b.length() - overlapChars) : "";
                    flush(out, s, b);
                    int sp = tail.indexOf(' ');
                    if (sp > 0) b.append(tail.substring(sp + 1)).append(' ');
                }
                b.append(p).append("\n\n");
            }
            flush(out, s, b);
        }
        return out;
    }

    private static void flush(List<Chunk> out, DocumentParser.Section s, StringBuilder b) {
        String t = b.toString().trim();
        if (t.length() > 20) out.add(new Chunk(s.heading, t, s.page));
        b.setLength(0);
    }
}
