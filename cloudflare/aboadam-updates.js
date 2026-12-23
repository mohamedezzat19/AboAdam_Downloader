/**
 * AboAdam Downloader private-release update gateway (dedicated Worker).
 *
 * Deploy this file as a separate Cloudflare Worker named: aboadam-updates. Do not replace the existing aboadam-activation Worker.
 * Add a Worker secret named GH_TOKEN with access to read releases from
 * mohamedezzat19/AboAdam_Downloader (Contents: read is sufficient).
 *
 * Routes:
 *   GET /updates/latest
 *   GET /updates/download
 */
const OWNER = "mohamedezzat19";
const REPO = "AboAdam_Downloader";
const API = `https://api.github.com/repos/${OWNER}/${REPO}`;

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "access-control-allow-origin": "*"
    }
  });
}

async function latestRelease(token) {
  const response = await fetch(`${API}/releases/latest`, {
    headers: {
      "accept": "application/vnd.github+json",
      "authorization": `Bearer ${token}`,
      "x-github-api-version": "2022-11-28",
      "user-agent": "AboAdam-Update-Gateway"
    }
  });
  if (!response.ok) throw new Error(`GitHub release lookup failed: ${response.status}`);
  return response.json();
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method !== "GET") return json({ error: "method_not_allowed" }, 405);
    if (url.pathname === "/health") return json({ status: "ok", service: "AboAdam update gateway" });
    if (url.pathname !== "/updates/latest" && url.pathname !== "/updates/download") {
      return json({ error: "not_found" }, 404);
    }
    if (!env.GH_TOKEN) return json({ error: "gateway_not_configured" }, 503);

    try {
      const release = await latestRelease(env.GH_TOKEN);
      const apk = (release.assets || []).find(a => (a.name || "").toLowerCase().endsWith(".apk"));
      if (!apk) return json({ error: "release_apk_missing" }, 404);

      if (url.pathname === "/updates/latest") {
        return json({
          version: String(release.tag_name || "").replace(/^v/, ""),
          changelog: release.body || "تحسينات وإصلاحات",
          downloadUrl: `${url.origin}/updates/download`,
          fileName: apk.name,
          size: apk.size || 0
        });
      }

      const assetResponse = await fetch(
        `${API}/releases/assets/${apk.id}`,
        {
          headers: {
            "accept": "application/octet-stream",
            "authorization": `Bearer ${env.GH_TOKEN}`,
            "x-github-api-version": "2022-11-28",
            "user-agent": "AboAdam-Update-Gateway"
          },
          redirect: "manual"
        }
      );
      if (assetResponse.status === 302 || assetResponse.status === 301) {
        const location = assetResponse.headers.get("location");
        if (!location) return json({ error: "download_redirect_missing" }, 502);
        return new Response(null, {
          status: 302,
          headers: {
            "location": location,
            "cache-control": "no-store"
          }
        });
      }
      if (!assetResponse.ok) return json({ error: "asset_download_failed", status: assetResponse.status }, 502);

      const headers = new Headers();
      headers.set("content-type", "application/vnd.android.package-archive");
      headers.set("content-disposition", `attachment; filename="${apk.name.replace(/["\\\\]/g, "_")}"`);
      headers.set("cache-control", "no-store");
      headers.set("content-length", String(apk.size || ""));
      return new Response(assetResponse.body, { status: 200, headers });
    } catch (error) {
      return json({ error: "update_gateway_error", message: String(error.message || error) }, 502);
    }
  }
};
