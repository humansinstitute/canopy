/// <reference types="vite/client" />

interface Window {
  __CANOPY_MOCK_NWC_DELAY__?: number;
  __CANOPY_MOCK_NWC_FAILURE__?: boolean;
}


/** Injected by vite.config.ts: the browser build's package version and source commit. */
declare const __CANOPY_BUILD__: { version: string; commit: string; builtAt: string };
