import type { Call, Device } from "@twilio/voice-sdk";

/** A phone call from the browser. The token can only reach Halo Drone; there is no number to choose. */
export type BrowserCall = { seat: string; key: (digit: string) => void; hangUp: () => void };

export async function callFromBrowser(onEnd: (problem?: string) => void): Promise<BrowserCall> {
  const answer = await fetch("/api/browser-call", { method: "POST" });
  if (answer.status === 429) throw new Error("Too many calls from this connection. Try again in an hour, or use a phone.");
  if (!answer.ok) throw new Error("Browser calls are not set up here. Please use a phone.");
  const { token, seat } = (await answer.json()) as { token: string; seat: string };
  const sdk = await import("@twilio/voice-sdk"); // loaded only when somebody calls
  const device: Device = new sdk.Device(token);
  let call: Call;
  try {
    call = await device.connect({ params: { seat } });
  } catch {
    device.destroy();
    throw new Error("The call could not start. Check that this page may use your microphone.");
  }
  const over = (problem?: string) => { device.destroy(); onEnd(problem); };
  call.on("disconnect", () => over());
  call.on("error", () => over("The call was interrupted."));
  return { seat, key: (digit) => call.sendDigits(digit), hangUp: () => call.disconnect() };
}
