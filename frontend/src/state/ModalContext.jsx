import React, { createContext, useCallback, useContext, useState } from "react";

const ModalContext = createContext(null);
export const useModal = () => useContext(ModalContext);

// Modals are React nodes or components. Supports:
// 1) Render callback: openModal((close) => <SomeModal onClose={close} />)
// 2) Component + props: openModal(SomeModal, { ...props })
// The overlay closes on backdrop mousedown, matching the legacy behavior.
export function ModalProvider({ children }) {
  const [node, setNode] = useState(null);
  const close = useCallback(() => setNode(null), []);

  const openModal = useCallback((renderOrComponent, maybeProps) => {
    if (typeof renderOrComponent === "function") {
      if (maybeProps !== undefined) {
        const Comp = renderOrComponent;
        setNode(() => (onClose) => <Comp {...maybeProps} onClose={onClose} />);
        return;
      }
    }
    setNode(() => renderOrComponent);
  }, []);

  return (
    <ModalContext.Provider value={{ openModal, closeModal: close }}>
      {children}
      {node && (
        <div
          className="overlay"
          onMouseDown={(e) => { if (e.target === e.currentTarget) close(); }}
        >
          {typeof node === "function" ? node(close) : node}
        </div>
      )}
    </ModalContext.Provider>
  );
}
