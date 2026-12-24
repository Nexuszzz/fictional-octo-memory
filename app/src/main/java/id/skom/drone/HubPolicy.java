package id.skom.drone;

/**
 * Kebijakan routing dan isolasi proses untuk Hub SKOM DRONE.
 * Ditulis dalam Java murni tanpa ketergantungan Android agar mudah diuji lewat unit test (HubPolicyTest).
 */
public final class HubPolicy {
    public static final String ACTION_OPEN_HUB = "id.skom.drone.OPEN_HUB";
    public static final String PROCESS_TELLO = ":tello";
    public static final String PROCESS_NEO = ":neo";
    public static final String TELLO_ACTIVITY = "id.naufal.tellotouch.MainActivity";
    public static final String NEO_ACTIVITY = "id.zekken.moontopia.MainActivity";
    public static final String HUB_VERSION = "2.0.1";
    public static final String TELLO_VERSION = "1.15.2";
    public static final String NEO_VERSION = "1.0.13";

    /**
     * Daftar target modul drone yang tersedia di Hub beserta nama Activity dan proses OS masing-masing.
     */
    public enum Target {
        TELLO(TELLO_ACTIVITY, PROCESS_TELLO, "DJI Tello", TELLO_VERSION),
        NEO(NEO_ACTIVITY, PROCESS_NEO, "DJI Neo 1 (Moontopia)", NEO_VERSION);

        public final String activityClass;
        public final String processSuffix;
        public final String label;
        public final String moduleVersion;

        Target(String activityClass, String processSuffix, String label, String moduleVersion) {
            this.activityClass = activityClass;
            this.processSuffix = processSuffix;
            this.label = label;
            this.moduleVersion = moduleVersion;
        }
    }

    /**
     * Memeriksa apakah nama proses saat ini adalah proses utama Hub (bukan proses :tello maupun :neo).
     */
    public static boolean isHubProcess(String processName) {
        return processName != null && !processName.isEmpty()
                && !processName.endsWith(PROCESS_TELLO)
                && !processName.endsWith(PROCESS_NEO);
    }

    private HubPolicy() {}
}
