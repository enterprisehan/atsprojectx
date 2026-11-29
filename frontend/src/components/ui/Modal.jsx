import React, { useEffect, useId } from "react";

// Modal shell matching the legacy .modal markup (head / body / foot).
// Renders inside the overlay provided by ModalProvider.
export function Modal({
  title,
  subtitle,
  onClose,
  large,
  footer,
  onSubmit,
  children,
  extraHead,
  "aria-labelledby": ariaLabelledBy,
  "aria-label": ariaLabel,
}) {
  const Wrapper = onSubmit ? "form" : "div";
  const wrapperProps = onSubmit ? { onSubmit } : {};

  useEffect(() => {
    function handleKeyDown(e) {
      if (e.key === "Escape") {
        onClose?.();
      }
    }
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [onClose]);

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby={ariaLabelledBy}
      aria-label={ariaLabel}
      className={`modal${large ? " modal-lg" : ""}`}
    >
      <Wrapper {...wrapperProps}>
        <div className="modal-head">
          <div>
            <h3>{title}</h3>
            {subtitle && (
              <div className="muted" style={{ fontSize: 11, textTransform: "uppercase", letterSpacing: ".03em" }}>
                {subtitle}
              </div>
            )}
          </div>
          {extraHead}
          <div className="spacer" />
          <button
            type="button"
            aria-label="Close modal"
            className="btn btn-sm btn-ghost cursor-pointer"
            onClick={onClose}
          >
            ✕
          </button>
        </div>
        <div className="modal-body">{children}</div>
        {footer && <div className="modal-foot">{footer}</div>}
      </Wrapper>
    </div>
  );
}

// A bare confirm dialog (delete confirmations).
export function ConfirmModal({ title, message, confirmLabel = "Delete", danger = true, onConfirm, onClose, loading }) {
  const titleId = useId();

  useEffect(() => {
    function handleKeyDown(e) {
      if (e.key === "Escape") {
        onClose?.();
      }
    }
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [onClose]);

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby={title ? titleId : undefined}
      className="modal"
    >
      <div className="modal-head">
        <h3 id={titleId}>{title}</h3>
      </div>
      <div className="modal-body">
        <p className="muted">{message}</p>
      </div>
      <div className="modal-foot">
        <button className="btn cursor-pointer" type="button" onClick={onClose}>
          Cancel
        </button>
        <button
          className={`btn ${danger ? "btn-danger" : "btn-primary"} cursor-pointer`}
          type="button"
          disabled={loading}
          onClick={onConfirm}
        >
          {confirmLabel}
        </button>
      </div>
    </div>
  );
}
