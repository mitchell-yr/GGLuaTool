package mituran.gglua.tool.debugger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Fingerprints, never the user's source text, are stored for relocation. */
final class DebugAnchor {
    private final String[] lines;
    private final String hash;
    private final MessageDigest digest;
    private Map<String,List<Integer>> candidates;

    DebugAnchor(String text) {
        try { digest=MessageDigest.getInstance("SHA-256"); }
        catch(Exception impossible) { throw new AssertionError(impossible); }
        hash=hash(text);
        lines=text.split("\n",-1);

    }
    private String hash(String text) {
        byte[] bytes=digest.digest(text.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().withoutPadding().encodeToString(Arrays.copyOf(bytes,16));
    }
    private String stamp(int line) {
        return line<1 || line>lines.length ? "-" : hash(lines[line-1].trim());
    }
    String[] capture(int line) {
        return new String[]{hash,stamp(line),stamp(line-1),stamp(line+1)};
    }
    int resolve(int old,String[] saved) {
        if(saved[0].equals(hash)) return old;
        if(candidates==null) {
            candidates=new HashMap<>();
            for(int i=1;i<=lines.length;i++) if(!lines[i-1].trim().isEmpty())
                candidates.computeIfAbsent(stamp(i),k->new ArrayList<>()).add(i);
        }
        List<Integer> matches=candidates.getOrDefault(saved[1],Collections.emptyList());
        if(matches.size()==1) return matches.get(0);
        int chosen=0;
        for(int n:matches) {
            if(stamp(n-1).equals(saved[2]) && stamp(n+1).equals(saved[3])) {
                if(chosen!=0) return 0;
                chosen=n;
            }
        }
        return chosen;
    }
}
