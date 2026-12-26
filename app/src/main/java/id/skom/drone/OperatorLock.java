package id.skom.drone;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.function.LongSupplier;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * PIN untuk mode Operator. Yang disimpan hanya sidik PIN (PBKDF2 + garam), bukan PIN-nya. Setelah lima kali salah,
 * terkunci satu menit. Java murni tanpa Android supaya bisa diuji lewat OperatorLockTest.
 */
public final class OperatorLock {
    public static final int TRIES = 5;
    public static final long WAIT_MS = 60_000;
    private static final int ROUNDS = 60_000;

    private final LongSupplier clock;
    private String stored;
    private int wrong;
    private long lockedAt = -WAIT_MS;
    private boolean open;

    public OperatorLock(String stored, LongSupplier clock) { this.stored = stored == null ? "" : stored; this.clock = clock; }

    public boolean set() { return !stored.isEmpty(); }
    public boolean open() { return open; }
    public void close() { open = false; }
    public long waitMs() { return Math.max(0, lockedAt + WAIT_MS - clock.getAsLong()); }

    /** 4 sampai 8 angka. @return yang harus disimpan, atau null kalau PIN tidak memenuhi syarat */
    public String choose(String pin) {
        if (pin == null || !pin.matches("\\d{4,8}")) return null;
        byte[] salt = new byte[16]; new SecureRandom().nextBytes(salt);
        stored = Base64.getEncoder().encodeToString(salt) + ":" + Base64.getEncoder().encodeToString(hash(pin, salt));
        open = true; wrong = 0;
        return stored;
    }

    public boolean enter(String pin) {
        if (!set() || waitMs() > 0) return false;
        String[] parts = stored.split(":");
        if (parts.length == 2 && pin != null && pin.matches("\\d{4,8}")
                && MessageDigest.isEqual(hash(pin, Base64.getDecoder().decode(parts[0])), Base64.getDecoder().decode(parts[1]))) { wrong = 0; open = true; return true; }
        if (++wrong >= TRIES) { wrong = 0; lockedAt = clock.getAsLong(); }
        return false;
    }

    private static byte[] hash(String pin, byte[] salt) {
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 256)).getEncoded(); }
        catch (GeneralSecurityException missing) { throw new IllegalStateException(missing); }
    }
}
