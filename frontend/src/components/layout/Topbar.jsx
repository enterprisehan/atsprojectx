import React, { useEffect, useState } from "react";
import { useLocation, Link, useNavigate } from "react-router-dom";
import {
  Menu,
  ChevronRight,
  User,
  Search,
  Bell,
  X,
  CheckCheck,
  MessageSquareCheck,
  Layers,
  Award,
  AlertTriangle,
  CheckCircle2,
  ClipboardList,
  CalendarX,
} from "lucide-react";
import { useAuth } from "../../state/AuthContext.jsx";
import { useModal } from "../../state/ModalContext.jsx";
import { initials } from "../../lib/format.js";
import { titleForKey } from "./navItems.js";
import SearchModal from "../../modals/SearchModal.jsx";
import { api } from "../../lib/api.js";
import { useRefresh, EVT } from "../../lib/events.js";
import {
  getNotificationsForUser,
  markAsRead,
  markAllAsRead,
  NOTIF_TYPE,
} from "../../lib/notificationStore.js";
import { getQueueRoute } from "../../lib/constants.js";

function getNotifVisuals(type) {
  switch (type) {
    case NOTIF_TYPE.FEEDBACK_SENT:
      return {
        Icon: MessageSquareCheck,
        containerStyle: "bg-emerald-100 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-400",
        titleStyle: "text-emerald-700 dark:text-emerald-400",
      };
    case NOTIF_TYPE.FEEDBACK_RECEIVED:
      return {
        Icon: MessageSquareCheck,
        containerStyle: "bg-blue-100 text-blue-700 dark:bg-blue-950/50 dark:text-blue-400",
        titleStyle: "text-blue-700 dark:text-blue-400",
      };
    case NOTIF_TYPE.OFFER_ACCEPTED:
    case NOTIF_TYPE.RATE_CARD_ACCEPTED:
      return {
        Icon: Award,
        containerStyle: "bg-emerald-100 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-400",
        titleStyle: "text-emerald-700 dark:text-emerald-400",
      };
    case NOTIF_TYPE.OFFER_DECLINED:
    case NOTIF_TYPE.RATE_CARD_REVISION:
    case NOTIF_TYPE.JD_DECLINED:
      return {
        Icon: AlertTriangle,
        containerStyle: "bg-amber-100 text-amber-700 dark:bg-amber-950/50 dark:text-amber-400",
        titleStyle: "text-amber-700 dark:text-amber-400",
      };
    case NOTIF_TYPE.JD_CONFIRMED:
      return {
        Icon: CheckCircle2,
        containerStyle: "bg-teal-100 text-teal-700 dark:bg-teal-950/50 dark:text-teal-400",
        titleStyle: "text-teal-700 dark:text-teal-400",
      };
    case NOTIF_TYPE.LOGISTICS_SUBMITTED:
      return {
        Icon: ClipboardList,
        containerStyle: "bg-indigo-100 text-indigo-700 dark:bg-indigo-950/50 dark:text-indigo-400",
        titleStyle: "text-indigo-700 dark:text-indigo-400",
      };
    case NOTIF_TYPE.INTERVIEW_CANCELLED:
      return {
        Icon: CalendarX,
        containerStyle: "bg-rose-100 text-rose-700 dark:bg-rose-950/50 dark:text-rose-400",
        titleStyle: "text-rose-700 dark:text-rose-400",
      };
    default:
      return {
        Icon: Bell,
        containerStyle: "bg-blue-100 text-blue-700 dark:bg-blue-950/50 dark:text-blue-400",
        titleStyle: "text-blue-700 dark:text-blue-400",
      };
  }
}

export default function Topbar({ onMenu }) {
  const auth = useAuth();
  const u = auth.user || {};
  const location = useLocation();
  const navigate = useNavigate();
  const { openModal } = useModal();
  const key = location.pathname.replace(/^\//, "") || "dashboard";

  const [queues, setQueues] = useState([]);
  const [feedItems, setFeedItems] = useState([]);
  const [activeTab, setActiveTab] = useState("all");
  const [showNotifications, setShowNotifications] = useState(false);

  const fetchQueues = async () => {
    try {
      const res = await api.get("/applications/queues");
      if (res?.data) {
        setQueues(res.data);
      }
    } catch (err) {
      console.error("Failed to fetch queues for Topbar:", err);
    }
  };

  const updateFeed = () => {
    if (auth.user) {
      setFeedItems(getNotificationsForUser(auth.user.id || auth.user.user_id));
    } else {
      setFeedItems([]);
    }
  };

  useEffect(() => {
    if (auth.user) {
      fetchQueues();
      updateFeed();
    }
  }, [auth.user]);

  useRefresh(EVT.CANDIDATES, fetchQueues);
  useRefresh(EVT.NOTIFICATIONS, updateFeed);

  const handleOpenSearch = () => {
    openModal((close) => <SearchModal onClose={close} />);
  };

  useEffect(() => {
    const handleKeyDown = (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key === "k") {
        e.preventDefault();
        handleOpenSearch();
      }
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, []);

  const blockingQueues = queues.filter((q) => q.blocking && q.count > 0);
  const queueNotificationsCount = blockingQueues.reduce((sum, q) => sum + q.count, 0);
  const unreadFeedCount = feedItems.filter((item) => !item.read).length;
  const totalNotifications = queueNotificationsCount + unreadFeedCount;

  return (
    <header className="topbar sticky top-0 z-40 flex items-center justify-between px-6 py-3.5 border-b border-border bg-surface shadow-xs">
      <div className="flex items-center gap-4 flex-1">
        <button
          className="p-1.5 text-text-muted hover:text-text hover:bg-surface-2 rounded-lg md:hidden transition-colors"
          onClick={onMenu}
          aria-label="Toggle navigation menu"
        >
          <Menu className="w-5 h-5" />
        </button>

        {/* Breadcrumb / Title */}
        <div className="hidden sm:flex items-center gap-2 text-sm font-semibold text-text capitalize">
          <Link to="/dashboard" className="text-text-faint hover:text-indigo-600 transition-colors">
            ATS
          </Link>
          <ChevronRight className="w-3.5 h-3.5 text-text-faint" />
          <span className="text-text font-bold tracking-tight">{titleForKey(key)}</span>
        </div>

        {/* Global Search Input Button Trigger */}
        <button
          onClick={handleOpenSearch}
          className="flex items-center gap-2.5 px-3.5 py-1.5 rounded-xl border border-border bg-surface-2 hover:bg-surface hover:border-border-strong text-text-faint hover:text-text-muted transition-all text-xs w-52 sm:w-72 md:w-96 cursor-pointer shadow-2xs"
        >
          <Search className="w-3.5 h-3.5 text-text-faint" />
          <span className="truncate flex-1 text-left text-xs font-medium">Search candidates, requirements, applications...</span>
          <span className="hidden md:inline-flex items-center justify-center bg-surface border border-border px-1.5 py-0.5 rounded-md text-[10px] font-bold text-text-faint shadow-2xs">⌘ K</span>
        </button>
      </div>

      <div className="flex items-center gap-3 relative">
        {/* Notifications Icon with Badge */}
        <div className="relative">
          <button
            onClick={() => setShowNotifications(!showNotifications)}
            className="p-2 text-text-muted hover:text-text hover:bg-surface-2 rounded-lg transition-colors cursor-pointer relative"
          >
            <Bell className="w-5 h-5" />
            {totalNotifications > 0 && (
              <span className="absolute top-1 right-1 w-4 h-4 bg-danger text-white text-[9px] font-black rounded-full flex items-center justify-center animate-pulse">
                {totalNotifications}
              </span>
            )}
          </button>

          {/* Notifications Dropdown Popup */}
          {showNotifications && (
            <>
              <div className="fixed inset-0 z-30" onClick={() => setShowNotifications(false)} />
              <div className="absolute right-0 mt-2 w-88 sm:w-96 bg-surface border border-border rounded-xl shadow-xl py-3 px-4 z-40 space-y-3 animation-pop">
                <div className="flex items-center justify-between border-b border-border pb-2.5">
                  <div className="flex items-center gap-2">
                    <h4 className="text-xs font-bold text-text uppercase tracking-wider">Notifications</h4>
                    {totalNotifications > 0 ? (
                      <span className="text-[10px] bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 font-bold px-2 py-0.5 rounded-full">
                        {totalNotifications} New
                      </span>
                    ) : (
                      <span className="text-[10px] bg-slate-500/10 text-text-muted font-medium px-2 py-0.5 rounded-full">
                        All caught up
                      </span>
                    )}
                  </div>
                  {unreadFeedCount > 0 && (
                    <button
                      type="button"
                      onClick={() => markAllAsRead(auth.user?.id || auth.user?.user_id)}
                      className="inline-flex items-center gap-1 text-[11px] font-medium text-indigo-600 hover:text-indigo-700 cursor-pointer"
                      title="Mark all notifications as read"
                    >
                      <CheckCheck className="w-3.5 h-3.5" />
                      <span>Mark all read</span>
                    </button>
                  )}
                </div>

                {/* Filter Tabs */}
                <div className="flex items-center gap-1 bg-surface-2 p-1 rounded-lg text-xs font-medium border border-border">
                  <button
                    type="button"
                    onClick={() => setActiveTab("all")}
                    className={`flex-1 py-1 rounded text-center cursor-pointer transition-all ${
                      activeTab === "all" ? "bg-surface text-text shadow-xs font-bold" : "text-text-muted hover:text-text"
                    }`}
                  >
                    All ({totalNotifications})
                  </button>
                  <button
                    type="button"
                    onClick={() => setActiveTab("feedback")}
                    className={`flex-1 py-1 rounded text-center cursor-pointer transition-all ${
                      activeTab === "feedback" ? "bg-surface text-text shadow-xs font-bold" : "text-text-muted hover:text-text"
                    }`}
                  >
                    Scorecards ({unreadFeedCount})
                  </button>
                  <button
                    type="button"
                    onClick={() => setActiveTab("queues")}
                    className={`flex-1 py-1 rounded text-center cursor-pointer transition-all ${
                      activeTab === "queues" ? "bg-surface text-text shadow-xs font-bold" : "text-text-muted hover:text-text"
                    }`}
                  >
                    Queues ({queueNotificationsCount})
                  </button>
                </div>

                <div className="space-y-1.5 max-h-72 overflow-y-auto pr-0.5">
                  {/* Feedback Items Section */}
                  {(activeTab === "all" || activeTab === "feedback") && feedItems.length > 0 && (
                    <div className="space-y-1">
                      {feedItems.map((item) => {
                        const { Icon: NotifIcon, containerStyle, titleStyle } = getNotifVisuals(item.type);
                        return (
                          <div
                            key={item.id}
                            onClick={() => {
                              markAsRead(auth.user?.id || auth.user?.user_id, item.id);
                              setShowNotifications(false);
                              navigate(item.targetRoute || "/my-interviews");
                            }}
                            className={`p-2.5 rounded-lg cursor-pointer border transition-all flex items-start gap-2.5 ${
                              !item.read
                                ? "bg-indigo-50/50 dark:bg-indigo-950/20 border-indigo-200/60 dark:border-indigo-800/40"
                                : "hover:bg-surface-2 border-transparent hover:border-border"
                            }`}
                          >
                            <div className={`p-1.5 rounded-md mt-0.5 shrink-0 ${containerStyle}`}>
                              <NotifIcon className="w-3.5 h-3.5" />
                            </div>
                            <div className="flex-1 min-w-0">
                              <div className="flex items-center justify-between gap-1">
                                <span className={`text-xs font-bold ${titleStyle}`}>
                                  {item.title}
                                </span>
                                {item.timestamp && (
                                  <span className="text-[10px] text-text-faint">
                                    {new Date(item.timestamp).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}
                                  </span>
                                )}
                              </div>
                              <p className="text-[11px] text-text leading-snug mt-0.5">{item.message}</p>
                            </div>
                            {!item.read && (
                              <div className="w-2 h-2 rounded-full bg-indigo-600 mt-2 shrink-0 animate-pulse" />
                            )}
                          </div>
                        );
                      })}
                    </div>
                  )}

                  {/* Queue Items Section */}
                  {(activeTab === "all" || activeTab === "queues") && blockingQueues.length > 0 && (
                    <div className="space-y-1">
                      {blockingQueues.map((q) => (
                        <div
                          key={q.key}
                          onClick={() => {
                            setShowNotifications(false);
                            navigate(getQueueRoute(q.key));
                          }}
                          className="p-2 rounded-lg hover:bg-surface-2 cursor-pointer border border-transparent hover:border-border transition-all flex items-start gap-2.5"
                        >
                          <div className="w-1.5 h-1.5 rounded-full bg-danger mt-1.5 shrink-0" />
                          <div className="flex-1 min-w-0">
                            <p className="text-xs font-semibold text-text">{q.label}</p>
                            <p className="text-[10px] text-text-faint truncate">{q.description}</p>
                          </div>
                          <span className="text-[10px] font-bold text-text-muted bg-surface-2 px-1.5 py-0.5 rounded border border-border">
                            {q.count}
                          </span>
                        </div>
                      ))}
                    </div>
                  )}

                  {/* Empty State */}
                  {((activeTab === "all" && feedItems.length === 0 && blockingQueues.length === 0) ||
                    (activeTab === "feedback" && feedItems.length === 0) ||
                    (activeTab === "queues" && blockingQueues.length === 0)) && (
                    <div className="text-center py-6 text-text-faint text-xs">
                      🎉 No notifications in this category!
                    </div>
                  )}
                </div>
              </div>
            </>
          )}
        </div>

        {/* User Profile Pill matching UI Spec */}
        <div className="flex items-center gap-2.5 pl-2 border-l border-border/60">
          <div
            className="w-8 h-8 rounded-full bg-gradient-to-tr from-indigo-600 to-violet-600 text-white font-bold text-xs flex items-center justify-center shadow-xs cursor-default flex-none ring-1 ring-violet-500/20"
            title={u.name || "User"}
          >
            {initials(u.name) || <User className="w-4 h-4" />}
          </div>
          <div className="hidden sm:block text-left leading-tight">
            <div className="text-xs font-bold text-text truncate max-w-[130px]">{u.name || "User"}</div>
            <div className="text-[10px] font-semibold text-text-muted truncate max-w-[130px]">{auth.roleLabel || u.user_type || "Member"}</div>
          </div>
        </div>
      </div>
    </header>
  );
}
