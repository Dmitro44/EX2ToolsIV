package com.ex2tools.iv.voice;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothProfile;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;

import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Voice dialing: resolves a spoken contact name (fuzzy, case endings tolerant) or a number
 * against the system contacts database and places the call through the stock dialer / Telecom.
 */
public final class VoiceCalls {

    private static final long CACHE_MS = 60_000L;
    private static final int MAX_CHOICES = 5;

    public static final class Contact {
        public final String name;
        public final String number;
        public final int type;
        public final boolean starred;
        public final long lastUsed;

        Contact(String name, String number, int type, boolean starred, long lastUsed) {
            this.name = name;
            this.number = number;
            this.type = type;
            this.starred = starred;
            this.lastUsed = lastUsed;
        }

        public String label() {
            String n = name == null ? "" : name.trim();
            return n.isEmpty() ? number : n;
        }
    }

    public static final class Lookup {
        public Contact contact;
        public String number;
        public List<Contact> choices;
    }

    private static final Object LOCK = new Object();
    private static List<Contact> cache = new ArrayList<>();
    private static long cacheAt;
    private static List<Contact> pendingChoices;
    private static volatile boolean asking;
    private static volatile String lastPrompt = "";

    public static boolean isAsking() {
        return asking;
    }

    public static String lastPrompt() {
        return lastPrompt == null ? "" : lastPrompt;
    }

    private VoiceCalls() {
    }

    public static void invalidate() {
        synchronized (LOCK) {
            cacheAt = 0;
        }
    }

    public static void clearPending() {
        synchronized (LOCK) {
            pendingChoices = null;
        }
    }

    public static boolean hasPending() {
        synchronized (LOCK) {
            return pendingChoices != null && !pendingChoices.isEmpty();
        }
    }

   /** Grants contacts/call runtime permissions through pm (system uid). */
    public static void ensurePermissions(Context c) {
        ensurePermission(c, Manifest.permission.READ_CONTACTS);
        ensurePermission(c, Manifest.permission.CALL_PHONE);
    }

    public static List<String> contactNames(Context c) {
        List<Contact> list = contacts(c);
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Contact contact : list) {
            String n = contact.name == null ? "" : contact.name.trim();
            if (!n.isEmpty() && !"(unknown)".equalsIgnoreCase(n) && seen.add(n.toLowerCase(Locale.ROOT))) {
                out.add(n);
                if (out.size() >= 80) break;
            }
        }
        return out;
    }

    private static List<Contact> contacts(Context c) {
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (cacheAt > 0 && now - cacheAt < CACHE_MS) return cache;
            List<Contact> out = new ArrayList<>();
            if (!hasPermission(c, Manifest.permission.READ_CONTACTS)) {
                if (ensurePermission(c, Manifest.permission.READ_CONTACTS)) {
                    // granted now
                } else {
                    cache = out;
                    cacheAt = System.currentTimeMillis();
                    return out;
                }
            }
            Cursor cur = null;
            try {
                ContentResolver cr = c.getContentResolver();
                String[] proj = {
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.STARRED,
                        ContactsContract.CommonDataKinds.Phone.LAST_TIME_USED
                };
                cur = cr.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj,
                        null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC");
                if (cur != null) {
                    while (cur.moveToNext()) {
                        String name = cur.getString(0);
                        String number = cur.getString(1);
                        if (number == null || number.trim().isEmpty()) continue;
                        int type = cur.getInt(2);
                        boolean starred = cur.getInt(3) != 0;
                        long lastUsed = cur.getLong(4);
                        out.add(new Contact(name == null ? "" : name, number.trim(), type, starred, lastUsed));
                    }
                }
            } catch (Throwable t) {
                LogStore.add(c, "voice contacts query failed: " + t);
            } finally {
                if (cur != null) {
                    try {
                        cur.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            cache = out;
            cacheAt = System.currentTimeMillis();
            return out;
        }
    }

    private static boolean hasPermission(Context c, String perm) {
        return ContextCompat.checkSelfPermission(c, perm) == PackageManager.PERMISSION_GRANTED;
    }

    /** As system uid we can grant runtime permissions to ourselves through pm. */
    private static boolean ensurePermission(Context c, String perm) {
        if (hasPermission(c, perm)) return true;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c",
                    "pm grant " + c.getPackageName() + " " + perm});
            p.waitFor();
            LogStore.add(c, "voice pm grant " + perm + " exit=" + p.exitValue());
        } catch (Throwable t) {
            LogStore.add(c, "voice pm grant " + perm + " failed: " + t);
        }
        return hasPermission(c, perm);
    }

    /**
     * Runs when the user says a call command. Handles pending "which contact?" choice as well.
     * Returns reply text; null if the phrase is not a call command at all.
     */
    public static String handle(Context c, String normalized, String rawText) {
        if (normalized == null) return null;
        asking = false;
        lastPrompt = "";
        List<Contact> pending;
        synchronized (LOCK) {
            pending = pendingChoices;
        }
        boolean callTrigger = VoiceText.has(normalized, "позвони", "позвонить", "набери", "набрать",
                "вызови", "вызвать", "названивай", "звони");
        if (pending != null && !pending.isEmpty() && !callTrigger) {
            String resolved = resolvePending(c, normalized, pending);
            if (resolved != null) return resolved;
            synchronized (LOCK) {
                pendingChoices = null;
            }
        }
        if (!callTrigger) return null;
        synchronized (LOCK) {
            pendingChoices = null;
        }
        String target = extractTarget(normalized);
        if (target.isEmpty()) return "Кому позвонить?";
        String digits = extractNumber(target, rawText);
        if (digits != null) {
            if (digits.length() < 3) return "Не понял номер";
            return dial(c, digits, null);
        }
        Lookup lookup = findContact(c, target);
        if (lookup.choices != null && !lookup.choices.isEmpty()) {
            synchronized (LOCK) {
                pendingChoices = lookup.choices;
            }
            String msg = "Уточните: " + choicesPrompt(lookup.choices);
            asking = true;
            lastPrompt = msg;
            LogStore.add(c, "voice call clarify: " + msg);
            return null;
        }
        if (lookup.contact == null) return "Контакт не найден: " + target;
        return dial(c, lookup.contact.number, lookup.contact.label());
    }

    private static String choicesPrompt(List<Contact> choices) {
        String[] ord = {"первый", "второй", "третий", "четвертый", "пятый"};
        StringBuilder sb = new StringBuilder();
        int n = Math.min(choices.size(), ord.length);
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(i == n - 1 ? " или " : ", ");
            sb.append("«").append(ord[i]).append("» — ").append(choices.get(i).label());
        }
        return sb.toString();
    }

    private static String resolvePending(Context c, String normalized, List<Contact> pending) {
        if (VoiceText.has(normalized, "отмена", "отмени", "нет", "не надо", "стоп")) {
            synchronized (LOCK) {
                pendingChoices = null;
            }
            return "Отмена";
        }
        String[] ordinals = {"первый", "второй", "третий", "четвертый", "пятый"};
        String[] cardinals = {"один", "два", "три", "четыре", "пять"};
        String digitized = VoiceText.digitize(normalized);
        for (int i = 0; i < ordinals.length && i < pending.size(); i++) {
            boolean ordinal = normalized.contains(ordinals[i])
                    || normalized.contains(cardinals[i])
                    || (i == 0 && (normalized.contains("первого") || normalized.contains("одного")))
                    || (i == 1 && (normalized.contains("второго") || normalized.contains("двух")))
                    || (i == 2 && (normalized.contains("третьего") || normalized.contains("трех")))
                    || digitizedToken(digitized, i + 1);
            if (ordinal) {
                synchronized (LOCK) {
                    pendingChoices = null;
                }
                Contact chosen = pending.get(i);
                return dial(c, chosen.number, chosen.label());
            }
        }
        // maybe the user repeated the name or part of it
        Contact best = null;
        int bestScore = 0;
        for (Contact contact : pending) {
            int score = nameScore(normalized, contact.name);
            if (score > bestScore) {
                bestScore = score;
                best = contact;
            }
        }
        if (best != null && bestScore > 0) {
            synchronized (LOCK) {
                pendingChoices = null;
            }
            return dial(c, best.number, best.label());
        }
        return null;
    }

    private static boolean digitizedToken(String digitized, int value) {
        if (digitized == null || digitized.isEmpty()) return false;
        for (String token : digitized.split(" ")) {
            if (token.equals(String.valueOf(value))) return true;
        }
        return false;
    }

    private static String extractTarget(String normalized) {
        String t = normalized;
        t = t.replaceFirst("^(пожалуйста\\s+)?(позвони|позвонить|набери|набрать|вызови|вызвать|названивай|звони)(\\s+пожалуйста)?\\s+", " ");
        t = t.replaceFirst("^(мне\\s+|пожалуйста\\s+)+", "");
        t = t.replaceFirst("^на\\s+", " ");
        t = t.replaceAll("\\s+(пожалуйста|номер|телефон|телефону|мобильный|сотовый)$", " ");
        t = t.replaceAll("^\\s*(номер|телефон)\\s+", " ");
        return t.replaceAll("\\s+", " ").trim();
    }

    private static String extractNumber(String normalizedTarget, String rawText) {
        // numbers from ASR may arrive as digits or as Russian number words
        String digitized = VoiceText.digitize(normalizedTarget == null ? "" : normalizedTarget);
        if (digitized.isEmpty()) digitized = VoiceText.digitize(rawText == null ? "" : rawText);
        StringBuilder digits = new StringBuilder();
        boolean plus = false;
        boolean started = false;
        for (int i = 0; i < digitized.length(); i++) {
            char ch = digitized.charAt(i);
            if (ch >= '0' && ch <= '9') {
                digits.append(ch);
                started = true;
            } else if (ch == '+' && !started) {
                plus = true;
            }
        }
        if (digits.length() >= 3) {
            return (plus ? "+" : "") + digits;
        }
        return null;
    }

    private static Lookup findContact(Context c, String target) {
        Lookup out = new Lookup();
        List<Contact> list = contacts(c);
        if (list.isEmpty()) return out;
        String[] queryTokens = target.split(" ");
        List<Contact> best = new ArrayList<>();
        int bestScore = 0;
        for (Contact contact : list) {
            String norm = VoiceText.normalize(contact.name);
            if (norm.isEmpty()) continue;
            String[] nameTokens = norm.split(" ");
            int score = 0;
            boolean allMatched = true;
            for (String q : queryTokens) {
                if (q.length() < 2) continue;
                int bestToken = 0;
                for (String nt : nameTokens) {
                    if (q.equals(nt)) {
                        bestToken = Math.max(bestToken, 4);
                    } else if (VoiceWidgets.tokenMatch(q, nt)) {
                        bestToken = Math.max(bestToken, 2);
                    }
                }
                if (bestToken == 0) {
                    allMatched = false;
                    break;
                }
                score += bestToken;
            }
            if (!allMatched || score <= 0) continue;
            // all tokens of short contact names should be covered when query has enough info
            if (score > bestScore) {
                bestScore = score;
                best.clear();
                best.add(contact);
            } else if (score == bestScore) {
                best.add(contact);
            }
        }
        if (best.isEmpty()) return out;
        // merge contacts with the same display name choosing preferred number
        List<Contact> unique = new ArrayList<>();
        for (Contact contact : best) {
            boolean merged = false;
            for (int i = 0; i < unique.size(); i++) {
                Contact ex = unique.get(i);
                if (ex.name.equalsIgnoreCase(contact.name)) {
                    if (numberRank(contact) > numberRank(ex)) unique.set(i, contact);
                    merged = true;
                    break;
                }
            }
            if (!merged) unique.add(contact);
        }
        if (unique.size() == 1) {
            out.contact = unique.get(0);
        } else {
            Collections.sort(unique, (a, b) -> {
                if (a.starred != b.starred) return a.starred ? -1 : 1;
                int r = numberRank(b) - numberRank(a);
                if (r != 0) return r;
                return Long.compare(b.lastUsed, a.lastUsed);
            });
            if (unique.size() > MAX_CHOICES) unique = new ArrayList<>(unique.subList(0, MAX_CHOICES));
            out.choices = unique;
        }
        return out;
    }

    private static int nameScore(String normalized, String name) {
        String norm = VoiceText.normalize(name);
        if (norm.isEmpty()) return 0;
        int score = 0;
        for (String q : normalized.split(" ")) {
            if (q.length() < 2) continue;
            for (String nt : norm.split(" ")) {
                if (q.equals(nt)) score += 4;
                else if (VoiceWidgets.tokenMatch(q, nt)) score += 2;
            }
        }
        return score;
    }

    private static int numberRank(Contact contact) {
        int rank = 0;
        if (contact.type == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE) rank += 4;
        if (contact.starred) rank += 2;
        return rank;
    }

    /** Places a call through ACTION_CALL (falls back to ACTION_DIAL). */
    public static String dial(Context c, String rawNumber, String who) {
        String number = dialable(rawNumber);
        if (number.length() < 3) return "Не понял номер";
        LogStore.add(c, "voice call: hfp=" + headsetState(c) + " who=" + who);
        if (!hasPermission(c, Manifest.permission.CALL_PHONE)) {
            ensurePermission(c, Manifest.permission.CALL_PHONE);
        }
        Intent call = new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null));
        call.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(call);
            return who != null && !who.isEmpty() ? "Звоню: " + who : "Набираю " + number;
        } catch (SecurityException se) {
            LogStore.add(c, "voice call permission: " + se);
        } catch (Throwable t) {
            LogStore.add(c, "voice call failed: " + t);
        }
        try {
            Intent dial = new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null));
            dial.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(dial);
            return who != null && !who.isEmpty() ? "Открываю набор: " + who : "Открываю набор: " + number;
        } catch (Throwable t) {
            LogStore.add(c, "voice dial failed: " + t);
            return "Не удалось открыть звонилку";
        }
    }

    private static int headsetState(Context c) {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) return -1;
            if (!hasPermission(c, Manifest.permission.BLUETOOTH)) return -2;
            return adapter.getProfileConnectionState(BluetoothProfile.HEADSET);
        } catch (Throwable t) {
            return -3;
        }
    }

    static String dialable(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        StringBuilder sb = new StringBuilder();
        boolean plus = s.startsWith("+");
        if (plus) sb.append('+');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') sb.append(ch);
        }
        return sb.toString();
    }
}
