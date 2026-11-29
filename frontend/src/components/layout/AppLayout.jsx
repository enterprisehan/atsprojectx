import React, { useState } from "react";
import { Outlet, useLocation } from "react-router-dom";
import { motion, AnimatePresence } from "framer-motion";
import Sidebar from "./Sidebar.jsx";
import Topbar from "./Topbar.jsx";
import { motionPresets } from "../../design-system/motion.js";

export default function AppLayout() {
  const [menuOpen, setMenuOpen] = useState(false);
  const location = useLocation();

  return (
    <div className="shell flex h-screen overflow-hidden bg-bg text-text font-sans">
      <Sidebar open={menuOpen} onClose={() => setMenuOpen(false)} />
      <div className="main flex-1 flex flex-col min-w-0 h-screen overflow-hidden">
        <Topbar onMenu={() => setMenuOpen((v) => !v)} />
        <main className="content flex-1 overflow-y-auto overflow-x-hidden p-6 max-w-[1600px] w-full mx-auto" id="view">
          <AnimatePresence mode="wait">
            <motion.div
              key={location.pathname}
              {...motionPresets.pageTransition}
              className="w-full h-full"
            >
              <Outlet />
            </motion.div>
          </AnimatePresence>
        </main>
      </div>
    </div>
  );
}
