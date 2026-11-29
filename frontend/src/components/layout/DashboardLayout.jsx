import React from "react";

export function DashboardLayout({ header, metrics, main, sidebar, className = "" }) {
  return (
    <div className={`space-y-6 ${className}`}>
      {header && <div>{header}</div>}
      {metrics && <div>{metrics}</div>}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6 items-start">
        <div className="lg:col-span-2 space-y-6">{main}</div>
        {sidebar && <div className="space-y-6">{sidebar}</div>}
      </div>
    </div>
  );
}

export default DashboardLayout;
