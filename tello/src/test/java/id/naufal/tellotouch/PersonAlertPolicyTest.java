package id.naufal.tellotouch;

import id.naufal.tellotouch.ai.*;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PersonAlertPolicyTest {
    private PeopleResult person(long at) { return new PeopleResult(List.of(new PersonBox(.1f, .1f, .8f, .9f, .9f)), at, 20); }
    @Test public void freshLivePersonAllowsContinuousAudio() {
        assertTrue(PersonAlertPolicy.audible(true, true, true, 1100, person(1000), 1200));
        assertTrue(PersonAlertPolicy.audible(true, true, true, 1400, person(1300), 1500));
    }
    @Test public void muteImmediatelySuppressesExistingPerson() { assertFalse(PersonAlertPolicy.audible(false, true, true, 1000, person(1000), 1000)); }
    @Test public void backgroundOrAiOffAlwaysSuppresses() {
        assertFalse(PersonAlertPolicy.audible(true, false, true, 1000, person(1000), 1000));
        assertFalse(PersonAlertPolicy.audible(true, true, false, 1000, person(1000), 1000));
    }
    @Test public void emptyOrResetResultStopsAudio() {
        assertFalse(PersonAlertPolicy.audible(true, true, true, 1000, null, 1000));
        assertFalse(PersonAlertPolicy.audible(true, true, true, 1000, new PeopleResult(List.of(), 1000, 20), 1000));
    }
    @Test public void staleInferenceStopsDespiteFreshVideo() { assertFalse(PersonAlertPolicy.audible(true, true, true, 2500, person(1000), 2500)); }
    @Test public void missingOrStaleVideoStopsDespitePositiveResult() {
        assertFalse(PersonAlertPolicy.audible(true, true, true, 0, person(1000), 1000));
        assertFalse(PersonAlertPolicy.audible(true, true, true, 1000, person(2500), 2500));
    }
    @Test public void futureTimestampsCannotTriggerAudio() {
        assertFalse(PersonAlertPolicy.audible(true, true, true, 2000, person(1000), 1000));
        assertFalse(PersonAlertPolicy.audible(true, true, true, 1000, person(2000), 1000));
    }
}
