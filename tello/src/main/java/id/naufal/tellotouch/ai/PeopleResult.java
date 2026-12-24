package id.naufal.tellotouch.ai;

import java.util.List;
import java.util.ArrayList;
import java.util.Collections;

public record PeopleResult(List<PersonBox> boxes, long frameAt, long elapsedMs) {
    public PeopleResult { boxes = Collections.unmodifiableList(new ArrayList<>(boxes)); }
    public boolean fresh(long now) { return now >= frameAt && now - frameAt <= FrameGate.MAX_AGE_MS; }
}
