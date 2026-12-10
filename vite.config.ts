import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";
import { execSync } from "node:child_process";
import { readFileSync } from "node:fs";

/** Browser build identity: package version plus the source commit (marked when built from uncommitted changes). */
function buildIdentity() {
  const version = (JSON.parse(readFileSync(new URL("./package.json", import.meta.url), "utf8")) as { version: string }).version;
  let commit = process.env.CANOPY_BUILD_COMMIT ?? "unknown";
  try {
    if (!process.env.CANOPY_BUILD_COMMIT) {
      commit = execSync("git rev-parse --short HEAD", { encoding: "utf8" }).trim();
      if (execSync("git status --porcelain --untracked-files=no", { encoding: "utf8" }).trim()) commit += "-modified";
    }
  } catch { /* Not a git checkout: keep "unknown". */ }
  return { version, commit, builtAt: new Date().toISOString() };
}

const build = buildIdentity();

export default defineConfig({
  define: { __CANOPY_BUILD__: JSON.stringify(build) },
  plugins: [react(), { name: "canopy-build-identity", generateBundle() { this.emitFile({ type: "asset", fileName: "build.json", source: JSON.stringify(build) }); } }],
  // CANOPY_BUILD_OUT_DIR lets validation builds avoid replacing dist/, which the managed app serves live.
  build: process.env.CANOPY_BUILD_OUT_DIR ? { outDir: process.env.CANOPY_BUILD_OUT_DIR, emptyOutDir: true } : undefined,
  test: {
    environment: "node",
    include: ["tests/**/*.test.ts", "tests/**/*.test.tsx"],
    setupFiles: "./tests/setup.ts",
    coverage: { reporter: ["text", "html"] },
  },
});

