const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

async function digest(value: string): Promise<Uint8Array> {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)));
}

function constantTimeEqual(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) return false;
  let difference = 0;
  for (let i = 0; i < a.length; i++) difference |= a[i] ^ b[i];
  return difference === 0;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") {
    return Response.json({ ok: false, reason: "method_not_allowed" }, { status: 405, headers: corsHeaders });
  }
  try {
    const expected = Deno.env.get("NOVA_DEVELOPER_ACCESS_KEY");
    if (!expected || expected.trim().length < 8) {
      return Response.json({ ok: false, reason: "server_not_configured" },
        { status: 503, headers: corsHeaders });
    }
    const { accessKey } = await req.json();
    if (typeof accessKey !== "string" || accessKey.trim().length < 8 || accessKey.trim().length > 128) {
      return Response.json({ ok: false, reason: "invalid_key" }, { status: 403, headers: corsHeaders });
    }
    const valid = constantTimeEqual(await digest(accessKey.trim()), await digest(expected.trim()));
    return Response.json({ ok: valid, reason: valid ? "ok" : "invalid_key" },
      { status: valid ? 200 : 403, headers: corsHeaders });
  } catch (_error) {
    return Response.json({ ok: false, reason: "server_error" }, { status: 500, headers: corsHeaders });
  }
});
