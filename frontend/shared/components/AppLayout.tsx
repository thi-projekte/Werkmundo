import { Outlet } from "react-router-dom";
import { Navbar } from "../../View/shared/navigation/Navbar";
import { SetupProgress } from "../../View/shared/SetupProgress";
import "./AppLayoutProgress.css";

export function AppLayout() {
  return (
    <div className="shell wm-app-shell">
      <main className="shell-content wm-app-content">
        <div className="wm-app-page-frame">
          <SetupProgress />
          <Outlet />
        </div>
      </main>
      <Navbar />
    </div>
  );
}