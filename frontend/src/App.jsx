import React, { lazy, Suspense } from "react";
import { Navigate, Route, Routes } from "react-router-dom";
import RequireAuth from "./components/RequireAuth.jsx";
import Shell from "./components/layout/Shell.jsx";
import { TableSkeleton } from "./components/ui/Skeletons.jsx";
import ErrorPage from "./pages/ErrorPage.jsx";
import ErrorBoundary from "./components/ErrorBoundary.jsx";

// Code-split route components via React.lazy
const Login = lazy(() => import("./pages/Login.jsx"));
const Dashboard = lazy(() => import("./pages/Dashboard.jsx"));
const Requirements = lazy(() => import("./pages/Requirements.jsx"));
const RequirementForm = lazy(() => import("./pages/RequirementForm.jsx"));
const RequirementReport = lazy(() => import("./pages/RequirementReport.jsx"));
const Candidates = lazy(() => import("./pages/Candidates.jsx"));
const CandidateForm = lazy(() => import("./pages/CandidateForm.jsx"));
const ProfileAnalysis = lazy(() => import("./pages/ProfileAnalysis.jsx"));
const Analytics = lazy(() => import("./pages/Analytics.jsx"));
const Calendar = lazy(() => import("./pages/Calendar.jsx"));
const MyInterviews = lazy(() => import("./pages/MyInterviews.jsx"));
const Users = lazy(() => import("./pages/Users.jsx"));
const Roles = lazy(() => import("./pages/Roles.jsx"));
const Audit = lazy(() => import("./pages/Audit.jsx"));
const QueuePage = lazy(() => import("./pages/QueuePage.jsx"));
const Help = lazy(() => import("./pages/Help.jsx"));
const Reports = lazy(() => import("./pages/Reports.jsx"));
const Settings = lazy(() => import("./pages/Settings.jsx"));

const LogisticsForm = lazy(() => import("./pages/public/LogisticsForm.jsx"));
const OfferReview = lazy(() => import("./pages/public/OfferReview.jsx"));
const RateCardReview = lazy(() => import("./pages/public/RateCardReview.jsx"));
const CandidateActivate = lazy(() => import("./pages/CandidateActivate.jsx"));
const CandidateDashboard = lazy(() => import("./pages/CandidateDashboard.jsx"));
const CandidateApplicationDetail = lazy(() => import("./pages/CandidateApplicationDetail.jsx"));
const Pipeline = lazy(() => import("./pages/Pipeline.jsx"));
const RateCards = lazy(() => import("./pages/RateCards.jsx"));

export default function App() {
  return (
    <Suspense fallback={<div className="p-6"><TableSkeleton rows={6} cols={5} /></div>}>
      <Routes>
        <Route path="/" element={<Navigate to="/dashboard" replace />} />
        <Route path="/login" element={<Login />} />

        {/* Public, token-gated candidate pages — outside RequireAuth so a
            candidate holding only an emailed link can reach them without a
            staff session. */}
        <Route path="/candidate/activate" element={<CandidateActivate />} />
        <Route path="/candidate/activate/*" element={<CandidateActivate />} />
        <Route path="/candidate-activate" element={<CandidateActivate />} />
        <Route path="/candidate-activate/*" element={<CandidateActivate />} />
        <Route path="/apply/logistics" element={<LogisticsForm />} />
        <Route path="/offers/review" element={<OfferReview />} />
        <Route path="/rate-card/:token" element={<RateCardReview />} />
        <Route path="/rate-cards/review" element={<RateCardReview />} />

        {/* Candidate Portal Dashboard (Protected for Candidate identity) */}
        <Route
          path="/candidate/dashboard"
          element={
            <RequireAuth allowedRoles={["CANDIDATE", "SYSTEM_ADMIN"]}>
              <CandidateDashboard />
            </RequireAuth>
          }
        />
        <Route
          path="/candidate/applications/:id"
          element={
            <RequireAuth allowedRoles={["CANDIDATE", "SYSTEM_ADMIN"]}>
              <CandidateApplicationDetail />
            </RequireAuth>
          }
        />
        <Route element={<RequireAuth><Shell /></RequireAuth>}>
          <Route path="/dashboard" element={<Dashboard />} />
          <Route path="/requirements" element={<Requirements />} />
          <Route path="/requirements/new" element={<RequirementForm />} />
          <Route path="/requirements/:id/edit" element={<RequirementForm />} />
          <Route path="/requirements/:id/report" element={<RequirementReport />} />
          <Route path="/candidates" element={<Candidates />} />
          <Route path="/applications" element={<Pipeline />} />
          <Route path="/pipeline" element={<Pipeline />} />
          <Route path="/rate-cards" element={<RateCards />} />
          <Route path="/candidates/new" element={<CandidateForm />} />
          <Route path="/candidates/:id/edit" element={<CandidateForm />} />
          <Route path="/queues/:key" element={<QueuePage />} />
          <Route path="/profile-analysis" element={<ProfileAnalysis />} />
          <Route path="/analytics" element={<Analytics />} />
          <Route path="/calendar" element={<Calendar />} />
          <Route path="/my-interviews" element={<MyInterviews />} />
          <Route path="/recruiters" element={<Users />} />
          <Route path="/roles" element={<Roles />} />
          <Route path="/audit" element={<Audit />} />
          <Route path="/help" element={<Help />} />
          <Route path="/reports" element={<Reports />} />
          <Route path="/settings" element={<Settings />} />
        </Route>

        {/* Public error routes */}
        <Route path="/403" element={<ErrorPage type="403" />} />
        <Route path="/500" element={<ErrorPage type="500" />} />
        <Route path="*" element={<ErrorPage type="404" />} />
      </Routes>
    </Suspense>
  );
}