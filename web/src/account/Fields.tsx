import { useId, useState, type InputHTMLAttributes, type ReactNode } from "react";

type Props = Omit<InputHTMLAttributes<HTMLInputElement>, "onChange" | "value"> & { label: string; value: string; onText: (v: string) => void; error?: ReactNode; hint?: string };

/** A label, a field, and right below it what is wrong with it. */
export function Text({ label, value, onText, error, hint, type = "text", ...input }: Props) {
  const id = useId(), [open, setOpen] = useState(false), secret = type === "password";
  return (
    <div className={error ? "field bad" : "field"}>
      <label htmlFor={id}>{label}</label>
      <div>
        <input id={id} type={secret && open ? "text" : type} value={value} onChange={(e) => onText(e.target.value)} aria-invalid={!!error} aria-describedby={error || hint ? `${id}-note` : undefined} {...input} />
        {secret && <button type="button" onClick={() => setOpen((o) => !o)} aria-label={open ? "Hide the password" : "Show the password"}>{open ? "Hide" : "Show"}</button>}
      </div>
      {(error || hint) && <p id={`${id}-note`} role={error ? "alert" : undefined}>{error || hint}</p>}
    </div>
  );
}
