import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import App from "./App";
import { applyDisplay, loadDisplay } from "./lib/display";
import "./styles.css";

// Apply saved reading preferences before the first paint so text never jumps size after load.
applyDisplay(loadDisplay());

createRoot(document.getElementById("root")!).render(<StrictMode><App /></StrictMode>);
