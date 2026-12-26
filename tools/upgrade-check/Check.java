package sh.belfry.upgradecheck;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Runs inside the installed app (its user, its Keystore entries, its files) on an emulator with the real AndroidKeyStore: see run.sh.
 * Only the framework and reflection, so the same file works in the released version and in the next one. Everything here is made up.
 */
public class Check extends Instrumentation {
    // public keys of the secrets 1 and 2; nobody's
    static final String ME = "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798";
    static final String BUNKER = "c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5";
    static final String K = "f9308a019258c31049344f85f89d5229b531c845836f99b08601f113bce036f9";
    static final String SECRET = "0000000000000000000000000000000000000000000000000000000000000003";
    // the second account: secrets 4 and 5, a key that came in a pack: 6
    static final String ME2 = "e493dbf1c10d80f3581e4904930b1404cc6c13900ee0758474fa94abe8c4cd13";
    static final String SECRET2 = "0000000000000000000000000000000000000000000000000000000000000004";
    static final String K2 = "2f8bde4d1a07209355b4a7250a5c5128e88b84bddc619ab7cba8d569b240efe4";
    static final String KSECRET2 = "0000000000000000000000000000000000000000000000000000000000000005";
    static final String KPACK = "fff97bd5755eeea420453a14355235d382f6472f8568a18b2f057a1460297556";
    static final String KSECRETPACK = "0000000000000000000000000000000000000000000000000000000000000006";
    static final String DOMAIN2 = "second-check.invalid";
    static final String ID2 = ME2 + "@" + DOMAIN2;
    static final String UNSENT2 = "The second account's, never sent";
    static final String REC2 = "aaaaaaaaaaaaaaaa", RECGONE = "bbbbbbbbbbbbbbbb";
    static final String DOMAIN = "upgrade-check.invalid";
    static final String UNSENT = "Written before the update, never sent";
    static final String ALIAS = "belfry.session";

    private String step;
    private final StringBuilder said = new StringBuilder();

    @Override public void onCreate(Bundle args) { super.onCreate(args); step = args.getString("step", ""); start(); }

    @Override public void onStart() {
        super.onStart();
        Bundle out = new Bundle();
        int code = Activity.RESULT_OK;
        try {
            Context c = getTargetContext();
            switch (step) {
                case "seed": seed(c); break;
                case "unsent": unsent(c); break;
                case "kept": kept(c); break;
                case "live": live(c); break;
                case "second": second(c); break;
                case "first": first(c); break;
                case "forget": forget(); break;
                case "replaced": replaced(c); break;
                default: throw new IllegalArgumentException("step " + step);
            }
            say("PASSED " + step);
        } catch (Throwable t) {
            code = Activity.RESULT_CANCELED;
            java.io.StringWriter w = new java.io.StringWriter();
            t.printStackTrace(new java.io.PrintWriter(w));
            say("FAILED " + step + "\n" + w);
        }
        out.putString(Instrumentation.REPORT_KEY_STREAMRESULT, said.toString());
        finish(code, out);
    }

    private void say(String s) { said.append(s).append('\n'); }
    private void must(boolean ok, String what) { if (!ok) throw new AssertionError(what); say("ok: " + what); }

    // ---- what the app keeps, read without its code ----

    private static KeyStore store() throws Exception { KeyStore k = KeyStore.getInstance("AndroidKeyStore"); k.load(null); return k; }
    private static SharedPreferences secrets(Context c) { return c.getSharedPreferences("belfry.secrets", Context.MODE_PRIVATE); }

    private static String read(Context c, String name) throws Exception {
        String stored = secrets(c).getString(name, null);
        if (stored == null) return null;
        byte[] p = Base64.decode(stored, Base64.NO_WRAP);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, (SecretKey) store().getKey(ALIAS, null), new GCMParameterSpec(128, p, 1, p[0]));
        ci.updateAAD(name.getBytes("UTF-8"));
        return new String(ci.doFinal(p, 1 + p[0], p.length - 1 - p[0]), "UTF-8");
    }

    /** Written by the installed version's own code. */
    private static void write(Context c, String name, String value) throws Exception {
        Class<?> cl = c.getClassLoader().loadClass("sh.belfry.app.data.Secrets");
        Object s = null;
        for (java.lang.reflect.Constructor<?> k : cl.getDeclaredConstructors()) {
            k.setAccessible(true);
            Class<?>[] p = k.getParameterTypes();
            if (p.length == 1) s = k.newInstance(c);
            else if (p.length == 2) s = k.newInstance(c, null);
            if (s != null) break;
        }
        cl.getMethod("set", String.class, String.class).invoke(s, name, value);
    }

    private static Object call(Object on, String name, Object... args) throws Exception {
        for (java.lang.reflect.Method m : on.getClass().getMethods())
            if (m.getName().equals(name) && m.getParameterTypes().length == args.length) { m.setAccessible(true); return m.invoke(on, args); }
        throw new NoSuchMethodException(on.getClass() + "." + name);
    }

    // ---- the steps ----

    /** In the released version: one account that can't reach any server, with a conversation key. */
    private void seed(Context c) throws Exception {
        must(!store().containsAlias(ALIAS) && secrets(c).getAll().isEmpty(), "a fresh install");
        account(c, "session", DOMAIN, ME, SECRET);
        account(c, "session@a2", DOMAIN2, ME2, SECRET2);
        String id = ME + "@" + DOMAIN;
        write(c, "accounts", "{\"v\":1,\"current\":\"" + id + "\",\"next\":3,\"accounts\":[" + onList(id, "", DOMAIN, ME, "Ana") + "," + onList(ID2, "a2", DOMAIN2, ME2, "Ben") + "]}");
        write(c, "enc-keys", "{\"account\":\"" + ME + "\",\"keys\":[" + key(K, SECRET, "g:pod-garden-00", true) + "],\"convs\":{\"g:pod-garden-00\":1766000000},\"notes\":{}}");
        write(c, "enc-keys@a2", "{\"account\":\"" + ME2 + "\",\"keys\":[" + key(K2, KSECRET2, "g:pod-kitchen-0", true) + "," + key(KPACK, KSECRETPACK, "g:pod-attic-000", false) + "],\"convs\":{\"g:pod-kitchen-0\":1766000000},\"notes\":{}}");
        must(read(c, "session").contains(ME), "the released version's own code wrote the session with the Keystore's key");
        // something only this very key opens
        write(c, "upgrade-probe", "made before the update");
    }

    private static void account(Context c, String name, String domain, String me, String secret) throws Exception {
        String r = "wss://relay." + domain;
        String community = "{\"domain\":\"" + domain + "\",\"name\":\"Upgrade check\",\"groupsRelay\":\"wss://groups." + domain + "\",\"mainRelay\":\"" + r + "\",\"signerRelays\":[\"" + r + "\"],"
            + "\"blossom\":\"https://files." + domain + "\",\"apiBase\":\"https://api." + domain + "\",\"channelInvites\":\"\",\"follows\":\"\",\"authorize\":\"\",\"token\":\"\",\"revoke\":\"\",\"logout\":\"\",\"admins\":[],\"chatUrl\":\"https://chat." + domain + "\"}";
        write(c, name, "{\"community\":" + community + ",\"bunkerUrl\":\"bunker://" + BUNKER + "?relay=" + r + "\",\"clientSecret\":\"" + secret + "\",\"pubkey\":\"" + me + "\"}");
    }
    private static String onList(String id, String slot, String domain, String me, String name) {
        return "{\"id\":\"" + id + "\",\"slot\":\"" + slot + "\",\"domain\":\"" + domain + "\",\"pubkey\":\"" + me + "\",\"name\":\"" + name + "\",\"address\":\"\",\"community\":\"Upgrade check\",\"picture\":\"\"}";
    }
    /** MINE: made here; else as a released version kept one that came in a key pack (no entry set). */
    private static String key(String K, String k, String conv, boolean mine) {
        return "{\"K\":\"" + K + "\",\"k\":\"" + k + "\",\"conv\":\"" + conv + "\",\"maker\":\"" + K + "\",\"at\":1766000000,\"mine\":" + mine + ",\"group\":true," + (mine ? "\"lists\":\"x\",\"claimed\":\"x\"}" : "\"lists\":\"\"}");
    }

    /** The first is the one that was open when the update came. */
    private void first(Context c) throws Exception {
        write(c, "accounts", read(c, "accounts").replace("\"current\":\"" + ID2 + "\"", "\"current\":\"" + ME + "@" + DOMAIN + "\""));
        must(c.getDatabasePath("belfry-a2.db").exists(), "both accounts have their database");
    }

    /** The running app switches to the second account, as a tap on it does. */
    private void second(Context c) throws Exception {
        Object state = running(c);
        ClassLoader l = c.getClassLoader();
        Class<?> cont = l.loadClass("kotlin.coroutines.Continuation");
        Object none = l.loadClass("kotlin.coroutines.EmptyCoroutineContext").getField("INSTANCE").get(null);
        Object k = java.lang.reflect.Proxy.newProxyInstance(l, new Class<?>[]{cont}, (on, m, a) -> m.getName().equals("getContext") ? none : null);
        call(state, "switchTo", ID2, k);
        Object session = null;
        for (int i = 0; i < 120; i++) { session = call(call(state, "getSession"), "getValue"); if (session != null && ID2.equals(call(session, "getAccountId"))) break; Thread.sleep(250); }
        must(session != null && ID2.equals(call(session, "getAccountId")), "the second account opened");
        Object enc3 = call(session, "getEnc3");
        must(enc3 != null && call(enc3, "key", K2) != null && call(enc3, "key", K) == null, "it holds its own conversation key, not the first account's");
        must((Boolean) call(enc3, "storeReady"), "its key record is saved");
        must(read(c, "enc-keys@a2").contains(KSECRET2) && read(c, "enc-keys@a2").contains(KSECRETPACK), "with both its keys");
        must(read(c, "enc-keys").contains(SECRET), "and the first account's record is there");
    }

    /** After the released version opened the account once (its database is there): a message it could not send. */
    private void unsent(Context c) throws Exception {
        must(read(c, "accounts").contains(ME), "the released version kept the account");
        long now = System.currentTimeMillis() / 1000;
        put(c, "belfry.db", UNSENT, now);
        put(c, "belfry-a2.db", UNSENT2, now);
        // recordings not posted: the second account's, and one of an account that left
        java.io.File dir = new java.io.File(c.getFilesDir(), "recordings"); dir.mkdirs();
        for (String[] x : new String[][]{{REC2, ID2}, {RECGONE, "ab".repeat(32) + "@gone.invalid"}}) {
            text(new java.io.File(dir, x[0] + ".aac"), "sound");
            text(new java.io.File(dir, x[0] + ".json"), "{\"id\":\"" + x[0] + "\",\"account\":\"" + x[1] + "\",\"groupId\":\"general\",\"startedAt\":1766000000000,\"ms\":1000,\"state\":\"stopped\"}");
        }
        for (String d : new String[]{"open", "play"}) { java.io.File f = new java.io.File(c.getCacheDir(), d); f.mkdirs(); text(new java.io.File(f, "left.bin"), "private"); }
    }

    private static void text(java.io.File f, String s) throws Exception { try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { o.write(s.getBytes("UTF-8")); } }

    private static void put(Context c, String name, String words, long now) {
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(c.getDatabasePath(name).getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
            db.execSQL("INSERT INTO outbox (local_id, created_at, json) VALUES (?, ?, ?)", new Object[]{"local-upgrade", now,
                "{\"localId\":\"local-upgrade\",\"target\":\"groups\",\"kind\":9,\"content\":\"" + words + "\",\"tags\":[[\"h\",\"general\"]],\"created_at\":" + now + ",\"attachments\":[],\"status\":\"queued\",\"tries\":0}"});
        }
    }

    /** The unsent message of one account is in its own database, and the other's isn't. */
    private void waits(Context c, String name, String words, String others) {
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(c.getDatabasePath(name).getPath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor q = db.rawQuery("SELECT json FROM outbox", null)) {
            StringBuilder all = new StringBuilder();
            while (q.moveToNext()) all.append(q.getString(0));
            must(all.indexOf(words) >= 0 && all.indexOf(others) < 0, "the unsent message in " + name + ", and only this account's");
        }
    }

    /** What must be the same after every start of the new version. */
    private void kept(Context c) throws Exception {
        must("made before the update".equals(read(c, "upgrade-probe")), "the same key: what was written before the update opens");
        must(read(c, "session").contains(SECRET), "the session");
        must(read(c, "accounts").contains(ME + "@" + DOMAIN), "the account on the list");
        String keys = read(c, "enc-keys");
        must(keys.contains(K) && keys.contains(SECRET), "the conversation key");
        must(!secrets(c).contains("enc-keys:new"), "no record started over");
        SharedPreferences plain = c.getSharedPreferences("belfry.keystore", Context.MODE_PRIVATE);
        must(plain.getAll().isEmpty(), "no failure counted, nothing replaced: " + plain.getAll());
        waits(c, "belfry.db", UNSENT, UNSENT2);
        must(read(c, "session@a2").contains(SECRET2) && read(c, "accounts").contains(ID2), "the second account and its session");
        String keys2 = read(c, "enc-keys@a2");
        must(keys2.contains(KSECRET2) && keys2.contains(KSECRETPACK) && !keys2.contains(SECRET), "the second account's keys, also the one from a pack, not the first's");
        waits(c, "belfry-a2.db", UNSENT2, UNSENT);
        java.io.File dir = new java.io.File(c.getFilesDir(), "recordings");
        must(new java.io.File(dir, REC2 + ".aac").exists() && new java.io.File(dir, REC2 + ".json").exists(), "the second account's recording");
        must(!new java.io.File(dir, RECGONE + ".aac").exists(), "the recording of an account that left is gone");
        for (String d : new String[]{"open", "play"}) must(!new java.io.File(new java.io.File(c.getCacheDir(), d), "left.bin").exists(), "what the released version left in " + d + " is gone");
    }

    private Object running(Context c) throws Exception {
        final Object[] made = new Object[2]; // the app's state is made on the main thread, as its screen does
        runOnMainSync(() -> { try { made[0] = call(c.getApplicationContext(), "getState"); call(made[0], "boot"); } catch (Exception e) { made[1] = e; } });
        if (made[1] != null) throw (Exception) made[1];
        return made[0];
    }

    /** The new version itself, running: it opened the account, holds the key, and writes its record through the real Keystore. */
    private void live(Context c) throws Exception {
        Object state = running(c);
        Object session = null;
        for (int i = 0; i < 120 && session == null; i++) { session = call(call(state, "getSession"), "getValue"); if (session == null) Thread.sleep(250); }
        must(session != null && (ME + "@" + DOMAIN).equals(call(session, "getAccountId")), "the account that was open opened by itself");
        Object enc3 = call(session, "getEnc3");
        must(enc3 != null && call(enc3, "key", K) != null, "the app holds the conversation key");
        call(enc3, "noteEncrypted", "g:pod-after-update", 1766000001L);
        must((Boolean) call(enc3, "storeReady"), "its key record is saved");
        must(read(c, "enc-keys").contains("g:pod-after-update"), "and really is on the phone");
        must(((String) call(session, "diagnostics")).contains("encryption keys: saved on this phone\n"), "Diagnostics says so");
        kept(c);
    }

    /** The Keystore loses its key, as after a reset. */
    private void forget() throws Exception { store().deleteEntry(ALIAS); must(!store().containsAlias(ALIAS), "the key is gone"); }

    /** After a start without the key: a new one, said why, and storing works again. */
    private void replaced(Context c) throws Exception {
        must(store().containsAlias(ALIAS), "a new key");
        must(c.getSharedPreferences("belfry.keystore", Context.MODE_PRIVATE).getBoolean("key-replaced", false), "it is known to be new");
        write(c, "upgrade-probe", "made with the new key");
        must("made with the new key".equals(read(c, "upgrade-probe")), "storing works again");
    }
}
