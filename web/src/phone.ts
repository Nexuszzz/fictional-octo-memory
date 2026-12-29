import type { Call, Device } from "@twilio/voice-sdk";

/** A phone call from the browser. The token can only reach Halo Drone; there is no number to choose. */
export type BrowserCall = { seat: string; key: (digit: string) => void; hangUp: () => void };

export async function callFromBrowser(site: string, onEnd: (problem?: string) => void): Promise<BrowserCall> {
  const answer = await fetch("/api/browser-call", { method: "POST" });
  if (answer.status === 429) throw new Error("Too many calls from this connection. Try again in an hour, or use a phone.");
  if (!answer.ok) throw new Error("Browser calls are not set up here. Please use a phone.");
  const { token, seat } = (await answer.json()) as { token: string; seat: string };
  const sdk = await import("@twilio/voice-sdk"); // loaded only when somebody calls
  const device: Device = new sdk.Device(token);
  let call: Call;
  try {
    call = await device.connect({ params: { seat, site } });
  } catch {
    device.destroy();
    throw new Error("The call could not start. Check that this page may use your microphone.");
  }
  const over = (problem?: string) => { device.destroy(); onEnd(problem); };
  call.on("disconnect", () => over());
  call.on("error", () => over("The call was interrupted."));
  return { seat, key: (digit) => call.sendDigits(digit), hangUp: () => call.disconnect() };
}

const COUNTRIES: Record<string, string> = { "+1": "the US, Canada", "+44": "the UK", "+49": "Germany", "+60": "Malaysia", "+61": "Australia", "+62": "Indonesia", "+65": "Singapore", "+91": "India", "+33": "France", "+31": "the Netherlands", "+353": "Ireland", "+34": "Spain", "+81": "Japan" };
/** "the US, Canada and Indonesia" */
export function callable(codes: string[]): string {
  const names = codes.flatMap((c) => (COUNTRIES[c] ?? c).split(", "));
  return names.length > 1 ? `${names.slice(0, -1).join(", ")} and ${names.at(-1)}` : names[0] ?? "";
}

const REFUSED: Record<string, string> = {
  number: "This does not look like a full phone number. Start with the country code, such as +1.",
  country: "Halo cannot call this country.",
  soon: "Halo has just called this number. Wait a minute, then try again.",
  again: "Halo does not call this number again today.",
  later: "You have asked for several calls. Try again in an hour.",
  today: "Halo has made all its calls for today. You can answer in this page instead.",
  full: "All training lines are busy right now. Try again in a few minutes, or answer in this page.",
  cap: "Halo has used its call time for today. You can answer in this page instead.",
};
/** Halo phones the visitor. The seat shows that call on this page. */
export async function callMe(number: string, site: string, lang: "en" | "id"): Promise<string> {
  const answer = await fetch("/api/call-me", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ number, site, lang }) }).catch(() => null);
  const { seat, error } = (await answer?.json().catch(() => ({})) ?? {}) as { seat?: string; error?: string };
  if (!seat) throw new Error(REFUSED[error ?? ""] ?? "The call could not start. You can answer in this page instead.");
  return seat;
}
