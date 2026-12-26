package id.skom.drone;

import static org.junit.Assert.*;
import org.junit.Test;

public final class OperatorLockTest {
    private long now = 1000;

    @Test public void aPinOpensAndIsNeverStored() {
        OperatorLock first = new OperatorLock("", () -> now);
        assertFalse(first.set() || first.open());
        for (String bad : new String[]{null, "", "123", "123456789", "12a4", " 1234"}) assertNull(bad, first.choose(bad));
        String kept = first.choose("2468");
        assertTrue(first.open()); assertFalse(kept.contains("2468"));
        OperatorLock later = new OperatorLock(kept, () -> now);
        assertTrue(later.set()); assertFalse(later.open());
        assertFalse(later.enter("2469") || later.enter(null) || later.open());
        assertTrue(later.enter("2468") && later.open());
        later.close(); assertFalse(later.open());
    }
    @Test public void fiveMistakesLockItForAMinute() {
        OperatorLock lock = new OperatorLock(new OperatorLock("", () -> now).choose("2468"), () -> now);
        for (int i = 0; i < 5; i++) assertFalse(lock.enter("0000"));
        assertEquals(60_000, lock.waitMs());
        assertFalse("the right PIN waits as well", lock.enter("2468"));
        now += 60_001;
        assertTrue(lock.enter("2468"));
    }
    @Test public void twoPhonesWithTheSamePinKeepDifferentPrints() {
        assertNotEquals(new OperatorLock("", () -> now).choose("2468"), new OperatorLock("", () -> now).choose("2468"));
    }
    @Test public void aBrokenPrintOpensNothing() {
        assertFalse(new OperatorLock("nonsense", () -> now).enter("2468"));
    }
    @Test public void onlyEncryptedHaloAddressesAndRealNumbersAreUsed() {
        assertEquals("https://halo.example.com", HubPolicy.site(" https://halo.example.com/admin "));
        for (String bad : new String[]{null, "", "http://halo.example.com", "localhost", "javascript:alert(1)", "a b.com"}) assertNull(bad, HubPolicy.site(bad));
        assertTrue(HubPolicy.phone("+6281234567890"));
        for (String bad : new String[]{null, "", "0812", "+62 812", "*21*0812#"}) assertFalse(bad, HubPolicy.phone(bad));
        assertFalse(HubPolicy.isHubProcess("id.skom.drone:web"));
    }
}
