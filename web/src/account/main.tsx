import "../inapp";
import "../fonts";
import "../theme.css";
import "./account.css";
import { createRoot } from "react-dom/client";
import { Gate } from "./Gate";
import { Settings } from "./Settings";
import { Setup } from "./Setup";

const page = location.pathname.split("/")[1];
createRoot(document.getElementById("root")!).render(page === "setup" ? <Setup /> : page === "account" ? <Settings /> : <Gate fresh={page === "signup"} />);
