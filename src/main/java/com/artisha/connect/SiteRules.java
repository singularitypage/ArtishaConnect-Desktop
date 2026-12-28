package com.artisha.connect;

import java.net.IDN;
import java.net.URI;
import java.util.Locale;

/** Normalizes user-entered sites/URLs into a domain suffix or IP literal used by sing-box rules. */
final class SiteRules {
    private SiteRules() {}

    static String normalizeSite(String raw) {
        if (raw == null) return "";
        String source = raw.trim();
        if (source.isEmpty()) return "";
        while (source.startsWith("*.")) source = source.substring(2);
        if (source.startsWith(".")) source = source.substring(1);
        String candidate = source.contains("://") ? source : "http://" + source;
        String host = null;
        try {
            URI uri = new URI(candidate);
            host = uri.getHost();
        } catch (Exception ignored) {}
        String value = host == null ? source : host;
        value = value.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("[") && value.endsWith("]")) value = value.substring(1, value.length() - 1);
        value = value.replaceAll("\\.+$", "");
        int slash = value.indexOf('/');
        if (slash >= 0) value = value.substring(0, slash);
        if (value.isEmpty() || value.length() > 253) return "";
        if (isIpLiteral(value)) return value;
        try { value = IDN.toASCII(value, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT); }
        catch (Exception e) { return ""; }
        value = value.replaceAll("\\.+$", "");
        if (!value.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*")) return "";
        return value;
    }

    static boolean isIpLiteral(String value) {
        return isIpv4(value) || isIpv6(value);
    }

    /** sing-box expects a CIDR even for a single address. */
    static String cidr(String value) {
        if (isIpv4(value)) return value + "/32";
        if (isIpv6(value)) return value + "/128";
        return value;
    }

    private static boolean isIpv4(String value) {
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) return false;
            for (int i = 0; i < part.length(); i++) if (!Character.isDigit(part.charAt(i))) return false;
            try { if (Integer.parseInt(part) > 255) return false; } catch (Exception e) { return false; }
        }
        return true;
    }

    private static boolean isIpv6(String value) {
        if (!value.contains(":")) return false;
        if (!value.matches("[0-9a-fA-F:.]+%?[0-9a-zA-Z_.-]*")) return false;
        // Let the JDK validate the literal; a bracketed literal cannot trigger a DNS lookup.
        try { return java.net.InetAddress.getByName("[" + value + "]") != null; }
        catch (Exception ignored) { return false; }
    }
}
