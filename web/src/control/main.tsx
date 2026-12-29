import "../inapp";
import "../fonts";
import "../theme.css";
import "./control.css";
import { createRoot } from "react-dom/client";
import { Room } from "./Room";

createRoot(document.getElementById("root")!).render(<Room />);
