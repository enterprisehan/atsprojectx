import { Loader } from "./primitives.jsx";

// Labeled text input (mirrors the legacy `inp` helper).
export function Field({ name, label, defaultValue = "", value, onChange, required, type = "text", placeholder }) {
  const controlled = value !== undefined;
  return (
    <div className="field">
      <label>{label}{required ? " *" : ""}</label>
      <input
        name={name}
        type={type}
        placeholder={placeholder}
        required={required}
        {...(controlled ? { value, onChange } : { defaultValue: defaultValue ?? "" })}
      />
    </div>
  );
}

// Labeled select (mirrors the legacy `sel` helper). options: string[] | [value,label][].
export function Select({ name, label, options, defaultValue = "", value, onChange, required }) {
  const controlled = value !== undefined;
  return (
    <div className="field">
      <label>{label}{required ? " *" : ""}</label>
      <select
        name={name}
        required={required}
        {...(controlled ? { value, onChange } : { defaultValue: String(defaultValue ?? "") })}
      >
        {options.map((o) => {
          const v = Array.isArray(o) ? o[0] : o;
          const t = Array.isArray(o) ? o[1] : o;
          return <option key={String(v)} value={v}>{t}</option>;
        })}
      </select>
    </div>
  );
}

export function Textarea({ name, label, defaultValue = "", placeholder, required }) {
  return (
    <div className="field">
      <label>{label}{required ? " *" : ""}</label>
      <textarea name={name} placeholder={placeholder} required={required} defaultValue={defaultValue ?? ""} />
    </div>
  );
}

// Primary submit button that shows a spinner while `loading`.
export function SubmitButton({ loading, children, className = "btn btn-primary", ...rest }) {
  return (
    <button className={className} disabled={loading} {...rest}>
      {loading ? <Loader /> : children}
    </button>
  );
}
