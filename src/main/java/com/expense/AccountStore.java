package com.expense;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Local, single-instance account storage. No plaintext passwords or recovery codes on disk. */
public final class AccountStore {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ITERATIONS = 600_000;
    private final Path root;
    private final Map<String, ExpenseStore> stores = new HashMap<>();

    public AccountStore(Path root) throws IOException {
        this.root = root;
        Files.createDirectories(root.resolve("accounts"));
        Files.createDirectories(root.resolve("users"));
    }
    static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static String username(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_]{3,24}"))
            throw new IllegalArgumentException("Use 3–24 letters, numbers or underscores for your username.");
        return value.toLowerCase(Locale.ROOT);
    }
    private static void validatePassword(String value) {
        if (value == null || value.length() < 12 || value.length() > 128)
            throw new IllegalArgumentException("Choose a password of 12–128 characters.");
    }
    private static byte[] hash(String password, byte[] salt) {
        var spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
        finally { spec.clearPassword(); }
    }
    private static byte[] digest(String token) {
        try { return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)); }
        catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    private static String encode(byte[] b) { return Base64.getEncoder().encodeToString(b); }
    private static byte[] decode(String s) { return Base64.getDecoder().decode(s); }
    private Path account(String name) { return root.resolve("accounts").resolve(name + ".properties"); }
    private Properties load(String name) throws IOException {
        Path p = account(name);
        if (!Files.exists(p)) return null;
        Properties props = new Properties();
        try (var in = Files.newInputStream(p)) { props.load(in); }
        return props;
    }
    private String save(String name, String password) throws IOException {
        byte[] salt = new byte[16]; RANDOM.nextBytes(salt);
        String recovery = token();
        var props = new Properties();
        props.setProperty("salt", encode(salt));
        props.setProperty("passwordHash", encode(hash(password, salt)));
        props.setProperty("recoveryHash", encode(digest(recovery)));
        Path p = account(name), tmp = Files.createTempFile(p.getParent(), "account-", ".tmp");
        try {
            try (var out = Files.newOutputStream(tmp)) { props.store(out, "Local expense account"); }
            try { Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
        return recovery;
    }
    public synchronized String register(String rawName, String password) throws IOException {
        String name = username(rawName);
        validatePassword(password);
        if (Files.exists(account(name))) throw new IllegalArgumentException("This username is already registered.");
        return save(name, password);
    }
    public synchronized String authenticate(String rawName, String password) throws IOException {
        if (password == null || password.length() > 128) return null;
        String name;
        try { name = username(rawName); } catch (IllegalArgumentException e) { name = ""; }
        Properties p = name.isEmpty() ? null : load(name);
        byte[] computed = hash(password, p == null ? new byte[16] : decode(p.getProperty("salt")));
        boolean matches = MessageDigest.isEqual(computed, p == null ? new byte[32] : decode(p.getProperty("passwordHash")));
        return p != null && matches ? name : null;
    }
    public synchronized String reset(String rawName, String recovery, String newPassword) throws IOException {
        validatePassword(newPassword);
        String name;
        try { name = username(rawName); } catch (IllegalArgumentException e) { return null; }
        var p = load(name);
        if (p == null || recovery == null || !MessageDigest.isEqual(digest(recovery.strip()), decode(p.getProperty("recoveryHash"))))
            return null;
        return save(name, newPassword);
    }
    /** Deletes only the authenticated account and its own expense file. */
    public synchronized boolean deleteAccount(String rawName, String password) throws IOException {
        String name = authenticate(rawName, password);
        if (name == null) return false;
        // Remove expenses first: if this fails, the account still exists and can retry.
        Files.deleteIfExists(root.resolve("users").resolve(name).resolve("expenses.tsv"));
        stores.remove(name);
        Files.delete(account(name));
        return true;
    }
    public synchronized ExpenseStore expenses(String name) throws IOException {
        name = username(name);
        if (!Files.exists(account(name))) throw new IllegalArgumentException("Unknown account.");
        ExpenseStore store = stores.get(name);
        if (store == null) {
            store = new ExpenseStore(root.resolve("users").resolve(name).resolve("expenses.tsv"));
            stores.put(name, store);
        }
        return store;
    }
}
