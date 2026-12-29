import { memo, useEffect, useRef, useState } from "react";
import type { Site, Line } from "../real/kit";
import { isMapped, isPlace } from "../places";
import { isMade, paintedSite, type Painted } from "../real/paint";

const GROWS: Record<string, string> = { cane: "#c7e1bd", wood: "#c3dcb6", grass: "#d8e8c8", wetland: "#cfe3d6", sand: "#efe6c9" };

// The training world and the desk use the same local coordinates (metres east/north).
// Paint the static geography separately so that live updates only affect the markers.
function draw(ctx: CanvasRenderingContext2D, site: Site, satellite: boolean, photo: Painted["ground"] | null) {
  const size = site.half * 2;
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.fillStyle = "#e4eddf";
  ctx.fillRect(0, 0, size, size);
  if (photo) {
    ctx.globalAlpha = satellite ? 1 : 0.125;
    ctx.drawImage(photo, 0, 0, size, size);
    ctx.globalAlpha = 1;
    if (satellite && !isMade(site)) return;
  }
  ctx.setTransform(1, 0, 0, -1, -site.x0, site.y0 + size);
  if (photo && satellite) return houses(ctx, site, "#d9cdbf"); // the free picture is too coarse to show a single house
  ctx.lineJoin = ctx.lineCap = "round";
  const path = (points: Line, color: string, width = 0) => {
    ctx.beginPath();
    for (const [x,y] of points) ctx.lineTo(x,y);
    if (width) { ctx.strokeStyle = color; ctx.lineWidth = width; ctx.stroke(); }
    else { ctx.fillStyle = color; ctx.fill(); }
  };
  for (const [crop, points] of site.fields) path(points, GROWS[crop] ?? "#e6e6ca");
  for (const [x,y,r,kind] of site.trees) {
    ctx.fillStyle = ["#91bf8c33","#82b88726","#75ae7a26","#82b77b2e"][kind] ?? "#87b77e26";
    ctx.beginPath(); ctx.arc(x,y,r*11,0,Math.PI*2); ctx.fill();
  }
  for (const p of site.rivers) path(p,"#8fc9e8");
  ctx.fillStyle = "#8fc9e8";
  for (const rings of site.lakes ?? []) {
    ctx.beginPath();
    for (const r of rings) { r.forEach(([x,y],i) => i ? ctx.lineTo(x,y) : ctx.moveTo(x,y)); ctx.closePath(); }
    ctx.fill("evenodd");
  }
  for (const [w,p] of site.canals) path(p,"#91c9df",w+3);
  for (const [w,p] of site.roads) path(p,"#b8c8ba",w+5);
  for (const [w,p] of site.roads) path(p,w>6?"#fff5ce":"#fffef8",w+2.5);
  for (const p of site.tracks) path(p,"#fffdf6",4);
  if (site.rail) {
    path(site.rail,"#96a59e",5);
    ctx.setLineDash([10,8]); path(site.rail,"#ffffff",2); ctx.setLineDash([]);
  }
  houses(ctx, site, "#acb8b5");
}
function houses(ctx: CanvasRenderingContext2D, site: Site, color: string) {
  ctx.fillStyle = color;
  for (const [x,y,w,d,angle] of site.buildings) {
    ctx.save(); ctx.translate(x,y); ctx.rotate(angle*Math.PI/180);
    ctx.fillRect(-w/2,-d/2,w,d);
    ctx.restore();
  }
}

export const Basemap = memo(function Basemap({ place, satellite }: { place?: string; satellite: boolean }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const [world,setWorld] = useState<Site>();
  const [photo,setPhoto] = useState<Painted["ground"] | null>(null);
  useEffect(() => {
    if (!isPlace(place)) return;
    if (!isMapped(place)) { // made from the open map just now
      let gone = false;
      paintedSite(place).then(({ site, ground }) => { if (!gone) { setWorld(site); setPhoto(ground); } }).catch(() => { /* the homes and lines are still there */ });
      return () => { gone = true; };
    }
    const controller = new AbortController();
    const image = new Image();
    image.onload = () => setPhoto(image);
    image.src = "/sites/" + place + "/ground.jpg";
    fetch("/sites/" + place + "/site.json", {signal:controller.signal})
      .then(r=>r.json()).then(data=>{if(!controller.signal.aborted) setWorld(data);})
      .catch(()=>{ /* Even offline the incident overlay and distance grid remain usable. */ });
    return () => { controller.abort(); image.onload=null; };
  },[place]);
  useEffect(()=>{
    const context=canvas.current?.getContext("2d");
    if(context && world) draw(context,world,satellite,photo);
  },[world,satellite,photo]);
  if(!world) return null;
  const size=world.half*2;
  return <foreignObject x={world.x0} y={-world.y0-size} width={size} height={size} pointerEvents="none">
    <canvas ref={canvas} width={size} height={size}/>
  </foreignObject>;
});
