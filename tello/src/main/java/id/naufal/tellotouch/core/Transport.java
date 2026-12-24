package id.naufal.tellotouch.core;

public interface Transport extends AutoCloseable {
    interface Listener { void telemetry(Telemetry value); void message(String value); }
    void connect(Listener listener) throws Exception;
    void send(String command) throws Exception;
    default void step(long now, double seconds) { }
    boolean simulator();
    @Override void close();
}
