package id.zekken.moontopia.ai;

import id.zekken.moontopia.core.PersonBox;
import id.zekken.moontopia.core.PersonFrameGate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class PeopleResult {
    public final List<PersonBox> boxes;
    public final long frameAt,copyMs,inferenceMs;
    public PeopleResult(List<PersonBox> boxes,long frameAt,long copyMs,long inferenceMs){this.boxes=Collections.unmodifiableList(new ArrayList<>(boxes));this.frameAt=frameAt;this.copyMs=copyMs;this.inferenceMs=inferenceMs;}
    public boolean fresh(long now){return PersonFrameGate.fresh(frameAt,now);}
}
