package fr.cerostudio.api.module;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Modules forbidden by some servers. */
final class ServerRules {

    private final Map<String, Set<String>> domainsByModule = new HashMap<>();

    /** @param rules module id, then its forbidden domains separated by commas */
    void load(Map<String, String> rules) {
        for (Map.Entry<String, String> rule : rules.entrySet()) {
            Set<String> domains = domainsByModule.computeIfAbsent(rule.getKey(), id -> new TreeSet<>());
            for (String domain : rule.getValue().split(",")) {
                String host = host(domain);
                if (!host.isEmpty()) domains.add(host);
            }
        }
    }

    /** A rule on "example.org" also applies to "play.example.org". */
    boolean isForbidden(String moduleId, String serverAddress) {
        Set<String> domains = domainsByModule.get(moduleId);
        if (domains == null || serverAddress == null) return false;
        String host = host(serverAddress);
        for (String domain : domains) {
            if (host.equals(domain) || host.endsWith("." + domain)) return true;
        }
        return false;
    }

    private static String host(String address) {
        String host = address.trim().toLowerCase(Locale.ROOT);
        int port = host.lastIndexOf(':');
        // More than one colon is an IPv6 address, which only has a port after brackets.
        if (port >= 0 && (host.indexOf(':') == port || host.startsWith("[") && port > host.indexOf(']'))) {
            host = host.substring(0, port);
        }
        return host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
    }
}
