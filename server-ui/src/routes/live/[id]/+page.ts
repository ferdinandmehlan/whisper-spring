// A live run is a client-side resource in this browser's localStorage. Nothing can
// be prerendered for an id that only this visitor's machine knows, so the
// page opts out of the build and renders through the SPA fallback the server
// already serves for unknown paths. It is not server-rendered either, or a
// first visit would have to claim "not found" until hydration saw the run.
export const prerender = false;
export const ssr = false;
