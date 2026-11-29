import React, { useState } from "react";
import { Search, AlertCircle, Eye, EyeOff, UploadCloud } from "lucide-react";

export function FormField({ label, id, required, hint, error, children, className = "" }) {
  const errorId = id && error ? `${id}-error` : undefined;
  const hintId = id && hint ? `${id}-hint` : undefined;

  return (
    <div className={`flex flex-col gap-1.5 mb-4 ${className}`}>
      {label && (
        <label htmlFor={id} className="text-xs font-semibold text-text-muted flex items-center justify-between">
          <span>
            {label}
            {required && <span className="text-red-500 ml-1">*</span>}
          </span>
        </label>
      )}
      {children}
      {error ? (
        <div id={errorId} role="alert" className="flex items-center gap-1 text-xs text-red-500 font-medium mt-0.5">
          <AlertCircle className="w-3.5 h-3.5 shrink-0" />
          <span>{error}</span>
        </div>
      ) : hint ? (
        <div id={hintId} className="text-[11.5px] text-text-faint">{hint}</div>
      ) : null}
    </div>
  );
}

export const Input = React.forwardRef(function Input(
  { className = "", error, id, "aria-describedby": ariaDescribedBy, ...props },
  ref
) {
  const describedBy = [ariaDescribedBy, error && id ? `${id}-error` : undefined]
    .filter(Boolean)
    .join(" ") || undefined;

  return (
    <input
      ref={ref}
      id={id}
      aria-invalid={Boolean(error)}
      aria-describedby={describedBy}
      className={`w-full h-9.5 px-3 py-2 bg-surface text-text text-sm rounded-lg border transition-all duration-150 outline-none placeholder:text-text-faint focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 disabled:opacity-50 disabled:bg-surface-2 ${
        error ? "border-red-500 focus:border-red-500 focus:ring-red-500/20" : "border-border-strong"
      } ${className}`}
      {...props}
    />
  );
});

export const PasswordInput = React.forwardRef(function PasswordInput(
  { className = "", error, id, "aria-describedby": ariaDescribedBy, ...props },
  ref
) {
  const [show, setShow] = useState(false);
  const describedBy = [ariaDescribedBy, error && id ? `${id}-error` : undefined]
    .filter(Boolean)
    .join(" ") || undefined;

  return (
    <div className="relative w-full">
      <input
        ref={ref}
        id={id}
        type={show ? "text" : "password"}
        aria-invalid={Boolean(error)}
        aria-describedby={describedBy}
        className={`w-full h-9.5 pl-3 pr-10 py-2 bg-surface text-text text-sm rounded-lg border transition-all duration-150 outline-none placeholder:text-text-faint focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 disabled:opacity-50 disabled:bg-surface-2 ${
          error ? "border-red-500 focus:border-red-500 focus:ring-red-500/20" : "border-border-strong"
        } ${className}`}
        {...props}
      />
      <button
        type="button"
        aria-label={show ? "Hide password" : "Show password"}
        className="absolute right-3 top-1/2 -translate-y-1/2 text-text-faint hover:text-text cursor-pointer"
        onClick={() => setShow((v) => !v)}
      >
        {show ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
      </button>
    </div>
  );
});

export const SelectInput = React.forwardRef(function SelectInput(
  { options = [], className = "", error, id, "aria-describedby": ariaDescribedBy, ...props },
  ref
) {
  const describedBy = [ariaDescribedBy, error && id ? `${id}-error` : undefined]
    .filter(Boolean)
    .join(" ") || undefined;

  return (
    <select
      ref={ref}
      id={id}
      aria-invalid={Boolean(error)}
      aria-describedby={describedBy}
      className={`w-full h-9.5 px-3 py-2 bg-surface text-text text-sm rounded-lg border transition-all duration-150 outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 disabled:opacity-50 disabled:bg-surface-2 ${
        error ? "border-red-500 focus:border-red-500 focus:ring-red-500/20" : "border-border-strong"
      } ${className}`}
      {...props}
    >
      {options.map((opt) => {
        const val = Array.isArray(opt) ? opt[0] : typeof opt === "object" ? opt.value : opt;
        const lbl = Array.isArray(opt) ? opt[1] : typeof opt === "object" ? opt.label : opt;
        return (
          <option key={String(val)} value={val}>
            {lbl}
          </option>
        );
      })}
    </select>
  );
});

export const TextareaInput = React.forwardRef(function TextareaInput(
  { className = "", error, id, "aria-describedby": ariaDescribedBy, ...props },
  ref
) {
  const describedBy = [ariaDescribedBy, error && id ? `${id}-error` : undefined]
    .filter(Boolean)
    .join(" ") || undefined;

  return (
    <textarea
      ref={ref}
      id={id}
      aria-invalid={Boolean(error)}
      aria-describedby={describedBy}
      className={`w-full min-h-[96px] p-3 bg-surface text-text text-sm rounded-lg border transition-all duration-150 outline-none resize-y placeholder:text-text-faint focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 disabled:opacity-50 disabled:bg-surface-2 ${
        error ? "border-red-500 focus:border-red-500 focus:ring-red-500/20" : "border-border-strong"
      } ${className}`}
      {...props}
    />
  );
});

export function SearchInput({ value, onChange, placeholder = "Search...", className = "", ...props }) {
  return (
    <div className={`relative flex-1 min-w-[200px] max-w-[400px] ${className}`}>
      <Search className="w-4 h-4 absolute left-3 top-1/2 -translate-y-1/2 text-text-faint pointer-events-none" />
      <input
        type="text"
        value={value}
        onChange={onChange}
        placeholder={placeholder}
        className="w-full h-9.5 pl-9 pr-3 bg-surface text-text text-sm rounded-lg border border-border-strong transition-all duration-150 outline-none placeholder:text-text-faint focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20"
        {...props}
      />
    </div>
  );
}

export function Checkbox({ label, checked, onChange, disabled = false, className = "" }) {
  return (
    <label className={`flex items-center gap-2 cursor-pointer select-none text-xs font-medium text-text ${disabled ? "opacity-50 cursor-not-allowed" : ""} ${className}`}>
      <input
        type="checkbox"
        checked={checked}
        onChange={onChange}
        disabled={disabled}
        className="w-4 h-4 rounded border-border-strong text-indigo-600 focus:ring-indigo-500/20"
      />
      {label && <span>{label}</span>}
    </label>
  );
}

export function Radio({ label, name, value, checked, onChange, disabled = false, className = "" }) {
  return (
    <label className={`flex items-center gap-2 cursor-pointer select-none text-xs font-medium text-text ${disabled ? "opacity-50 cursor-not-allowed" : ""} ${className}`}>
      <input
        type="radio"
        name={name}
        value={value}
        checked={checked}
        onChange={onChange}
        disabled={disabled}
        className="w-4 h-4 text-indigo-600 focus:ring-indigo-500/20"
      />
      {label && <span>{label}</span>}
    </label>
  );
}

export function Switch({ checked, onChange, label, disabled = false }) {
  return (
    <label className={`flex items-center gap-2 cursor-pointer select-none text-xs font-medium text-text ${disabled ? "opacity-50 cursor-not-allowed" : ""}`}>
      <button
        type="button"
        role="switch"
        aria-checked={checked}
        disabled={disabled}
        onClick={() => !disabled && onChange?.(!checked)}
        className={`w-9 h-5 rounded-full transition-colors relative flex items-center p-0.5 ${
          checked ? "bg-indigo-600" : "bg-border-strong"
        }`}
      >
        <span className={`w-4 h-4 rounded-full bg-white transition-transform ${checked ? "translate-x-4" : "translate-x-0"}`} />
      </button>
      {label && <span>{label}</span>}
    </label>
  );
}

export function FileInput({ onFileSelect, accept = ".pdf,.docx", label = "Upload Document", sublabel = "PDF or DOCX up to 5MB" }) {
  return (
    <div
      onClick={() => {
        const el = document.createElement("input");
        el.type = "file";
        el.accept = accept;
        el.onchange = (e) => onFileSelect?.(e.target.files[0]);
        el.click();
      }}
      className="p-6 border-2 border-dashed border-border-strong hover:border-indigo-500 bg-surface-2/40 hover:bg-indigo-500/5 rounded-xl cursor-pointer transition-all duration-150 text-center flex flex-col items-center justify-center gap-2"
    >
      <UploadCloud className="w-8 h-8 text-indigo-500" />
      <div className="text-sm font-semibold text-text">{label}</div>
      <div className="text-xs text-text-faint">{sublabel}</div>
    </div>
  );
}
