import { useState } from "react";
import { Navigate, useNavigate } from "react-router-dom";
import { LogIn, Lock, User } from "lucide-react";
import { useAuth } from "../state/AuthContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { AuthLayout } from "../components/layout/AuthLayout.jsx";
import { Button } from "../components/ui/Button.jsx";
import { FormField, Input, PasswordInput } from "../components/ui/Input.jsx";
import logo from "../assets/logo.png";

export default function Login() {
  const { isAuthed, role, user, login } = useAuth();
  const toast = useToast();
  const navigate = useNavigate();
  const [loading, setLoading] = useState(false);

  const currentRole = (role || user?.userType || user?.user_type || "").toUpperCase();
  const isCandidate = currentRole === "CANDIDATE";

  if (isAuthed) {
    return <Navigate to={isCandidate ? "/candidate/dashboard" : "/dashboard"} replace />;
  }

  async function onSubmit(e) {
    e.preventDefault();
    setLoading(true);
    const f = new FormData(e.target);
    try {
      const loggedUser = await login(f.get("username").trim(), f.get("password"));
      const loggedRole = (
        loggedUser?.role ||
        loggedUser?.userType ||
        loggedUser?.user_type ||
        ""
      ).toUpperCase();

      if (loggedRole === "CANDIDATE") {
        navigate("/candidate/dashboard", { replace: true });
      } else {
        navigate("/dashboard", { replace: true });
      }
    } catch (err) {
      toast(err.message || "Login failed", "err");
      setLoading(false);
    }
  }

  return (
    <AuthLayout>
      <form onSubmit={onSubmit} className="space-y-4">
        <div className="flex flex-col items-center text-center space-y-2 mb-6">
          <img src={logo} alt="HAN Digital" className="h-10 w-auto object-contain" />
          <h1 className="text-xl font-extrabold text-text tracking-tight">Talent Hiring Portal</h1>
          <p className="text-xs text-text-muted">Applicant Tracking System</p>
        </div>

        <FormField label="Username" required>
          <Input
            name="username"
            autoComplete="username"
            placeholder="Enter your username"
            required
          />
        </FormField>

        <FormField label="Password" required>
          <PasswordInput
            name="password"
            autoComplete="current-password"
            placeholder="••••••••"
            required
          />
        </FormField>

        <Button
          type="submit"
          variant="primary"
          className="w-full mt-2"
          loading={loading}
          icon={LogIn}
        >
          Sign In
        </Button>

        <p className="text-center text-xs text-text-faint pt-4 border-t border-border/50">
          Your role &amp; permissions are detected automatically
        </p>
      </form>
    </AuthLayout>
  );
}
