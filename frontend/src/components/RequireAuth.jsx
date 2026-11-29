import { Navigate, useLocation } from "react-router-dom";
import { useAuth } from "../state/AuthContext.jsx";

export default function RequireAuth({ children, allowedRoles }) {
  const { isAuthed, booting, role, user } = useAuth();
  const location = useLocation();

  if (booting) return null;
  if (!isAuthed) return <Navigate to="/login" replace state={{ from: location }} />;

  const currentRole = (role || user?.userType || user?.user_type || "").toUpperCase();
  const isCandidate = currentRole === "CANDIDATE";

  if (allowedRoles && allowedRoles.length > 0) {
    const uppercaseAllowed = allowedRoles.map((r) => r.toUpperCase());
    if (!uppercaseAllowed.includes(currentRole)) {
      return <Navigate to={isCandidate ? "/candidate/dashboard" : "/dashboard"} replace />;
    }
  } else {
    // Default staff route guard: candidates must not access staff Shell
    if (isCandidate) {
      return <Navigate to="/candidate/dashboard" replace />;
    }
  }

  return children;
}
