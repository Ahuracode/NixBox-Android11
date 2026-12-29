package org.nixbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import com.termux.terminal.TerminalColors;
import java.io.*;
import java.util.*;
import java.util.regex.*;

/**
 * Settings that change how the terminal looks and behaves (themes, font, Persian text, tmux, the row of extra keys), and the pieces of
 * text work the screen needs (links under a tap, finding text in the output). Plain Java and Android 11 API only.
 */
final class Extras {
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings", 0); }

    // ---- colour themes (16 colours, foreground, background, cursor), applied to every session ----
    static final String[] THEMES = { "NixBox dark", "Solarized dark", "Light", "Dracula", "High contrast" };
    private static final String[][] THEME = {
        { "#dfe6ec", "#101418", "#dfe6ec", "#1b232b,#e06c75,#98c379,#e5c07b,#61afef,#c678dd,#56b6c2,#dfe6ec,#5c6370,#ff7a85,#b5e890,#ffd580,#8cc8ff,#e0a0ff,#7fe0e8,#ffffff" },
        { "#839496", "#002b36", "#93a1a1", "#073642,#dc322f,#859900,#b58900,#268bd2,#d33682,#2aa198,#eee8d5,#002b36,#cb4b16,#586e75,#657b83,#839496,#6c71c4,#93a1a1,#fdf6e3" },
        { "#24292e", "#fafbfc", "#24292e", "#24292e,#d73a49,#22863a,#b08800,#0366d6,#6f42c1,#1b7c83,#6a737d,#959da5,#cb2431,#28a745,#dbab09,#2188ff,#8a63d2,#3192aa,#d1d5da" },
        { "#f8f8f2", "#282a36", "#f8f8f2", "#21222c,#ff5555,#50fa7b,#f1fa8c,#bd93f9,#ff79c6,#8be9fd,#f8f8f2,#6272a4,#ff6e6e,#69ff94,#ffffa5,#d6acff,#ff92df,#a4ffff,#ffffff" },
        { "#ffffff", "#000000", "#ffff00", "#000000,#ff4040,#40ff40,#ffff40,#4080ff,#ff40ff,#40ffff,#ffffff,#808080,#ff8080,#80ff80,#ffff80,#80c0ff,#ff80ff,#80ffff,#ffffff" } };
    static int theme(Context c) { return Math.max(0, Math.min(THEMES.length - 1, prefs(c).getInt("theme", 0))); }
    static int background(Context c) { return 0xff000000 | Integer.parseInt(THEME[theme(c)][1].substring(1), 16); }
    static void applyTheme(Context c) {
        String[] t = THEME[theme(c)]; Properties p = new Properties();
        p.setProperty("foreground", t[0]); p.setProperty("background", t[1]); p.setProperty("cursor", t[2]);
        String[] n = t[3].split(","); for (int i = 0; i < n.length; i++) p.setProperty("color" + i, n[i]);
        TerminalColors.COLOR_SCHEME.updateWith(p);
    }

    // ---- font: Android's monospace, or a .ttf/.otf of the user's (~/.config/nixbox/font.ttf), e.g. with Persian letters ----
    static File fontFile(Context c) { return new File(Box.root(c), "home/nixbox/.config/nixbox/font.ttf"); }
    static Typeface typeface(Context c) {
        if (prefs(c).getBoolean("customFont", false)) { File f = fontFile(c); if (f.canRead()) try { return Typeface.createFromFile(f); } catch (RuntimeException e) { Box.say("font: " + e.getMessage()); } }
        return Typeface.MONOSPACE;
    }
    static boolean bidi(Context c) { return prefs(c).getBoolean("bidi", true); }
    static boolean tmux(Context c) { return prefs(c).getBoolean("tmux", false); }
    static boolean wakeLock(Context c) { return prefs(c).getBoolean("wakeLock", false); }

    // ---- the row of extra keys: ~/.config/nixbox/keys, one key a line: LABEL SEQUENCE, or LABEL CTRL|ALT|PASTE|COPY|FIND ----
    static final String DEFAULT_KEYS = "# NixBox CLI keys: one key a line, LABEL SEQUENCE. Escapes: \\e \\t \\n \\r \\\\ \\xHH \\s (a space).\n"
        + "# Special: CTRL, ALT (hold for the next key), PASTE, COPY (the whole screen), FIND. Change it and choose Settings > Reload keys.\n"
        + "ESC \\e\nTAB \\t\nCTRL CTRL\nALT ALT\n- -\n/ /\n| |\n← \\e[D\n↓ \\e[B\n↑ \\e[A\n→ \\e[C\nPASTE PASTE\n";
    static File keysFile(Context c) { return new File(Box.root(c), "home/nixbox/.config/nixbox/keys"); }
    /** Label and what it sends (or a special word), in order; the default row when the file is missing or has no key. */
    static List<String[]> keys(Context c) {
        List<String[]> k = parseKeys(read(keysFile(c))); return k.isEmpty() ? parseKeys(DEFAULT_KEYS) : k;
    }
    static List<String[]> parseKeys(String text) {
        List<String[]> out = new ArrayList<>(); if (text == null) return out;
        for (String line : text.split("\n")) {
            line = line.trim(); if (line.isEmpty() || line.startsWith("#")) continue;
            int sp = line.indexOf(' '); if (sp <= 0) continue;
            String label = line.substring(0, sp), seq = line.substring(sp + 1).trim();
            if (seq.equals("CTRL") || seq.equals("ALT") || seq.equals("PASTE") || seq.equals("COPY") || seq.equals("FIND")) { out.add(new String[] { label, null, seq }); continue; }
            String s = unescape(seq); if (!s.isEmpty() && out.size() < 24) out.add(new String[] { label, s, null });
        }
        return out;
    }
    static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i); if (ch != '\\' || i + 1 == s.length()) { b.append(ch); continue; }
            char n = s.charAt(++i);
            switch (n) { case 'e': b.append('\u001b'); break; case 't': b.append('\t'); break; case 'n': b.append('\n'); break; case 'r': b.append('\r'); break; case 's': b.append(' '); break; case '\\': b.append('\\'); break;
                case 'x': { int v = i + 2 < s.length() ? hex(s.substring(i + 1, i + 3)) : -1; if (v >= 0) { b.append((char) v); i += 2; } else b.append("\\x"); break; }
                default: b.append('\\').append(n); }
        }
        return b.toString();
    }
    private static int hex(String h) { try { return Integer.parseInt(h, 16); } catch (NumberFormatException e) { return -1; } }
    static String read(File f) {
        if (!f.canRead() || f.length() > 1 << 20) return null;
        try (InputStream in = new FileInputStream(f)) { return new String(Device.readAll(in), "UTF-8"); } catch (IOException e) { return null; }
    }

    // ---- links: the URL at a column of a line, or null ----
    static final Pattern URL = Pattern.compile("(?i)\\b(?:https?|ftp)://[^\\s<>\"'`]+|\\bwww\\.[a-z0-9-]+\\.[^\\s<>\"'`]+");
    static String urlAt(String line, int column) {
        Matcher m = URL.matcher(line);
        while (m.find()) if (column >= m.start() && column < m.end()) { String u = m.group().replaceAll("[).,;:!?\\]]+$", ""); if (column >= m.start() + u.length()) return null; return u.startsWith("www.") ? "https://" + u : u; }
        return null;
    }

    // ---- finding text: positions (row, first column, last column) of each match in rows, the oldest first ----
    static List<int[]> find(List<String> rows, int firstRow, String what, boolean ignoreCase) {
        List<int[]> out = new ArrayList<>(); if (what == null || what.isEmpty()) return out;
        String w = ignoreCase ? what.toLowerCase(Locale.ROOT) : what;
        for (int i = 0; i < rows.size(); i++) {
            String r = ignoreCase ? rows.get(i).toLowerCase(Locale.ROOT) : rows.get(i);
            for (int at = r.indexOf(w); at >= 0; at = r.indexOf(w, at + 1)) out.add(new int[] { firstRow + i, at, at + w.length() - 1 });
        }
        return out;
    }
    /** Compares secrets in a time that does not depend on where they differ. */
    static boolean constantEquals(String a, String b) { if (a == null || b == null || a.length() != b.length()) return false; int d = 0; for (int i = 0; i < a.length(); i++) d |= a.charAt(i) ^ b.charAt(i); return d == 0; }
}
