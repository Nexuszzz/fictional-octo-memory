const PLACES = [["user", "/", "User"], ["admin", "/admin/", "Admin"], ["drone", "/control/", "Drone"]] as const;

/** The three ways to use Halo, on every page. */
export function Nav({ here }: { here: (typeof PLACES)[number][0] }) {
  return <nav className="modes" aria-label="Mode">{PLACES.map(([id, to, name]) => <a key={id} href={to} aria-current={here === id ? "page" : undefined}>{name}</a>)}</nav>;
}
