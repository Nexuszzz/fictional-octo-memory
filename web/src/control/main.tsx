import "../inapp";
import "@fontsource/m-plus-rounded-1c/latin-500.css";
import "@fontsource/m-plus-rounded-1c/latin-700.css";
import "@fontsource/m-plus-rounded-1c/latin-900.css";
import "./control.css";
import { createRoot } from "react-dom/client";
import { Room } from "./Room";

createRoot(document.getElementById("root")!).render(<Room />);
