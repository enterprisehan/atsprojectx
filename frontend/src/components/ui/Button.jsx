import React from "react";
import { Loader2 } from "lucide-react";

const variants = {
  primary: "bg-gradient-to-r from-indigo-600 to-indigo-700 hover:from-indigo-700 hover:to-indigo-800 text-white shadow-sm shadow-indigo-500/20 border-transparent",
  secondary: "bg-surface-2 hover:bg-border text-text border-border-strong shadow-xs",
  outline: "bg-transparent border-border-strong hover:bg-surface-2 text-text shadow-xs",
  ghost: "bg-transparent border-transparent hover:bg-surface-2 text-text-muted hover:text-text shadow-none",
  danger: "bg-red-600 hover:bg-red-700 text-white shadow-sm shadow-red-500/20 border-transparent",
  success: "bg-emerald-600 hover:bg-emerald-700 text-white shadow-sm shadow-emerald-500/20 border-transparent",
};

const sizes = {
  sm: "h-8 px-3 text-xs gap-1.5 rounded-md",
  md: "h-9.5 px-4 text-sm gap-2 rounded-lg",
  lg: "h-11 px-5 text-base gap-2.5 rounded-xl",
};

export function Button({
  variant = "secondary",
  size = "md",
  loading = false,
  disabled = false,
  icon: Icon,
  children,
  className = "",
  type = "button",
  ...props
}) {
  const baseClasses = "inline-flex items-center justify-center font-medium transition-all duration-150 border active:scale-[0.98] disabled:opacity-50 disabled:pointer-events-none disabled:transform-none select-none";
  const variantClass = variants[variant] || variants.secondary;
  const sizeClass = sizes[size] || sizes.md;

  return (
    <button
      type={type}
      disabled={disabled || loading}
      className={`${baseClasses} ${variantClass} ${sizeClass} ${className}`}
      {...props}
    >
      {loading ? (
        <Loader2 className="w-4 h-4 animate-spin text-current shrink-0" />
      ) : Icon ? (
        <Icon className="w-4 h-4 shrink-0" />
      ) : null}
      {children && <span>{children}</span>}
    </button>
  );
}

export default Button;
