import { useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { CheckCircle, KeyRound, AlertCircle, ArrowRight, Lock } from "lucide-react";
import { api } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { AuthLayout } from "../components/layout/AuthLayout.jsx";
import { Button } from "../components/ui/Button.jsx";
import { FormField, PasswordInput } from "../components/ui/Input.jsx";
import logo from "../assets/logo.png";

export default function CandidateActivate() {
  const [searchParams] = useSearchParams();
  const token = searchParams.get("token") || "";
  const toast = useToast();
  const navigate = useNavigate();

  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [loading, setLoading] = useState(false);
  const [activated, setActivated] = useState(false);
  const [errorMessage, setErrorMessage] = useState("");

  async function handleSubmit(e) {
    e.preventDefault();
    setErrorMessage("");

    if (!token) {
      setErrorMessage("Activation token is missing. Please check your invitation link.");
      return;
    }

    if (!password) {
      setErrorMessage("Password is required.");
      return;
    }

    if (password.length < 8) {
      setErrorMessage("Password must be at least 8 characters.");
      return;
    }

    if (password !== confirmPassword) {
      setErrorMessage("Passwords do not match.");
      return;
    }

    setLoading(true);
    try {
      await api.post("/auth/candidate/activate", {
        token,
        password,
        confirmPassword,
      });
      setActivated(true);
      toast("Account activated successfully! You can now log in.", "ok");
    } catch (err) {
      const msg = err.message || "Activation failed. Please check your link or contact support.";
      setErrorMessage(msg);
      toast(msg, "err");
    } finally {
      setLoading(false);
    }
  }

  if (activated) {
    return (
      <AuthLayout>
        <div className="text-center space-y-4">
          <div className="flex justify-center">
            <div className="w-12 h-12 rounded-full bg-emerald-500/10 text-emerald-500 flex items-center justify-center">
              <CheckCircle className="w-7 h-7" />
            </div>
          </div>
          <h1 className="text-xl font-extrabold text-text tracking-tight">Account Activated!</h1>
          <p className="text-sm text-text-muted">
            Your candidate portal account is now active and ready to use.
          </p>
          <div className="pt-4">
            <Button
              variant="primary"
              className="w-full"
              icon={ArrowRight}
              onClick={() => navigate("/login", { replace: true })}
            >
              Go to Login
            </Button>
          </div>
        </div>
      </AuthLayout>
    );
  }

  return (
    <AuthLayout>
      <form onSubmit={handleSubmit} className="space-y-4">
        <div className="flex flex-col items-center text-center space-y-2 mb-6">
          <img src={logo} alt="HAN Digital" className="h-10 w-auto object-contain" />
          <h1 className="text-xl font-extrabold text-text tracking-tight">Activate Your Account</h1>
          <p className="text-xs text-text-muted">
            Set a password to access your candidate hiring portal
          </p>
        </div>

        {!token && (
          <div className="p-3 rounded-lg bg-amber-500/10 border border-amber-500/20 text-amber-500 text-xs flex items-center gap-2">
            <AlertCircle className="w-4 h-4 flex-shrink-0" />
            <span>Missing activation token in URL. Please use the link provided in your activation invite.</span>
          </div>
        )}

        {errorMessage && (
          <div className="p-3 rounded-lg bg-rose-500/10 border border-rose-500/20 text-rose-500 text-xs flex items-center gap-2">
            <AlertCircle className="w-4 h-4 flex-shrink-0" />
            <span>{errorMessage}</span>
          </div>
        )}

        <FormField label="New Password" required hint="At least 8 characters">
          <PasswordInput
            name="password"
            autoComplete="new-password"
            placeholder="••••••••"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
            disabled={loading || !token}
          />
        </FormField>

        <FormField label="Confirm Password" required>
          <PasswordInput
            name="confirmPassword"
            autoComplete="new-password"
            placeholder="••••••••"
            value={confirmPassword}
            onChange={(e) => setConfirmPassword(e.target.value)}
            required
            disabled={loading || !token}
          />
        </FormField>

        <Button
          type="submit"
          variant="primary"
          className="w-full mt-2"
          loading={loading}
          disabled={!token || loading}
          icon={KeyRound}
        >
          Set Password &amp; Activate
        </Button>

        <p className="text-center text-xs text-text-faint pt-4 border-t border-border/50">
          Already activated?{" "}
          <Link to="/login" className="text-indigo-500 hover:underline">
            Sign In
          </Link>
        </p>
      </form>
    </AuthLayout>
  );
}
