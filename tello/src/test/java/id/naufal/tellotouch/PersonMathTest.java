package id.naufal.tellotouch;

import id.naufal.tellotouch.ai.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PersonMathTest {
    @Test public void inverseLetterboxPreservesWideVideoCoordinates() {
        BoxMath.Fit fit = BoxMath.fit(320, 320, 960, 720);
        assertEquals(40, fit.top(), .001f);
        PersonBox b = BoxMath.person(new float[]{.275f, .25f, .725f, .75f}, 0, .9f, .45f, fit, 320);
        assertNotNull(b); assertEquals(.2f, b.top(), .001f); assertEquals(.8f, b.bottom(), .001f);
        assertEquals(.25f, b.left(), .001f); assertEquals(.75f, b.right(), .001f);
        BoxMath.Fit viewport = BoxMath.fit(600, 300, 960, 720);
        assertEquals(100, viewport.left(), .001f); assertEquals(400, viewport.width(), .001f);
    }
    @Test public void inverseLetterboxSupportsTallPhotosAndClipsPadding() {
        BoxMath.Fit fit = BoxMath.fit(320, 320, 200, 400);
        PersonBox b = BoxMath.person(new float[]{0, 0, 1, 1}, 0, .45f, .45f, fit, 320);
        assertNotNull(b); assertEquals(0, b.left(), 0); assertEquals(1, b.right(), 0);
        assertNull(BoxMath.person(new float[]{0, 0, 1, .1f}, 0, .9f, .45f, fit, 320));
    }
    @Test public void ignoreOtherClassesLowScoresAndMalformedBoxes() {
        BoxMath.Fit fit = BoxMath.fit(320, 320, 320, 320);
        float[] box = {0, 0, 1, 1};
        assertNull(BoxMath.person(box, 17, .99f, .45f, fit, 320));
        assertNull(BoxMath.person(box, 0, .449f, .45f, fit, 320));
        assertNull(BoxMath.person(box, 0, Float.NaN, .45f, fit, 320));
        assertNull(BoxMath.person(box, Float.NaN, .9f, .45f, fit, 320));
        assertNull(BoxMath.person(new float[]{0, 0, Float.POSITIVE_INFINITY, 1}, 0, .9f, .45f, fit, 320));
        assertNull(BoxMath.person(new float[]{1, 0, 0, 1}, 0, .9f, .45f, fit, 320));
    }
    @Test public void neverQueueASecondFrameAndRateLimitStarts() {
        FrameGate gate = new FrameGate(); FrameGate.Ticket t = gate.acquire(1000);
        assertNotNull(t); assertNull(gate.acquire(1500)); assertTrue(gate.complete(t, 1050));
        assertNull(gate.acquire(1199)); assertNotNull(gate.acquire(1200));
    }
    @Test public void stopThenRestartRejectsOldResultsAndKeepsBusyUntilComplete() {
        FrameGate gate = new FrameGate(); FrameGate.Ticket t = gate.acquire(1000);
        gate.invalidate(); assertNull(gate.acquire(1250)); assertFalse(gate.complete(t, 1300));
        FrameGate.Ticket next = gate.acquire(1301); assertNotNull(next);
        assertFalse(gate.complete(t, 1400)); assertNull(gate.acquire(1600));
        assertTrue(gate.complete(next, 1500));
    }
    @Test public void expiredResultsAreRejectedButReleaseWorkerSlot() {
        FrameGate gate = new FrameGate(); FrameGate.Ticket t = gate.acquire(1000);
        assertFalse(gate.complete(t, 2001)); assertNotNull(gate.acquire(2001));
        assertFalse(new PeopleResult(List.of(), 1000, 20).fresh(2001));
        assertTrue(new PeopleResult(List.of(), 1000, 20).fresh(2000));
    }
    @Test public void snapshotBoxesCannotBeMutatedAfterPublishing() {
        ArrayList<PersonBox> source = new ArrayList<>(); source.add(new PersonBox(0, 0, 1, 1, .9f));
        PeopleResult result = new PeopleResult(source, 1000, 20); source.clear(); assertEquals(1, result.boxes().size());
        assertThrows(UnsupportedOperationException.class, () -> result.boxes().clear());
    }
}
