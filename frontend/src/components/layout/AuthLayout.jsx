import React from "react";

export function AuthLayout({ children }) {
  return (
    <div className="min-h-screen w-full flex items-center justify-center p-4 bg-bg bg-radial-gradient">
      <div className="w-full max-w-md p-8 rounded-2xl border border-border bg-surface shadow-lg">
        {children}
      </div>
    </div>
  );
}

export default AuthLayout;
