package org.nixbox;

import java.util.*;

/** Plain-JVM tests of the app's text logic (Extras): keys file, escapes, links under a tap, finding text. Run by tests/app/run-jvm.sh. */
public class ExtrasTest {
    static int fails, passes;
    static void check(boolean ok, String what) { if (ok) passes++; else { fails++; System.out.println("FAIL " + what); } }
    public static void main(String[] a) {
        List<String[]> d = Extras.parseKeys(Extras.DEFAULT_KEYS);
        check(d.size() == 12 && d.get(0)[0].equals("ESC") && d.get(0)[1].equals("\u001b") && "CTRL".equals(d.get(2)[2]) && "PASTE".equals(d.get(11)[2]), "default keys: 12, ESC sends \\e, CTRL and PASTE special");
        check(d.get(7)[1].equals("\u001b[D"), "arrow left is ESC [ D");
        List<String[]> k = Extras.parseKeys("# comment\n\nHOME \\e[H\nF1 \\eOP\nSP \\s\nX \\x41\\x\nBAD\nC-c \\x03\n  find FIND\n");
        check(k.size() == 6, "custom keys parsed: " + k.size());
        check(k.get(0)[1].equals("\u001b[H") && k.get(1)[1].equals("\u001bOP") && k.get(2)[1].equals(" "), "escapes \\e and \\s");
        check(k.get(3)[1].equals("A\\x"), "\\xHH and an unfinished \\x: " + k.get(3)[1]);
        check(k.get(4)[1].equals("\u0003") && "FIND".equals(k.get(5)[2]), "\\x03 and FIND");
        StringBuilder many = new StringBuilder(); for (int i = 0; i < 40; i++) many.append("K").append(i).append(" x\n");
        check(Extras.parseKeys(many.toString()).size() == 24, "at most 24 keys");
        check(Extras.parseKeys(null).isEmpty() && Extras.parseKeys("ONLYLABEL\n").isEmpty(), "nothing usable: empty");
        String line = "see https://github.com/Ahuracode/NixBox-CLI-A31/releases). and www.example.org/x, ok";
        check("https://github.com/Ahuracode/NixBox-CLI-A31/releases".equals(Extras.urlAt(line, 10)), "link under the tap, without the closing ).: " + Extras.urlAt(line, 10));
        check(Extras.urlAt(line, 2) == null, "no link under the tap");
        check("https://www.example.org/x".equals(Extras.urlAt(line, line.indexOf("www") + 3)), "www. becomes https://");
        check(Extras.urlAt(line, line.indexOf("). ")) == null, "the ) after a link is not the link");
        check("http://10.0.0.2:8080/a?b=c&d=e".equals(Extras.urlAt("x http://10.0.0.2:8080/a?b=c&d=e y", 5)), "port and query");
        List<String> rows = Arrays.asList("error: one", "fine", "Error again, ERROR", "");
        List<int[]> f = Extras.find(rows, -2, "error", true);
        check(f.size() == 3 && f.get(0)[0] == -2 && f.get(0)[1] == 0 && f.get(0)[2] == 4 && f.get(1)[0] == 0 && f.get(2)[1] == 13, "find: ignoring case, rows from -2");
        check(Extras.find(rows, 0, "error", false).size() == 1, "find: with case");
        check(Extras.find(rows, 0, "", true).isEmpty() && Extras.find(rows, 0, "zzz", true).isEmpty(), "find: nothing");
        check(Extras.find(Arrays.asList("aaaa"), 0, "aa", true).size() == 3, "find: overlapping");
        check(Extras.find(Arrays.asList("سلام دنیا، سلام"), 0, "سلام", true).size() == 2, "find: Persian");
        System.out.println("app (jvm): " + passes + " passed, " + fails + " failed"); System.exit(fails == 0 ? 0 : 1);
    }
}
