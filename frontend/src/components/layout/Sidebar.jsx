import React from "react";
import { NavLink, useNavigate } from "react-router-dom";
import { Sun, Moon, X, ChevronRight } from "lucide-react";
import { useAuth } from "../../state/AuthContext.jsx";
import { useTheme } from "../../state/ThemeContext.jsx";
import { useModal } from "../../state/ModalContext.jsx";
import { initials } from "../../lib/format.js";
import { buildGroupedNavItems, buildBottomItems } from "./navItems.js";
import ChangePasswordModal from "../../modals/ChangePasswordModal.jsx";
import logo from "../../assets/logo.png";

export default function Sidebar({ open, onClose }) {
  const auth = useAuth();
  const { theme, toggle } = useTheme();
  const { openModal } = useModal();
  const navigate = useNavigate();
  const u = auth.user || {};

  const groups = buildGroupedNavItems({ modules: auth.modules, isManagement: auth.isManagement });
  const bottomItems = buildBottomItems();

  function handleAction(key) {
    onClose?.();
    if (key === "logout") {
      auth.logout();
      navigate("/login");
    } else if (key === "add-candidate") {
      navigate("/candidates/new");
    } else if (key === "change-password") {
      openModal((close) => <ChangePasswordModal onClose={close} />);
    } else if (key === "help") {
      navigate("/help");
    }
  }

  return (
    <>
      {/* Mobile backdrop */}
      {open && (
        <div
          className="fixed inset-0 bg-black/50 backdrop-blur-xs z-40 md:hidden"
          onClick={onClose}
        />
      )}

      <aside className={`sidebar ${open ? "open" : ""}`} id="sidebar">
        {/* Header & Logo */}
        <div className="flex items-center justify-between p-2 pb-1 border-b border-border/40">
          <div className="brand brand-stack">
            <img src={logo} alt="HAN Digital" className="brand-logo h-7 w-auto object-contain" />
            <div className="text-[10px] tracking-widest uppercase font-bold text-text-muted mt-0.5">
              Talent Hiring Portal
            </div>
          </div>
          <button
            className="md:hidden p-1 text-text-muted hover:text-text rounded-lg"
            onClick={onClose}
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* User Profile Block */}
        <div className="profile-card flex-none">
          <div className="pic font-bold">{initials(u.name)}</div>
          <div className="pinfo">
            <div className="pname">{u.name || "User"}</div>
            <div className="prole">
              {auth.roleLabel || u.user_type || "Member"}
            </div>
          </div>
        </div>

        {/* Quick Actions matching UI Spec */}
        <div className="mx-3 my-2 p-2.5 rounded-xl bg-surface-2 border border-border space-y-1 flex-none shadow-2xs">
          <div className="text-[10px] font-bold uppercase tracking-wider text-text-faint px-1">Quick Actions</div>
          {auth?.isManagement && (
            <button
              type="button"
              onClick={() => { onClose?.(); navigate("/requirements/new"); }}
              className="w-full text-left px-2 py-1 rounded-lg text-xs font-semibold text-text-muted hover:text-text hover:bg-surface flex items-center gap-2 transition-colors cursor-pointer group"
            >
              <span className="text-primary font-black">+</span>
              <span className="truncate">Create Requirement</span>
            </button>
          )}
          <button
            type="button"
            onClick={() => { onClose?.(); navigate("/candidates/new"); }}
            className="w-full text-left px-2 py-1 rounded-lg text-xs font-semibold text-text-muted hover:text-text hover:bg-surface flex items-center gap-2 transition-colors cursor-pointer group"
          >
            <span className="text-blue-500 font-black">+</span>
            <span className="truncate">Add Candidate</span>
          </button>
          <button
            type="button"
            onClick={() => { onClose?.(); navigate("/calendar"); }}
            className="w-full text-left px-2 py-1 rounded-lg text-xs font-semibold text-text-muted hover:text-text hover:bg-surface flex items-center gap-2 transition-colors cursor-pointer group"
          >
            <span className="text-amber-500 font-black">+</span>
            <span className="truncate">Schedule Interview</span>
          </button>
        </div>

        {/* Navigation List */}
        <nav className="nav nav-scroll space-y-4">
          {groups.map((group) => (
            <div key={group.title} className="space-y-1">
              <h4 className="px-3 text-[10px] font-bold tracking-wider text-text-faint uppercase mb-1">
                {group.title}
              </h4>
              {group.items.map((n) => {
                const Icon = n.icon;
                if (n.disabled) {
                  return (
                    <div
                      key={n.key}
                      className="flex items-center gap-3 px-3 py-1.5 text-xs text-text-faint/50 cursor-not-allowed select-none"
                    >
                      {Icon && <Icon className="w-4 h-4 shrink-0 opacity-40" />}
                      <span className="truncate flex-1">{n.label}</span>
                      <span className="text-[9px] bg-surface-2 border border-border px-1 py-0.25 rounded text-text-faint scale-90 font-bold uppercase">{n.tag}</span>
                    </div>
                  );
                }
                return (
                  <NavLink
                    key={n.key}
                    to={`/${n.key}`}
                    onClick={onClose}
                    className={({ isActive }) =>
                      `flex items-center gap-3 px-3 py-1.5 text-sm font-medium rounded-lg transition-all duration-150 group ${isActive
                        ? "bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 font-semibold shadow-2xs"
                        : "text-text-muted hover:text-text hover:bg-surface-2"
                      }`
                    }
                  >
                    {({ isActive }) => (
                      <>
                        {Icon && (
                          <Icon
                            className={`w-4 h-4 shrink-0 transition-colors ${
                              isActive
                                ? "text-indigo-600 dark:text-indigo-400"
                                : "text-text-faint group-hover:text-indigo-500"
                            }`}
                          />
                        )}
                        <span className="truncate flex-1">{n.label}</span>
                        {n.tag && (
                          <span className="text-[9px] bg-border/40 border border-border/80 px-1 py-0.25 rounded text-text-faint scale-90 font-bold uppercase ml-auto">
                            {n.tag}
                          </span>
                        )}
                        {isActive && !n.tag && <ChevronRight className="w-3.5 h-3.5 opacity-60 ml-auto" />}
                      </>
                    )}
                  </NavLink>
                );
              })}
            </div>
          ))}
        </nav>

        {/* Footer Theme Toggle */}
        <div className="pt-2 border-t border-border mt-auto space-y-0.5 flex-none">
          {bottomItems.map((n) => {
            const Icon = n.icon;
            if (n.action) {
              return (
                <button
                  type="button"
                  key={n.key}
                  onClick={() => handleAction(n.key)}
                  className="w-full flex items-center gap-3 px-3 py-1.5 text-xs font-medium rounded-lg text-text-muted hover:text-text hover:bg-surface-2 transition-all duration-150 group text-left cursor-pointer"
                >
                  {Icon && <Icon className="w-4 h-4 text-text-faint group-hover:text-indigo-500 transition-colors shrink-0" />}
                  <span className="truncate">{n.label}</span>
                </button>
              );
            }
            return (
              <NavLink
                key={n.key}
                to={`/${n.key}`}
                onClick={onClose}
                className={({ isActive }) =>
                  `flex items-center gap-3 px-3 py-1.5 text-xs font-medium rounded-lg transition-all duration-150 group ${
                    isActive
                      ? "bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 font-semibold shadow-2xs"
                      : "text-text-muted hover:text-text hover:bg-surface-2"
                  }`
                }
              >
                {({ isActive }) => (
                  <>
                    {Icon && (
                      <Icon
                        className={`w-4 h-4 shrink-0 transition-colors ${
                          isActive
                            ? "text-indigo-600 dark:text-indigo-400"
                            : "text-text-faint group-hover:text-indigo-500"
                        }`}
                      />
                    )}
                    <span className="truncate flex-1">{n.label}</span>
                  </>
                )}
              </NavLink>
            );
          })}

          <button
            className="w-full flex items-center justify-between px-3 py-1.5 rounded-lg text-xs font-medium text-text-muted hover:text-text hover:bg-surface-2 transition-colors mt-1"
            onClick={toggle}
          >
            <span className="flex items-center gap-2">
              {theme === "dark" ? (
                <Sun className="w-4 h-4 text-amber-400" />
              ) : (
                <Moon className="w-4 h-4 text-indigo-500" />
              )}
              <span>{theme === "dark" ? "Light Mode" : "Dark Mode"}</span>
            </span>
          </button>
        </div>
      </aside>
    </>
  );
}
