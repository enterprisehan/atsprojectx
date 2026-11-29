import React from "react";
import { CheckCircle2, AlertCircle } from "lucide-react";
import { Button } from "./Button.jsx";

/**
 * Enterprise FormFooter: Container-constrained sticky footer with
 * clear status messaging, WCAG-accessible button controls, and responsive wrapping.
 */
export function FormFooter({
  statusMessage,
  isValid = true,
  remainingCount = 0,
  onCancel,
  cancelLabel = "Cancel",
  submitLabel = "Save changes",
  isSubmitting = false,
  isSubmitDisabled = false,
  onSubmit,
  extraActions,
  className = "",
  children,
}) {
  return (
    <footer
      role="region"
      aria-label="Form actions"
      className={`req-footbar ${className}`}
    >
      {/* Status messaging / checklist indicator */}
      <div className="flex items-center gap-2 text-xs font-medium text-text-muted">
        {isValid ? (
          <>
            <CheckCircle2 className="w-4 h-4 text-emerald-600 dark:text-emerald-400 shrink-0" />
            <span>{statusMessage || "Ready to save"}</span>
          </>
        ) : (
          <>
            <AlertCircle className="w-4 h-4 text-amber-600 dark:text-amber-400 shrink-0" />
            <span>
              {statusMessage ||
                `${remainingCount} required field${remainingCount === 1 ? "" : "s"} still need attention`}
            </span>
          </>
        )}
      </div>

      <div className="spacer flex-1" />

      {/* Action buttons toolbar */}
      <div className="flex flex-wrap items-center gap-2.5">
        {extraActions}

        {children}

        {onCancel && (
          <Button
            variant="outline"
            size="md"
            type="button"
            onClick={onCancel}
            disabled={isSubmitting}
          >
            {cancelLabel}
          </Button>
        )}

        {onSubmit && (
          <Button
            variant="primary"
            size="md"
            type="submit"
            loading={isSubmitting}
            disabled={isSubmitDisabled || isSubmitting}
            onClick={onSubmit}
          >
            {submitLabel}
          </Button>
        )}
      </div>
    </footer>
  );
}

export default FormFooter;

