package id.skom.drone;

import static org.junit.Assert.*;
import id.naufal.tellotouch.TelloApplication;
import org.junit.Test;

public final class HubPolicyTest {
    @Test
    public void targetProcessesAreStrictlyIsolated() {
        assertNotEquals(HubPolicy.Target.TELLO.processSuffix, HubPolicy.Target.NEO.processSuffix);
        assertEquals(":tello", HubPolicy.Target.TELLO.processSuffix);
        assertEquals(":neo", HubPolicy.Target.NEO.processSuffix);
        assertEquals("id.naufal.tellotouch.MainActivity", HubPolicy.Target.TELLO.activityClass);
        assertEquals("id.zekken.moontopia.MainActivity", HubPolicy.Target.NEO.activityClass);
    }

    @Test
    public void applicationInitializationOnlyRunsInMatchingProcess() {
        assertTrue(HubPolicy.isHubProcess("id.skom.drone"));
        assertFalse(HubPolicy.isHubProcess("id.skom.drone:tello"));
        assertFalse(HubPolicy.isHubProcess("id.skom.drone:neo"));

        assertFalse("Hub must not spin up Tello ControlSession", TelloApplication.isTelloProcess("id.skom.drone"));
        assertFalse("Neo process must not spin up Tello ControlSession", TelloApplication.isTelloProcess("id.skom.drone:neo"));
        assertTrue("Tello process initializes Tello ControlSession", TelloApplication.isTelloProcess("id.skom.drone:tello"));

        assertFalse("Hub must not configure Neo WebView suffix", TelloApplication.isNeoProcess("id.skom.drone"));
        assertFalse("Tello process must not configure Neo WebView suffix", TelloApplication.isNeoProcess("id.skom.drone:tello"));
        assertTrue("Neo process configures isolated WebView suffix", TelloApplication.isNeoProcess("id.skom.drone:neo"));
    }
}
