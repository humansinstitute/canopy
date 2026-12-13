import { createReadStream, existsSync, readFileSync, statSync } from "node:fs";
import { createServer } from "node:http";
import { extname, join, normalize, resolve } from "node:path";

// CANOPY_DIST_DIR serves an alternate build (local validation) without replacing the live dist/.
const root = process.env.CANOPY_DIST_DIR ? resolve(process.env.CANOPY_DIST_DIR) : join(import.meta.dirname, "dist");
const port = Number.parseInt(process.env.PORT || "4173", 10);
const mime = {
  ".css": "text/css; charset=utf-8",
  ".html": "text/html; charset=utf-8",
  ".ico": "image/x-icon",
  ".js": "text/javascript; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".map": "application/json; charset=utf-8",
  ".png": "image/png",
  ".svg": "image/svg+xml",
  ".webp": "image/webp",
  ".woff2": "font/woff2",
  ".webmanifest": "application/manifest+json; charset=utf-8",
};

function applyHeaders(response) {
  response.setHeader("X-Content-Type-Options", "nosniff");
  response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
  response.setHeader("Permissions-Policy", "camera=(self), microphone=(), geolocation=()");
  response.setHeader("Content-Security-Policy", "default-src 'self'; connect-src 'self' https: wss: ws:; img-src 'self' https: data:; media-src 'self' https:; style-src 'self' 'unsafe-inline'; font-src 'self'; script-src 'self'; frame-ancestors 'self'");
}

createServer((request, response) => {
  applyHeaders(response);
  if (request.url === "/api/health") {
    response.writeHead(200, { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" });
    let build;
    try { build = JSON.parse(readFileSync(join(root, "build.json"), "utf8")); } catch { build = undefined; }
    response.end(JSON.stringify({ status: "ok", service: "canopy", ...(build ? { build } : {}) }));
    return;
  }
  if (request.url === "/health") {
    response.writeHead(200, { "Content-Type": "text/plain; charset=utf-8" });
    response.end("ok");
    return;
  }

  const pathname = decodeURIComponent(new URL(request.url || "/", "http://localhost").pathname);
  const candidate = normalize(join(root, pathname));
  const safeCandidate = candidate.startsWith(`${root}/`) && existsSync(candidate) && statSync(candidate).isFile() ? candidate : join(root, "index.html");
  response.writeHead(200, {
    "Content-Type": mime[extname(safeCandidate)] || "application/octet-stream",
    "Cache-Control": safeCandidate.endsWith("index.html") ? "no-cache" : "public, max-age=31536000, immutable",
  });
  createReadStream(safeCandidate).pipe(response);
}).listen(port, "127.0.0.1", () => {
  console.log(`Canopy listening on http://127.0.0.1:${port}`);
});

