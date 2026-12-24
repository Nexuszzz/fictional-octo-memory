package id.naufal.tellotouch.ai;

import static org.junit.Assert.*;
import org.junit.Test;

/** Pengujian siklus pilihan suara deteksi orang (Hari Ibu -> Kakashi -> Asli). */
public final class PersonSoundVoiceTest {
    @Test
    public void defaultVoiceIsHariIbuAndCyclesCleanly() {
        assertEquals(PersonSound.Voice.HARI_IBU, PersonSound.Voice.read(null));
        assertEquals(PersonSound.Voice.HARI_IBU, PersonSound.Voice.read("UNKNOWN"));
        assertEquals(PersonSound.Voice.HARI_IBU, PersonSound.Voice.read("HARI_IBU"));
        assertEquals(PersonSound.Voice.KAKASHI, PersonSound.Voice.HARI_IBU.next());
        assertEquals(PersonSound.Voice.ORIGINAL, PersonSound.Voice.KAKASHI.next());
        assertEquals(PersonSound.Voice.HARI_IBU, PersonSound.Voice.ORIGINAL.next());
        assertTrue(PersonSound.Voice.HARI_IBU.label.contains("Selamat Hari Ibu"));
    }
}
