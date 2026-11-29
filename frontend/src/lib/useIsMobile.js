import { useState, useEffect } from "react";

/**
 * Hook to detect whether the viewport width is below a given breakpoint (default 768px).
 * Safely defaults to desktop in test/SSR environments without matchMedia.
 */
export function useIsMobile(breakpoint = 768) {
  const [isMobile, setIsMobile] = useState(() => {
    if (typeof window === "undefined") return false;
    if (typeof window.__MOCK_IS_MOBILE__ === "boolean") return window.__MOCK_IS_MOBILE__;
    if (typeof window.matchMedia === "function") {
      return window.matchMedia(`(max-width: ${breakpoint - 1}px)`).matches;
    }
    return typeof window.innerWidth === "number" ? window.innerWidth < breakpoint : false;
  });

  useEffect(() => {
    if (typeof window === "undefined") return;
    if (typeof window.__MOCK_IS_MOBILE__ === "boolean") {
      setIsMobile(window.__MOCK_IS_MOBILE__);
      return;
    }

    if (typeof window.matchMedia === "function") {
      const media = window.matchMedia(`(max-width: ${breakpoint - 1}px)`);
      const update = () => setIsMobile(media.matches);
      update();

      if (media.addEventListener) {
        media.addEventListener("change", update);
        return () => media.removeEventListener("change", update);
      } else if (media.addListener) {
        media.addListener(update);
        return () => media.removeListener(update);
      }
    }

    const onResize = () => {
      setIsMobile(window.innerWidth < breakpoint);
    };
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, [breakpoint]);

  return isMobile;
}

export default useIsMobile;

