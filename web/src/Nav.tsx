import type { ReactNode } from "react";
import { Menu } from "./account/Menu";

/** Every page of Halo, in the order in which somebody new should see them. ``long`` is left out on a narrow phone. */
const PAGES = [["story", "/", "How it works", ""], ["demo", "/#demo", "Live demo", ""], ["desk", "/admin/", "Dashboard", ""], ["drone", "/control/", "Drone", " camera"]] as const;
export type Page = (typeof PAGES)[number][0];

export function Nav({ here }: { here?: Page }) {
  return <nav className="modes" aria-label="Pages">{PAGES.map(([id, to, name, long]) => <a key={id} href={to} aria-current={here === id ? "page" : undefined}>{name}{long && <span className="long">&nbsp;{long.trim()}</span>}</a>)}</nav>;
}

/** ``locked`` leaves the account out: the real village has a password of its own, and two ways in side by side would only confuse. */
export function TopBar({ here, locked = false, children }: { here?: Page; locked?: boolean; children?: ReactNode }) {
  return (
    <header className="top">
      <a className="brand" href="/" aria-label="Halo, how it works"><img src="/icon.svg" alt="" width="32" height="32" /><span>Halo</span></a>
      <Nav here={here} />
      <div className="end">{children}{!locked && <Menu />}</div>
    </header>
  );
}
