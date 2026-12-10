package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Email addresses in the suggestion row: the ones this person has typed before, offered in
 * email and sign-in fields, and the end of an address as soon as an "@" is typed.
 */
public final class Emails {

    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$");
    /** Common address endings, offered after "@" when nothing remembered fits. */
    static final String[] DOMAINS = {"gmail.com", "outlook.com", "icloud.com", "yahoo.com", "hotmail.com", "proton.me"};

    public static boolean isEmail(String s) {
        return s != null && s.length() <= 254 && EMAIL.matcher(s.trim()).matches();
    }

    /** Characters an address can contain, so a partly typed one can be found before the cursor. */
    public static boolean addressChar(char c) {
        return Character.isLetterOrDigit(c) || c == '.' || c == '_' || c == '%' || c == '+' || c == '-' || c == '@';
    }

    /** The partly typed address just before the cursor ("" if none). */
    public static String token(String before) {
        if (before == null) return "";
        int i = before.length();
        while (i > 0 && addressChar(before.charAt(i - 1))) i--;
        return before.substring(i);
    }

    /**
     * Up to {@code n} suggestions for the address being typed.
     *
     * @param token       what is typed of it so far (may be empty)
     * @param remembered  addresses typed before, with how often
     * @param emailField  whether the field asks for an email or a sign-in name
     */
    public static List<String> suggest(String token, Map<String, Integer> remembered, boolean emailField, int n) {
        String t = token == null ? "" : token.trim();
        String lt = t.toLowerCase();
        List<Map.Entry<String, Integer>> known = new ArrayList<>(remembered.entrySet());
        known.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        LinkedHashSet<String> out = new LinkedHashSet<>();
        // whole addresses typed before that start with what's typed
        if (emailField || lt.contains("@") || lt.length() >= 3) {
            for (Map.Entry<String, Integer> e : known) {
                String a = e.getKey();
                if (a.toLowerCase().startsWith(lt) && !a.equalsIgnoreCase(t)) out.add(a);
                if (out.size() >= n) break;
            }
            if (!emailField && !lt.contains("@") && out.isEmpty()) return Collections.emptyList();
        }
        // after "@": the ends of addresses
        int at = t.indexOf('@');
        if (at > 0 && t.indexOf('@', at + 1) < 0 && out.size() < n) {
            String user = t.substring(0, at), dom = lt.substring(at + 1);
            LinkedHashSet<String> doms = new LinkedHashSet<>();
            for (Map.Entry<String, Integer> e : known) {
                String a = e.getKey();
                int i = a.indexOf('@');
                if (i > 0) doms.add(a.substring(i + 1).toLowerCase());
            }
            Collections.addAll(doms, DOMAINS);
            for (String d : doms) {
                if (out.size() >= n) break;
                if (d.startsWith(dom) && !d.equals(dom)) out.add(user + "@" + d);
            }
        }
        List<String> res = new ArrayList<>(out);
        return res.size() > n ? res.subList(0, n) : res;
    }
}
