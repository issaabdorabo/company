
const BASE = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/$/, "");
const APP_FIREBASE_PROJECT = "mkhzny-c1402";
const SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
let accessCache: { token: string; expiresAt: number } | null = null;

type PushConfig = { webhook_secret: string | null; firebase_service_account_json: string | null };
type NotificationRow = {
  id: string; workspace_id: string; recipient_user_id: string;
  notification_type: string; title: string; body: string; related_operation_id: string | null;
};
type DeviceRow = { id: string };
type TokenRow = { device_id: string; fcm_token: string };
type ServiceAccount = {
  project_id: string; client_email: string; private_key: string; token_uri?: string;
};

function reply(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

function serviceKey(): string {
  const oldKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (oldKey) return oldKey;
  const keys = Deno.env.get("SUPABASE_SECRET_KEYS");
  if (keys) {
    const map = JSON.parse(keys) as Record<string, string>;
    if (map.default) return map.default;
  }
  throw new Error("Missing Supabase backend credential");
}

function backendHeaders(): Record<string, string> {
  const key = serviceKey();
  const headers: Record<string, string> = { apikey: key, "content-type": "application/json" };
  if (key.split(".").length === 3) headers.authorization = "Bearer " + key;
  return headers;
}

async function db(path: string, init: RequestInit = {}): Promise<Response> {
  if (!BASE) throw new Error("Missing SUPABASE_URL");
  return await fetch(BASE + "/rest/v1/" + path, {
    ...init,
    headers: { ...backendHeaders(), ...(init.headers as Record<string, string> | undefined) },
  });
}

async function readConfig(): Promise<PushConfig> {
  const response = await db("rpc/get_operation_push_config", { method: "POST", body: "{}" });
  if (!response.ok) throw new Error("Unable to load push configuration");
  return await response.json();
}

function b64url(bytes: Uint8Array): string {
  let binary = "";
  bytes.forEach((byte) => binary += String.fromCharCode(byte));
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function pemBytes(pem: string): Uint8Array {
  const encoded = pem.replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "").replace(/\s/g, "");
  const raw = atob(encoded);
  return Uint8Array.from(raw, (char) => char.charCodeAt(0));
}

async function oauthToken(account: ServiceAccount): Promise<string> {
  if (accessCache && accessCache.expiresAt > Date.now() + 60000) return accessCache.token;
  const now = Math.floor(Date.now() / 1000);
  const head = b64url(new TextEncoder().encode(JSON.stringify({ alg: "RS256", typ: "JWT" })));
  const claims = b64url(new TextEncoder().encode(JSON.stringify({
    iss: account.client_email,
    scope: SCOPE,
    aud: account.token_uri || "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  })));
  const unsigned = head + "." + claims;
  const key = await crypto.subtle.importKey(
    "pkcs8", pemBytes(account.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"],
  );
  const signature = new Uint8Array(await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned),
  ));
  const assertion = unsigned + "." + b64url(signature);
  const response = await fetch(account.token_uri || "https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  if (!response.ok) throw new Error("Google OAuth token request failed");
  const payload = await response.json() as { access_token?: string; expires_in?: number };
  if (!payload.access_token) throw new Error("Google did not return an OAuth token");
  accessCache = {
    token: payload.access_token,
    expiresAt: Date.now() + Math.max(60, payload.expires_in ?? 3600) * 1000,
  };
  return accessCache.token;
}

async function sendOne(
  oauth: string,
  account: ServiceAccount,
  token: TokenRow,
  row: NotificationRow,
): Promise<{ sent: boolean; invalid: boolean }> {
  const title = (row.title || "تنبيه من مخزني الذكي").slice(0, 120);
  const body = (row.body || title).slice(0, 500);
  const endpoint = "https://fcm.googleapis.com/v1/projects/" + account.project_id + "/messages:send";
  const response = await fetch(endpoint, {
    method: "POST",
    headers: { authorization: "Bearer " + oauth, "content-type": "application/json" },
    body: JSON.stringify({
      message: {
        token: token.fcm_token,
        notification: { title, body },
        data: {
          title,
          body,
          notification_id: row.id,
          workspace_id: row.workspace_id,
          notification_type: row.notification_type,
          related_operation_id: row.related_operation_id ?? "",
        },
        android: {
          priority: "HIGH",
          notification: { channel_id: "smart_inv_operations", sound: "default" },
        },
      },
    }),
  });
  if (response.ok) return { sent: true, invalid: false };
  const detail = await response.text();
  return { sent: false, invalid: response.status === 404 || detail.includes("UNREGISTERED") };
}

async function purgeToken(token: TokenRow): Promise<void> {
  const q = new URLSearchParams({
    device_id: "eq." + token.device_id,
    fcm_token: "eq." + token.fcm_token,
  });
  await db("device_push_tokens?" + q.toString(), { method: "DELETE" });
}

Deno.serve(async (request: Request) => {
  if (request.method !== "POST") return reply({ error: "Method not allowed" }, 405);
  try {
    const input = await request.json() as { notification_id?: string; workspace_id?: string };
    if (!input.notification_id || !input.workspace_id) return reply({ error: "Invalid notification" }, 400);

    const config = await readConfig();
    const supplied = request.headers.get("x-operation-push-secret") ?? "";
    const expected = config.webhook_secret ?? "";
    if (!expected || supplied.length !== expected.length) return reply({ error: "Unauthorized" }, 401);
    let mismatch = 0;
    for (let i = 0; i < supplied.length; i++) mismatch |= supplied.charCodeAt(i) ^ expected.charCodeAt(i);
    if (mismatch !== 0) return reply({ error: "Unauthorized" }, 401);

    if (!config.firebase_service_account_json) return reply({ error: "Firebase service account not configured in Vault" }, 503);
    const account = JSON.parse(config.firebase_service_account_json) as ServiceAccount;
    if (account.project_id !== APP_FIREBASE_PROJECT || !account.client_email || !account.private_key) {
      return reply({ error: "Firebase service account does not match the Android app project" }, 503);
    }

    const n = new URLSearchParams({
      select: "id,workspace_id,recipient_user_id,notification_type,title,body,related_operation_id",
      id: "eq." + input.notification_id,
      workspace_id: "eq." + input.workspace_id,
      limit: "1",
    });
    const nr = await db("user_notifications?" + n.toString());
    if (!nr.ok) throw new Error("Unable to read recipient notification");
    const notes = await nr.json() as NotificationRow[];
    const note = notes[0];
    if (!note) return reply({ sent: 0, skipped: true });

    const d = new URLSearchParams({
      select: "id",
      workspace_id: "eq." + note.workspace_id,
      user_id: "eq." + note.recipient_user_id,
      is_revoked: "eq.false",
    });
    const dr = await db("devices?" + d.toString());
    if (!dr.ok) throw new Error("Unable to read active recipient devices");
    const devices = await dr.json() as DeviceRow[];
    const ids = devices.map((device) => device.id);
    if (ids.length === 0) return reply({ sent: 0 });

    const t = new URLSearchParams({
      select: "device_id,fcm_token",
      workspace_id: "eq." + note.workspace_id,
      user_id: "eq." + note.recipient_user_id,
      device_id: "in.(" + ids.join(",") + ")",
    });
    const tr = await db("device_push_tokens?" + t.toString());
    if (!tr.ok) throw new Error("Unable to read recipient push tokens");
    const tokens = await tr.json() as TokenRow[];
    if (tokens.length === 0) return reply({ sent: 0 });

    const oauth = await oauthToken(account);
    let sent = 0;
    let removed = 0;
    for (let offset = 0; offset < tokens.length; offset += 10) {
      const results = await Promise.all(tokens.slice(offset, offset + 10).map(async (token) => ({
        token,
        result: await sendOne(oauth, account, token, note),
      })));
      for (const result of results) {
        if (result.result.sent) sent++;
        if (result.result.invalid) {
          await purgeToken(result.token).catch(() => undefined);
          removed++;
        }
      }
    }
    return reply({ sent, removed });
  } catch (error) {
    console.error("Operation push delivery failed", error instanceof Error ? error.message : "unknown");
    return reply({ error: "Push delivery failed" }, 500);
  }
});
