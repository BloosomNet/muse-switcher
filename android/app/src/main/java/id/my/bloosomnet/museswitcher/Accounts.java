package id.my.bloosomnet.museswitcher;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** Daftar akun tersimpan lokal. Format baris: nama\tprofil */
final class Accounts {
    private static final String PREF = "akun";
    private static final String KEY = "daftar";

    static final class Account {
        final String name;
        final String profile;
        Account(String name, String profile) { this.name = name; this.profile = profile; }
    }

    static List<Account> load(Context ctx) {
        List<Account> out = new ArrayList<>();
        String raw = prefs(ctx).getString(KEY, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            String[] p = line.split("\t", 2);
            if (p.length == 2 && !p[0].isEmpty()) out.add(new Account(p[0], p[1]));
        }
        return out;
    }

    static void save(Context ctx, List<Account> list) {
        StringBuilder sb = new StringBuilder();
        for (Account a : list) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(a.name.replace('\t', ' ').replace('\n', ' '))
              .append('\t').append(a.profile);
        }
        prefs(ctx).edit().putString(KEY, sb.toString()).apply();
    }

    /** Nama profil WebView hanya boleh huruf/angka/-/_ */
    static String profileId(String name, List<Account> existing) {
        String base = name.toLowerCase().replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (base.isEmpty()) base = "akun";
        String id = base;
        int n = 2;
        while (contains(existing, id)) id = base + "-" + (n++);
        return id;
    }

    private static boolean contains(List<Account> list, String profile) {
        for (Account a : list) if (a.profile.equals(profile)) return true;
        return false;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    // ---- Config VPN per akun (rahasia, hanya di penyimpanan privat aplikasi) ----

    private static final String VPN_PREF = "vpn-per-akun";

    /** @return link config VPN akun ini, atau null bila belum ditempel. */
    static String loadVpnConfig(Context ctx, String profile) {
        String v = ctx.getSharedPreferences(VPN_PREF, Context.MODE_PRIVATE)
                .getString(profile, null);
        return v == null || v.trim().isEmpty() ? null : v;
    }

    static void saveVpnConfig(Context ctx, String profile, String configLink) {
        ctx.getSharedPreferences(VPN_PREF, Context.MODE_PRIVATE)
                .edit().putString(profile, configLink.trim()).apply();
    }

    static void clearVpnConfig(Context ctx, String profile) {
        ctx.getSharedPreferences(VPN_PREF, Context.MODE_PRIVATE)
                .edit().remove(profile).apply();
    }
}
